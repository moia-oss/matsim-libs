package org.matsim.contrib.drt.extension.flexibleTransit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides whether an insertion respects the line of the vehicle, independent of its costs. Requests only carry links, so a
 * boarding or alighting link stands for all stops of the line schedule on it; if several stops share a link, the insertion is
 * allowed if one of them allows it.
 * <ul>
 * <li>{@link StopFlexibility#none}: boarding and alighting only into stop tasks already planned on the request's links.</li>
 * <li>{@link StopFlexibility#stopNetwork} and {@link StopFlexibility#segments}: at a mandatory stop only without detour; at an
 * on-demand stop only within one of its segments. A segment opened by mandatory stop {@code k} lies between the mandatory stops
 * with index {@code k} and {@code k + 1} in the route (the open segment: up to index 0 of the chained departure). Mandatory
 * stops already served (or after the end of the plan) are not checked. With {@code stopNetwork}, stops on no segment may be used
 * anywhere; with {@code segments}, they are refused.</li>
 * </ul>
 */
final class SegmentFilter {

	private static final Logger log = LogManager.getLogger(SegmentFilter.class);

	private final StopFlexibility stopFlexibility;
	private final Map<Id<Link>, List<TransitStopFacility>> stopsByLink;

	SegmentFilter(StopFlexibility stopFlexibility, TransitSchedule lineSchedule) {
		this.stopFlexibility = stopFlexibility;
		this.stopsByLink = new HashMap<>();
		for (TransitStopFacility stop : lineSchedule.getFacilities().values()) {
			stopsByLink.computeIfAbsent(stop.getLinkId(), link -> new ArrayList<>()).add(stop);
		}
		if (stopFlexibility != StopFlexibility.none) {
			stopsByLink.forEach((link, stops) -> {
				if (stops.size() > 1) {
					log.warn("Link {} has {} stops of the line schedule ({}); an insertion there is allowed if one of them allows it",
						link, stops.size(), stops.stream().map(TransitStopFacility::getId).toList());
				}
			});
		}
	}

	boolean allows(DrtRequest request, Insertion insertion, LineService lineService) {
		InsertionPoint pickup = insertion.pickup;
		InsertionPoint dropoff = insertion.dropoff;
		boolean pickupWithoutDetour = pickup.previousWaypoint.getLink().getId().equals(request.getFromLink().getId());
		boolean dropoffWithoutDetour = dropoff.previousWaypoint.getLink().getId().equals(request.getToLink().getId());

		if (stopFlexibility == StopFlexibility.none) {
			return pickup.index < dropoff.index
				// at a mandatory stop the stop task may only be extended (merge), also the ongoing one at index 0
				&& StopMerge.pickupMergesIntoExistingStop(request, pickup, insertion.vehicleEntry)
				&& pickupWithoutDetour && dropoffWithoutDetour;
		}

		FlexRouteSpec spec = lineService.getSpec();
		List<TransitStopFacility> pickupStops = stopsAt(pickup.newWaypoint.getLink().getId());
		List<TransitStopFacility> dropoffStops = stopsAt(dropoff.newWaypoint.getLink().getId());
		boolean pickupMandatory = pickupStops.stream().anyMatch(stop -> spec.isMandatory(stop.getId()));
		boolean dropoffMandatory = dropoffStops.stream().anyMatch(stop -> spec.isMandatory(stop.getId()));

		// TODO (MOB-1751, F12): boarding at a mandatory stop only as a merge into an existing stop task (StopMerge), as with
		//  none; changes the Kelheim baseline (19 of 148 rides), so done in a separate step
		if (pickupMandatory && !pickupWithoutDetour || dropoffMandatory && !dropoffWithoutDetour) {
			return false;
		}
		if (pickupMandatory && dropoffMandatory) {
			return true;
		}
		// no new stop right before a mandatory stop on the same link, e.g. while the vehicle waits at the first stop of its
		// line service; F12 will replace this by the merge rule above
		if (nextIsMandatoryStopOnSameLink(pickup) || nextIsMandatoryStopOnSameLink(dropoff)) {
			return false;
		}

		VehicleEntry entry = insertion.vehicleEntry;
		FixedStopWaypoint beforePickup = lastMandatoryStop(entry, 0, pickup.index);
		FixedStopWaypoint afterPickup = firstMandatoryStop(entry, pickup.index, dropoff.index);
		FixedStopWaypoint beforeDropoff = lastMandatoryStop(entry, pickup.index, dropoff.index);
		FixedStopWaypoint afterDropoff = firstMandatoryStop(entry, dropoff.index, entry.stops.size());

		return stopAllowed(spec, pickupStops, pickupMandatory, beforePickup, afterPickup)
			&& stopAllowed(spec, dropoffStops, dropoffMandatory, beforeDropoff, afterDropoff);
	}

	/**
	 * For {@link StopFlexibility#segments}: whether the line serves a stop on both the origin and the destination link of the
	 * request at all (as mandatory stop or within a segment). Other flexibilities serve every request.
	 */
	boolean serves(DrtRequest request, FlexRouteSpec spec) {
		if (stopFlexibility != StopFlexibility.segments) {
			return true;
		}
		return servesLink(spec, request.getFromLink().getId()) && servesLink(spec, request.getToLink().getId());
	}

	private boolean servesLink(FlexRouteSpec spec, Id<Link> link) {
		return stopsAt(link).stream()
			.anyMatch(stop -> spec.isMandatory(stop.getId()) || !spec.segmentsAllowing(stop.getId()).isEmpty());
	}

	private boolean stopAllowed(FlexRouteSpec spec, List<TransitStopFacility> stops, boolean mandatory, FixedStopWaypoint before,
								FixedStopWaypoint after) {
		if (mandatory) {
			return true;
		}
		if (stops.isEmpty()) {
			// a link without a stop of the line schedule
			return stopFlexibility == StopFlexibility.stopNetwork;
		}
		for (TransitStopFacility stop : stops) {
			List<Segment> segments = spec.segmentsAllowing(stop.getId());
			if (segments.isEmpty() && stopFlexibility == StopFlexibility.stopNetwork) {
				return true;
			}
			for (Segment segment : segments) {
				if (fits(spec, segment, before, after)) {
					return true;
				}
			}
		}
		return false;
	}

	/** A missing mandatory stop before (after) the boarding or alighting fits any segment start (end). */
	static boolean fits(FlexRouteSpec spec, Segment segment, FixedStopWaypoint before, FixedStopWaypoint after) {
		int endIndex = segment.isOpenEnd() ? 0 : segment.fromIndex() + 1;
		boolean startFits = before == null || indexOf(spec, before) == segment.fromIndex();
		boolean endFits = after == null || indexOf(spec, after) == endIndex;
		return startFits && endFits;
	}

	/** Position in the route; chained departures run the same route (see {@link FlexSchedule}), so one spec fits all. */
	private static int indexOf(FlexRouteSpec spec, FixedStopWaypoint waypoint) {
		return spec.mandatoryIndexOf(((FixedStopTask) waypoint.getTask()).getStop());
	}

	private static boolean nextIsMandatoryStopOnSameLink(InsertionPoint point) {
		return point.nextWaypoint instanceof FixedStopWaypoint
			&& point.nextWaypoint.getLink().equals(point.newWaypoint.getLink());
	}

	private static FixedStopWaypoint lastMandatoryStop(VehicleEntry entry, int from, int to) {
		FixedStopWaypoint last = null;
		for (int i = from; i < to; i++) {
			if (entry.stops.get(i) instanceof FixedStopWaypoint fixed) {
				last = fixed;
			}
		}
		return last;
	}

	private static FixedStopWaypoint firstMandatoryStop(VehicleEntry entry, int from, int to) {
		for (int i = from; i < to; i++) {
			StopWaypoint stop = entry.stops.get(i);
			if (stop instanceof FixedStopWaypoint fixed) {
				return fixed;
			}
		}
		return null;
	}

	private List<TransitStopFacility> stopsAt(Id<Link> link) {
		return stopsByLink.getOrDefault(link, List.of());
	}
}

/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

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
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Decides whether an insertion respects the line of the vehicle, independent of its costs. Requests only carry links, so a
 * boarding or alighting link stands for all stops of the line schedule on it; if several stops share a link, the insertion is
 * allowed if one of them allows it.
 * <ul>
 * <li>{@link StopFlexibility#none}: boarding and alighting only into stop tasks already planned on the request's links.</li>
 * <li>{@link StopFlexibility#stopNetwork} and {@link StopFlexibility#segments}: at a mandatory stop no new stop task (boarding
 * into an existing stop task as with {@code none}, alighting into the stop task right before); at an on-demand stop only within
 * one of its segments. A segment opened by mandatory stop {@code k} lies between the mandatory stops
 * with index {@code k} and {@code k + 1} in the route (the open segment: up to index 0 of the chained departure, not on the
 * drive to the first departure of a chain). Mandatory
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

		// each stop is judged by the line services of the mandatory stops around it: the plan may hold departures of different
		// routes one after the other
		VehicleEntry entry = insertion.vehicleEntry;
		int end = entry.stops.size();
		FixedStopWaypoint prevOfPickup = lastMandatoryStop(entry, 0, pickup.index);
		FixedStopWaypoint nextOfPickup = firstMandatoryStop(entry, pickup.index, end);
		FixedStopWaypoint prevOfDropoff = lastMandatoryStop(entry, 0, dropoff.index);
		FixedStopWaypoint nextOfDropoff = firstMandatoryStop(entry, dropoff.index, end);

		List<TransitStopFacility> pickupStops = stopsAt(pickup.newWaypoint.getLink().getId());
		List<TransitStopFacility> dropoffStops = stopsAt(dropoff.newWaypoint.getLink().getId());
		boolean pickupMandatory = isMandatory(pickupStops, prevOfPickup, nextOfPickup, lineService);
		boolean dropoffMandatory = isMandatory(dropoffStops, prevOfDropoff, nextOfDropoff, lineService);

		// at a mandatory stop no new stop task: boarding only into an existing one (as the scheduler merges it), alighting
		// only into the stop task right before (the scheduler merges it then)
		if (pickupMandatory && !StopMerge.pickupMergesIntoExistingStop(request, pickup, insertion.vehicleEntry)
			|| dropoffMandatory && !dropoffWithoutDetour) {
			return false;
		}
		if (pickupMandatory && dropoffMandatory) {
			return true;
		}

		FixedStopWaypoint afterPickup = firstMandatoryStop(entry, pickup.index, dropoff.index);
		FixedStopWaypoint beforeDropoff = lastMandatoryStop(entry, pickup.index, dropoff.index);

		return stopAllowed(segmentSpec(prevOfPickup, nextOfPickup, lineService), pickupStops, pickupMandatory, prevOfPickup,
				afterPickup)
			&& stopAllowed(segmentSpec(prevOfDropoff, nextOfDropoff, lineService), dropoffStops, dropoffMandatory, beforeDropoff,
				nextOfDropoff);
	}

	/**
	 * For {@link StopFlexibility#segments}: whether the line serves a stop on both the origin and the destination link of the
	 * request at all (as mandatory stop or within a segment). Other flexibilities serve every request.
	 */
	boolean serves(DrtRequest request, FlexRouteSpec spec) {
		return serves(request, List.of(spec));
	}

	/**
	 * As {@link #serves(DrtRequest, FlexRouteSpec)} for the departures a vehicle runs one after the other: the origin on one of
	 * them and the destination on one of them, not necessarily the same (a ride carried over to a later departure). The order
	 * and the segments are checked per insertion ({@link #refusal}).
	 */
	boolean serves(DrtRequest request, Collection<FlexRouteSpec> specs) {
		if (stopFlexibility != StopFlexibility.segments) {
			return true;
		}
		return specs.stream().anyMatch(spec -> servesLink(spec, request.getFromLink().getId()))
			&& specs.stream().anyMatch(spec -> servesLink(spec, request.getToLink().getId()));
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
				if (fits(segment, before, after)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * A missing mandatory stop before (after) the boarding or alighting fits any segment start (end), as it is already served
	 * (or the plan ends). The open segment needs an earlier departure, though: before the first departure of a chain the vehicle
	 * is on its way to the line and carries no passengers. Each mandatory stop is located in the route of its own departure, so
	 * that the open segment also leads to a departure of another route.
	 */
	static boolean fits(Segment segment, FixedStopWaypoint before, FixedStopWaypoint after) {
		if (segment.isOpenEnd() && before == null
			&& (after == null || !((FixedStopTask) after.getTask()).getLineService().isChainedFromPrevious())) {
			return false;
		}
		int endIndex = segment.isOpenEnd() ? 0 : segment.fromIndex() + 1;
		boolean startFits = before == null || indexOf(before) == segment.fromIndex();
		boolean endFits = after == null || indexOf(after) == endIndex;
		return startFits && endFits;
	}

	private static int indexOf(FixedStopWaypoint waypoint) {
		return specOf(waypoint).mandatoryIndexOf(((FixedStopTask) waypoint.getTask()).getStop());
	}

	private static FlexRouteSpec specOf(FixedStopWaypoint waypoint) {
		return ((FixedStopTask) waypoint.getTask()).getLineService().getSpec();
	}

	/** Mandatory for the departure before or after the stop; the given line service only if the plan has no mandatory stop. */
	private static boolean isMandatory(List<TransitStopFacility> stops, FixedStopWaypoint before, FixedStopWaypoint after,
									   LineService lineService) {
		List<FlexRouteSpec> specs = before == null && after == null ? List.of(lineService.getSpec())
			: Stream.of(before, after).filter(Objects::nonNull).map(SegmentFilter::specOf).toList();
		return stops.stream().anyMatch(stop -> specs.stream().anyMatch(spec -> spec.isMandatory(stop.getId())));
	}

	/** Segments are opened by the mandatory stop before; before the first mandatory stop of the plan, by the route ahead. */
	private static FlexRouteSpec segmentSpec(FixedStopWaypoint before, FixedStopWaypoint after, LineService lineService) {
		if (before != null) {
			return specOf(before);
		}
		return after != null ? specOf(after) : lineService.getSpec();
	}

	private static FixedStopWaypoint lastMandatoryStop(VehicleEntry entry, int from, int to) {
		// backwards from the insertion point: the nearest one ends the search (schedules of a whole day hold ~1,000 stops)
		for (int i = to - 1; i >= from; i--) {
			if (entry.stops.get(i) instanceof FixedStopWaypoint fixed) {
				return fixed;
			}
		}
		return null;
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

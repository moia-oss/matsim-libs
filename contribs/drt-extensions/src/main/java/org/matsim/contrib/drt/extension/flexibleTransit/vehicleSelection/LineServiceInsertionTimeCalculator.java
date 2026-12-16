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

package org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection;

import jakarta.annotation.Nullable;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.LineService;
import org.matsim.contrib.drt.extension.flexibleTransit.ScheduleTimes;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;

import java.util.List;

/**
 * Times of a line service chain inserted after a waypoint of a vehicle: access drive to the first mandatory stop of each service,
 * waiting until its departure, the scheduled service duration, and the drive back to the next planned stop. A chain is infeasible
 * if the vehicle cannot reach a first stop by its latest departure.
 */
public class LineServiceInsertionTimeCalculator {

	private final LeastCostPathCalculator router;
	private final TravelTime travelTime;
	private final Network network;

	public LineServiceInsertionTimeCalculator(
			LeastCostPathCalculator router,
			TravelTime travelTime, Network network) {
		this.router = router;
		this.travelTime = travelTime;
		this.network = network;
	}

	public LineServiceInsertionTimeInfo calculateChainFromStart(
			Waypoint.Start start,
			@Nullable StopWaypoint nextStop,
			List<LineService> services) {

		return calculateChain(
				start.getLink(),
				start.time,
				nextStop,
				services);
	}

	public LineServiceInsertionTimeInfo calculateChainAfterStop(
			StopWaypoint previousStop,
			@Nullable StopWaypoint nextStop,
			List<LineService> services) {

		return calculateChain(
				previousStop.getLink(),
				previousStop.getDepartureTime(),
				nextStop,
				services);
	}

	private LineServiceInsertionTimeInfo calculateChain(
			Link fromLink,
			double fromTime,
			@Nullable StopWaypoint nextStop,
			List<LineService> services) {

		double totalAccessTime = 0.0;
		double totalWaitTime = 0.0;
		double totalServiceDuration = 0.0;

		Link currentLink = fromLink;
		double currentTime = fromTime;

		for (LineService service : services) {

			/*
			 * A service starts at its first mandatory stop: not before the departure time (the vehicle waits there, as in
			 * LineServiceScheduler.addLineService), and at the latest at the latest departure of that stop. Its end is
			 * then the start plus the scheduled time from the first to the last mandatory stop.
			 */
			double departureTime = service.getDeparture().getDepartureTime();
			TransitRouteStop firstStop = service.getMandatoryStops().getFirst();
			double latestStartTime = departureTime + ScheduleTimes.latestDepartureOffset(firstStop);

			Link serviceStartLink =
					network.getLinks().get(firstStop.getStopFacility().getLinkId());

			Link serviceEndLink =
					network.getLinks().get(
							service.getMandatoryStops().getLast()
									.getStopFacility().getLinkId());

			VrpPathWithTravelData accessPath =
					VrpPaths.calcAndCreatePath(
							currentLink,
							serviceStartLink,
							currentTime,
							router,
							travelTime);

			double accessTime = accessPath.getTravelTime();
			double arrivalTime = currentTime + accessTime;

			if (arrivalTime > latestStartTime) {
				return LineServiceInsertionTimeInfo.infeasible();
			}

			double serviceStartTime = Math.max(departureTime, arrivalTime);
			double serviceDuration = getServiceDuration(service);
			double serviceEndTime = serviceStartTime + serviceDuration;

			totalAccessTime += accessTime;
			totalWaitTime += serviceStartTime - arrivalTime;
			totalServiceDuration += serviceDuration;

			currentLink = serviceEndLink;
			currentTime = serviceEndTime;
		}

		double returnTime = 0.0;
		double originalTravelTime = 0.0;

		if (nextStop != null) {

			VrpPathWithTravelData returnPath =
					VrpPaths.calcAndCreatePath(
							currentLink,
							nextStop.getLink(),
							currentTime,
							router,
							travelTime);

			returnTime = returnPath.getTravelTime();

			VrpPathWithTravelData originalPath =
					VrpPaths.calcAndCreatePath(
							fromLink,
							nextStop.getLink(),
							fromTime,
							router,
							travelTime);

			originalTravelTime = originalPath.getTravelTime();
		}

		return new LineServiceInsertionTimeInfo(
				totalAccessTime,
				totalWaitTime,
				returnTime,
				originalTravelTime,
				totalServiceDuration);
	}



	/** Scheduled time from the first to the last mandatory stop, or the travel time of the network route if it has one. */
	static double getServiceDuration(LineService service) {
		double firstToLast =
				ScheduleTimes.arrivalOffset(service.getMandatoryStops().getLast())
						- ScheduleTimes.arrivalOffset(service.getMandatoryStops().getFirst());

		NetworkRoute route = service.getRoute().getRoute();
		return route == null ? firstToLast : route.getTravelTime().orElse(firstToLast);
	}

	public record LineServiceInsertionTimeInfo(
			double accessTime,
			double waitTime,
			double returnTime,
			double originalTravelTime,
			double serviceDuration) {

		public static LineServiceInsertionTimeInfo infeasible() {
			return new LineServiceInsertionTimeInfo(
					Double.POSITIVE_INFINITY,
					Double.POSITIVE_INFINITY,
					Double.POSITIVE_INFINITY,
					0,
					0);
		}

		public boolean isFeasible() {
			return Double.isFinite(accessTime);
		}

		/**
		 * Additional time imposed on the existing vehicle schedule.
		 */
		public double getAdditionalTime() {
			return accessTime
					+ serviceDuration
					+ waitTime
					+ returnTime
					- originalTravelTime;
		}

		/**
		 * Additional driving and service time, without the wait before the line service.
		 */
		public double getAdditionalDriveTime() {
			return getAdditionalTime() - waitTime;
		}
	}
}

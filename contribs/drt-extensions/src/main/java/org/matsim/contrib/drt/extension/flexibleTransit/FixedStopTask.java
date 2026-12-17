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

import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;

/**
 * The stop of a vehicle at a mandatory stop of a line service. Besides the passenger times of a drt stop it is bound by the
 * schedule (see {@link ScheduleTimes}): it may begin no later than the latest arrival, end no earlier than the earliest departure
 * (minimum stop duration, departure time if the stop awaits it) and no later than the latest departure.
 */
public class FixedStopTask extends DefaultDrtStopTask {

	private final TransitRouteStop stop;
	private final LineService lineService;

	public FixedStopTask(double beginTime, double endTime, Link link, TransitRouteStop stop, LineService lineService) {
		super(beginTime, endTime, link);
		this.stop = stop;
		this.lineService = lineService;
	}

	/** The earlier of the latest arrival per schedule and the latest arrival of the alighting passengers, as at any drt stop. */
	@Override
	public double calcLatestArrivalTime() {
		return Math.max(getBeginTime(), Math.min(latestScheduleArrivalTime(), super.calcLatestArrivalTime()));
	}

	/** The latest arrival per schedule only, used if passengers have no maximum travel time. */
	public double calcLatestScheduleArrivalTime() {
		return Math.max(getBeginTime(), latestScheduleArrivalTime());
	}

	private double latestScheduleArrivalTime() {
		return ScheduleTimes.latestArrivalOffset(lineService.getRoute(), stop) + getRouteDepartureTime();
	}

	@Override
	public double calcEarliestArrivalTime() {
		return getBeginTime();
	}

	/** The later of the schedule (minimum stop duration, departure time if awaited) and the boarding of prebooked passengers. */
	@Override
	public double calcEarliestDepartureTime() {
		return earliestDepartureTime(getBeginTime(), calcLatestDepartureTime());
	}

	/**
	 * As {@link #calcEarliestDepartureTime()}, for the stop beginning at {@code beginTime}. The schedule timing updater computes
	 * the end of a shifted stop before it sets the new begin time (see {@link FlexibleTransitStayTaskEndTimeCalculator}).
	 */
	public double calcEarliestDepartureTime(double beginTime) {
		return earliestDepartureTime(beginTime, Math.max(beginTime, latestDepartureBound()));
	}

	private double earliestDepartureTime(double beginTime, double latestDepartureTime) {
		double minimumStopDurationEndTime = beginTime + stop.getMinimumStopDuration();
		OptionalTime earliestDepartureOffset = ScheduleTimes.earliestDepartureOffset(lineService.getRoute(), stop);
		double scheduleEarliest = earliestDepartureOffset.isDefined() ?
				Math.max(getRouteDepartureTime() + earliestDepartureOffset.seconds(), minimumStopDurationEndTime) :
				minimumStopDurationEndTime;

		double passengerEarliest = getPickupRequests().values().stream()
				.mapToDouble(request -> Math.max(beginTime, request.getEarliestStartTime()) + request.getPickupDuration())
				.max()
				.orElse(Double.NEGATIVE_INFINITY);

		return Math.min(Math.max(scheduleEarliest, passengerEarliest), latestDepartureTime);
	}

	/** The earlier of the schedule's latest departure and the latest start of boarding passengers, but not before the end. */
	@Override
	public double calcLatestDepartureTime() {
		return Math.max(getEndTime(), latestDepartureBound());
	}

	private double latestDepartureBound() {
		double latestRequestDepartureTime = getPickupRequests().values()
				.stream()
				.mapToDouble(request -> request.getLatestStartTime())
				.min()
				.orElse(Double.MAX_VALUE);
		double latestScheduleDepartureTime = ScheduleTimes.latestDepartureOffset(stop) + getRouteDepartureTime();
		return Math.min(latestRequestDepartureTime, latestScheduleDepartureTime);
	}

	public TransitRouteStop getStop() {
		return stop;
	}

	public double getRouteDepartureTime() {
		return lineService.getDeparture().getDepartureTime();
	}

	public LineService getLineService() {
		return lineService;
	}

	@Override
	public String toString() {
		return stop.getStopFacility().getName() + " - " + super.toString();
	}
}

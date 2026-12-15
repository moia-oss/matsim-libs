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

import org.matsim.contrib.drt.schedule.DrtStayTaskEndTimeCalculator;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.schedule.ScheduleTimingUpdater;
import org.matsim.contrib.dvrp.schedule.StayTask;

/**
 * As {@link DrtStayTaskEndTimeCalculator}, but a shifted mandatory stop takes its earliest departure from the new begin time.
 * The schedule timing updater sets the begin time only after computing the end, so with the old begin time a vehicle arriving
 * early waited until its previously planned arrival, also where the schedule allows an early departure.
 */
final class FlexibleTransitStayTaskEndTimeCalculator implements ScheduleTimingUpdater.StayTaskEndTimeCalculator {

	private final DrtStayTaskEndTimeCalculator delegate;
	private final StopTimeCalculator stopTimeCalculator;

	FlexibleTransitStayTaskEndTimeCalculator(StopTimeCalculator stopTimeCalculator) {
		this.delegate = new DrtStayTaskEndTimeCalculator(stopTimeCalculator);
		this.stopTimeCalculator = stopTimeCalculator;
	}

	@Override
	public double calcNewEndTime(DvrpVehicle vehicle, StayTask task, double newBeginTime) {
		if (task instanceof FixedStopTask stop) {
			return Math.max(stop.calcEarliestDepartureTime(newBeginTime),
					stopTimeCalculator.shiftEndTime(vehicle, stop, newBeginTime));
		}
		return delegate.calcNewEndTime(vehicle, task, newBeginTime);
	}
}

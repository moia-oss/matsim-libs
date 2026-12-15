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

import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.schedule.CapacityChangeTask;

/**
 * Whether a pickup is added to an existing stop task instead of creating a new one. At a mandatory stop of a line
 * service this is the only allowed way to board: the stop may be extended, but no extra stop is created.
 * <p>
 * A pickup at insertion index {@code i} follows waypoint {@code i}: index 0 is the vehicle's start (its current task),
 * index {@code i >= 1} is the planned stop {@code i - 1}. The condition mirrors {@code canMergePickup} in
 * {@code DefaultRequestInsertionScheduler}, so that this filter and the scheduler agree: the stop task is on the
 * request's origin link, is not a capacity change, and does not end before the request may start. At index 0 only an
 * ongoing stop task can be merged into; a stay (e.g. at the terminus) or a drive would get a new stop task.
 */
final class StopMerge {

	private StopMerge() {
	}

	static boolean pickupMergesIntoExistingStop(DrtRequest request, InsertionGenerator.InsertionPoint pickup,
			VehicleEntry vehicleEntry) {
		DrtStopTask stopTask;
		if (pickup.index == 0) {
			stopTask = vehicleEntry.start.task.filter(DrtStopTask.class::isInstance).map(DrtStopTask.class::cast)
					.orElse(null);
		} else {
			stopTask = vehicleEntry.stops.get(pickup.index - 1).getTask();
		}
		return stopTask != null
				&& !(stopTask instanceof CapacityChangeTask)
				&& stopTask.getLink().getId().equals(request.getFromLink().getId())
				&& stopTask.calcLatestDepartureTime() >= request.getEarliestStartTime();
	}
}

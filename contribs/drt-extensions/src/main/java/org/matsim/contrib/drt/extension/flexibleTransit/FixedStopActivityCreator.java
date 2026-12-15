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

import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.contrib.dvrp.vrpagent.VrpAgentLogic;
import org.matsim.contrib.dynagent.DynAction;
import org.matsim.contrib.dynagent.DynAgent;
import org.matsim.core.api.experimental.events.EventsManager;

/**
 * Wraps the drt action creator: when a vehicle starts a {@link FixedStopTask}, it throws a {@link FixedStopArrivalEvent} and
 * tells the {@link LineServiceManager} that the stop is reached. The action itself comes from the delegate.
 */
class FixedStopActivityCreator implements VrpAgentLogic.DynActionCreator {

	private final VrpAgentLogic.DynActionCreator delegate;
	private final EventsManager eventsManager;
	private final String mode;

	private final LineServiceManager lineServiceManager;

	FixedStopActivityCreator(VrpAgentLogic.DynActionCreator delegate, EventsManager eventsManager, String mode,
			LineServiceManager lineServiceManager) {
		this.delegate = delegate;
		this.eventsManager = eventsManager;
		this.mode = mode;
		this.lineServiceManager = lineServiceManager;
	}

	@Override
	public DynAction createAction(DynAgent dynAgent, DvrpVehicle vehicle, double now) {
		Task task = vehicle.getSchedule().getCurrentTask();

		if (task instanceof FixedStopTask fixedStopTask) {
			LineService lineService = fixedStopTask.getLineService();
			FixedStopArrivalEvent fixedStopArrivalEvent = new FixedStopArrivalEvent(now, mode,
					lineService.getLine().getId(),
					lineService.getRoute().getId(),
					lineService.getDeparture().getId(),
					fixedStopTask.getStop().getStopFacility().getId(),
					vehicle.getId(),
					fixedStopTask.getLink().getId());
			eventsManager.processEvent(fixedStopArrivalEvent);
			lineServiceManager.arrival(vehicle, fixedStopTask);
		}

		return delegate.createAction(dynAgent, vehicle, now);
	}
}


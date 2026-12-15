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

import jakarta.validation.constraints.NotNull;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.contrib.dvrp.vrpagent.VrpAgentLogic;
import org.matsim.contrib.dynagent.DynAction;
import org.matsim.contrib.dynagent.DynAgent;
import org.matsim.contrib.evrp.EvDvrpVehicle;
import org.matsim.contrib.evrp.tracker.OfflineETaskTracker;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.framework.MobsimTimer;

public class FixedStopActivityCreator implements VrpAgentLogic.DynActionCreator {

	private final VrpAgentLogic.DynActionCreator delegate;
	private final EventsManager eventsManager;

	private final MobsimTimer timer;
	private final String mode;

	private final LineServiceManager lineServiceManager;

	/**
	 * Constructor for both standard and electric vehicles
	 */
	public FixedStopActivityCreator(VrpAgentLogic.DynActionCreator delegate, EventsManager eventsManager, @NotNull MobsimTimer timer, String mode, LineServiceManager lineServiceManager) {
		this.delegate = delegate;
		this.eventsManager = eventsManager;
		this.timer = timer;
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

		// For all other task types, delegate to the provided delegate
		DynAction action = delegate.createAction(dynAgent, vehicle, now);

		return action;
	}

	/**
	 * Initialize the task tracker for an electric vehicle task
	 */
	private void initEvTaskTracker(Task task, EvDvrpVehicle vehicle) {
		if (task.getTaskTracker() == null) {
			task.initTaskTracker(new OfflineETaskTracker(vehicle, timer));
		}
	}
}


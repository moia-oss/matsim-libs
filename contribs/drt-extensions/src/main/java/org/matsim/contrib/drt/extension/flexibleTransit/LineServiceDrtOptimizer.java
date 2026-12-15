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

import org.matsim.contrib.drt.optimizer.DrtOptimizer;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.core.mobsim.framework.events.MobsimBeforeSimStepEvent;

/** A drt optimizer that also schedules the line services ({@link LineServiceManager}) in every simulation step. */
public class LineServiceDrtOptimizer implements DrtOptimizer {

	private final DrtOptimizer optimizer;
	private final LineServiceManager lineServiceManager;


	public LineServiceDrtOptimizer(DrtOptimizer optimizer, LineServiceManager lineServiceManager) {
		this.optimizer = optimizer;
		this.lineServiceManager = lineServiceManager;
	}

	@Override
	public void nextTask(DvrpVehicle vehicle) {
		this.optimizer.nextTask(vehicle);
	}


	@Override
	public void notifyMobsimBeforeSimStep(MobsimBeforeSimStepEvent e) {
		this.optimizer.notifyMobsimBeforeSimStep(e);
		lineServiceManager.doSimStep(e.getSimulationTime());
	}

	@Override
	public void requestSubmitted(Request request) {
		this.optimizer.requestSubmitted(request);
	}

}

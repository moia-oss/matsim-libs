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
import org.matsim.api.core.v01.events.Event;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.events.handler.BasicEventHandler;

/** Logs the number of cancelled line service chains and departures of a mode at the end of each iteration. */
final class LineServiceCancellationCounter implements BasicEventHandler, IterationEndsListener {

	private static final Logger log = LogManager.getLogger(LineServiceCancellationCounter.class);

	private final String mode;
	private int chains;
	private int services;

	LineServiceCancellationCounter(String mode) {
		this.mode = mode;
	}

	@Override
	public void handleEvent(Event event) {
		if (event instanceof LineServiceCancelledEvent cancelled && cancelled.getMode().equals(mode)) {
			chains++;
			services += cancelled.getServices();
		}
	}

	@Override
	public void reset(int iteration) {
		chains = 0;
		services = 0;
	}

	@Override
	public void notifyIterationEnds(IterationEndsEvent event) {
		if (chains > 0) {
			log.warn("Mode {}, iteration {}: {} line service chains ({} departures) cancelled, no vehicle found", mode,
					event.getIteration(), chains, services);
		}
	}

	int chains() {
		return chains;
	}

	int services() {
		return services;
	}
}

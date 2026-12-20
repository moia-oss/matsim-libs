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

import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.core.controler.Controler;

/** Installs flexible transit for a drt mode that has {@link FlexibleTransitParams}. */
public final class FlexibleTransit {

	private FlexibleTransit() {
	}

	/**
	 * Adds the line service modules for the mode. Prebooking, if wanted, is installed separately, as for any drt mode.
	 *
	 * @throws IllegalArgumentException if the mode has no {@link FlexibleTransitParams}
	 */
	public static void install(Controler controller, DrtWithExtensionsConfigGroup drtCfg) {
		FlexibleTransitParams flexParams = drtCfg.getFlexibleTransitParams().orElseThrow(() -> new IllegalArgumentException(
			"drt mode " + drtCfg.getMode() + " has no " + FlexibleTransitParams.SET_NAME + " parameter set"));
		requireStopCompression(drtCfg);
		controller.addOverridingQSimModule(new LineServiceQSimModule(drtCfg, flexParams));
		controller.addOverridingModule(new LineServiceModule(drtCfg, flexParams));
	}

	/**
	 * A flexible line's vehicles wait inside the stop task of a mandatory stop until its departure (and for prebooked
	 * passengers). Only with {@code stopCompression} does the insertion search count that waiting as slack; without it, a stop
	 * that waits looks as if it had none, and insertions before it are refused or misjudged.
	 *
	 * @throws IllegalArgumentException if the mode has stop compression switched off
	 */
	static void requireStopCompression(DrtConfigGroup drtCfg) {
		if (!drtCfg.isStopCompression()) {
			throw new IllegalArgumentException("drt mode " + drtCfg.getMode() + " runs flexible transit, which needs "
				+ "stopCompression = true: its vehicles wait inside the stops of mandatory stops, and only then is that waiting "
				+ "counted as slack for insertions");
		}
	}
}

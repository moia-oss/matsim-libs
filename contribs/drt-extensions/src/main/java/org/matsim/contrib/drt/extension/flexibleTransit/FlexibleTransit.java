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
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.core.controler.Controler;

/** Installs flexible transit for a drt mode that has {@link FlexibleTransitParams}. */
public final class FlexibleTransit {

	private FlexibleTransit() {
	}

	/**
	 * Adds the line service modules for the mode. Prebooking, if wanted, is installed separately, as for any drt mode.
	 *
	 * @param requiredCapacity vehicle capacity needed to run a line service (inserted where no passenger is on board)
	 * @throws IllegalArgumentException if the mode has no {@link FlexibleTransitParams}
	 */
	public static void install(Controler controller, DrtWithExtensionsConfigGroup drtCfg, DvrpLoad requiredCapacity) {
		FlexibleTransitParams flexParams = drtCfg.getFlexibleTransitParams().orElseThrow(() -> new IllegalArgumentException(
			"drt mode " + drtCfg.getMode() + " has no " + FlexibleTransitParams.SET_NAME + " parameter set"));
		controller.addOverridingQSimModule(new LineServiceQSimModule(drtCfg, flexParams, requiredCapacity));
		controller.addOverridingModule(new LineServiceModule(drtCfg, flexParams));
	}
}

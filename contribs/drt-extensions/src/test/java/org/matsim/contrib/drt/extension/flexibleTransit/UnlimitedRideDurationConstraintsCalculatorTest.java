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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;

class UnlimitedRideDurationConstraintsCalculatorTest {

	@Test
	void removesOnlyTheMaximumRideDuration() {
		DrtRouteConstraints limited = new DrtRouteConstraints(900, 800, 600, 120, 30, true);

		DrtRouteConstraints c = new UnlimitedRideDurationConstraintsCalculator(
				(departure, access, egress, person, attributes, rideTime, distance) -> limited)
				.calculateRouteConstraints(0, null, null, null, null, 300, 3000);

		assertThat(c).isEqualTo(new DrtRouteConstraints(900, Double.POSITIVE_INFINITY, 600, 120, 30, true));
	}
}

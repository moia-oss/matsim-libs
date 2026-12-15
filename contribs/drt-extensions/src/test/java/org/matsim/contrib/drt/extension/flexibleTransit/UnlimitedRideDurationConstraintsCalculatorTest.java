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

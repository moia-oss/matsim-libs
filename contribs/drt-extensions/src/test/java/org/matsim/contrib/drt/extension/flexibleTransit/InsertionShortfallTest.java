package org.matsim.contrib.drt.extension.flexibleTransit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood. */
class InsertionShortfallTest {

	private static final double NO_LIMIT = Double.POSITIVE_INFINITY;

	@Test
	void anInsertionWithinItsSlackAndLimitsFallsShortByNothing() {
		assertThat(InsertionShortfall.of(60, 60, 30, 30, 100, 200, NO_LIMIT, NO_LIMIT, NO_LIMIT, true, true))
				.isEqualTo(new InsertionShortfall(0, 0));
	}

	@Test
	void theVehicleShortfallIsTheLargerOfThePickupAndTheDropoffMiss() {
		// pickup costs 50 s with 20 s slack (30 short), dropoff costs 90 s with 40 s slack (50 short)
		assertThat(InsertionShortfall.of(20, 40, 50, 90, 100, 200, NO_LIMIT, NO_LIMIT, NO_LIMIT, true, true).vehicleS())
				.isEqualTo(50);
	}

	@Test
	void thePassengerShortfallIsTheLargestMissOfLatestStartLatestArrivalAndMaximumRide() {
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 130, 300, 100, NO_LIMIT, NO_LIMIT, true, true).passengerS()).isEqualTo(30);
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 100, 300, 100, 280, NO_LIMIT, true, true).passengerS()).isEqualTo(20);
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 100, 300, 100, 300, 150, true, true).passengerS()).isEqualTo(50);
	}

	@Test
	void thePassengersLimitsCountOnlyWhereTheCostStrategyChecksThem() {
		// misses latest start by 30, latest arrival by 100, maximum ride by 120
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 130, 300, 100, 200, 50, false, false).passengerS()).isZero();
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 130, 300, 100, 200, 50, true, false).passengerS()).isEqualTo(30);
		assertThat(InsertionShortfall.of(60, 60, 0, 0, 130, 300, 100, 200, 50, false, true).passengerS()).isEqualTo(120);
	}
}

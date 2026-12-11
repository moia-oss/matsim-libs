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

package org.matsim.analysis.pt.stats;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;

import java.util.List;
import java.util.function.ToDoubleFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class PtStatsSummariesTest {

	private static final ToDoubleFunction<PtTripRecord> DIRECT_DISTANCE_1000 = trip -> 1000;
	private static final PtStatsData.Delays NO_DELAYS = new PtStatsData.Delays(0, 0);

	@Test
	void transferTrip_splitsInitialAndTransferWait() {
		PtTripRecord trip = completedTrip(0, 900,
			leg(100, 160, 400, 1000),
			leg(400, 520, 700, 2000));

		PtCustomerStats stats = customerStats(trip);

		assertThat(stats.rides()).isEqualTo(1);
		assertThat(stats.legs()).isEqualTo(2);
		assertThat(stats.transfersMean()).isEqualTo(1);
		assertThat(stats.waitAverage()).isEqualTo(60);
		assertThat(stats.transferWaitAverage()).isEqualTo(120);
		assertThat(stats.inVehicleTravelTimeMean()).isEqualTo(240 + 180);
		assertThat(stats.distanceMean_m()).isEqualTo(3000);
		assertThat(stats.totalTravelTimeMean()).isEqualTo(900);
	}

	@Test
	void waitDistribution_initialAndTransferSeparately() {
		// initial waits 100..500; transfer waits 10..50
		PtCustomerStats stats = customerStats(
			completedTrip(0, 2000, leg(0, 100, 1000, 1), leg(1000, 1010, 1500, 1)),
			completedTrip(0, 2000, leg(0, 200, 1000, 1), leg(1000, 1020, 1500, 1)),
			completedTrip(0, 2000, leg(0, 300, 1000, 1), leg(1000, 1030, 1500, 1)),
			completedTrip(0, 2000, leg(0, 400, 1000, 1), leg(1000, 1040, 1500, 1)),
			completedTrip(0, 2000, leg(0, 500, 1000, 1), leg(1000, 1050, 1500, 1)));

		// commons-math default percentile: position p(n+1)/100, linear interpolation, capped at the extremes
		assertThat(stats.waitAverage()).isEqualTo(300);
		assertThat(stats.waitMax()).isEqualTo(500);
		assertThat(stats.waitMedian()).isEqualTo(300);
		assertThat(stats.waitP75()).isEqualTo(450);
		assertThat(stats.waitP95()).isEqualTo(500);
		assertThat(stats.transferWaitAverage()).isEqualTo(30);
		assertThat(stats.transferWaitMax()).isEqualTo(50);
		assertThat(stats.transferWaitMedian()).isEqualTo(30);
		assertThat(stats.transferWaitP95()).isEqualTo(50);
	}

	@Test
	void legWithoutWaitingEvent_isLeftOutOfTheWaits() {
		PtCustomerStats stats = customerStats(
			completedTrip(0, 900, leg(100, 160, 400, 1)),
			completedTrip(0, 900, leg(Double.NaN, 160, 400, 1)));

		assertThat(stats.waitAverage()).isEqualTo(60);
		assertThat(stats.legs()).isEqualTo(2);
	}

	@Test
	void waitPercentages_countWaitsStrictlyBelowThreshold() {
		PtCustomerStats stats = customerStats(
			completedTrip(0, 2000, leg(0, 300, 1000, 1)),
			completedTrip(0, 2000, leg(0, 600, 1000, 1)),
			completedTrip(0, 2000, leg(0, 800, 1000, 1)),
			completedTrip(0, 2000, leg(0, 1000, 1500, 1)));

		assertThat(stats.waitPercentageBelow10min()).isEqualTo(25);
		assertThat(stats.waitPercentageBelow15min()).isEqualTo(75);
	}

	@Test
	void deniedBoarding_ratePerBoardingAttempt() {
		PtTripRecord trip = new PtTripRecord(Id.createPersonId("p"), 0, 900, Id.createLinkId("a"), Id.createLinkId("b"), true,
			List.of(leg(100, 400, 800, 1)), 1, 1);

		PtCustomerStats stats = customerStats(trip);

		assertThat(stats.deniedBoardings()).isEqualTo(1);
		assertThat(stats.deniedBoardingRate()).isEqualTo(0.5);
		assertThat(stats.waitAverage()).as("the wait goes on after the denied boarding").isEqualTo(300);
	}

	@Test
	void stuckTrip_countsForStuckAndDeniedButNotForMeans() {
		PtTripRecord completed = completedTrip(0, 900, leg(100, 160, 400, 1000));
		PtTripRecord stuck = new PtTripRecord(Id.createPersonId("stuck"), 0, Double.NaN, Id.createLinkId("a"), null, false,
			List.of(), 0, 2);

		PtCustomerStats stats = customerStats(completed, stuck);

		assertThat(stats.rides()).isEqualTo(1);
		assertThat(stats.stuck()).isEqualTo(1);
		assertThat(stats.stuckRate()).isEqualTo(0.5);
		assertThat(stats.deniedBoardingRate()).isEqualTo(2.0 / 3);
		assertThat(stats.totalTravelTimeMean()).isEqualTo(900);
	}

	@Test
	void fare_perRide() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1)), completedTrip(0, 900, leg(100, 160, 400, 1))),
			List.of(), 5);

		assertThat(PtStatsSummaries.customerStats(data, DIRECT_DISTANCE_1000).fareMean()).isEqualTo(2.5);
	}

	@Test
	void noTrips_meansAreNaNAndFareIsTheSum() {
		PtCustomerStats stats = PtStatsSummaries.customerStats(data(List.of(), List.of(), 3), DIRECT_DISTANCE_1000);

		assertThat(stats.rides()).isZero();
		assertThat(stats.waitAverage()).isNaN();
		assertThat(stats.directDistanceMean_m()).isNaN();
		assertThat(stats.fareMean()).as("divided by 1 without rides, as in DRT").isEqualTo(3);
	}

	@Test
	void vehicleStats_distancesAndRatios() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1)), completedTrip(0, 900, leg(100, 160, 400, 1))),
			List.of(
				vehicle(0, 3600, 3000, 2, 1000, 1000, 0, 50_000),
				vehicle(0, 7200, 6000, 3, 2000, 500, 3000, 100_000)),
			0);

		PtVehicleStats stats = PtStatsSummaries.vehicleStats(data, PtStatsSummaries.customerStats(data, DIRECT_DISTANCE_1000));

		assertThat(stats.vehicles()).isEqualTo(2);
		assertThat(stats.departures()).isEqualTo(5);
		assertThat(stats.totalServiceDuration()).isEqualTo(3600 + 7200);
		assertThat(stats.totalRevenueDuration()).isEqualTo(3000 + 6000);
		assertThat(stats.totalDistance()).isEqualTo(3000);
		assertThat(stats.totalEmptyDistance()).isEqualTo(1500);
		assertThat(stats.emptyRatio()).isEqualTo(0.5);
		assertThat(stats.totalPassengerDistanceTraveled()).isEqualTo(3000);
		assertThat(stats.averageDrivenDistance()).isEqualTo(1500);
		assertThat(stats.averageEmptyDistance()).isEqualTo(750);
		assertThat(stats.averagePassengerDistanceTraveled()).isEqualTo(1500);
		assertThat(stats.totalSeatDistance()).isEqualTo(150_000);
		assertThat(stats.passengerDistanceFactor()).isEqualTo(1);
		assertThat(stats.detour()).as("driven / (rides * direct mean) = 3000 / (2 * 1000)").isEqualTo(1.5);
		assertThat(stats.loadFactor()).isCloseTo(3000.0 / 150_000, within(1e-12));
	}

	@Test
	void vehicleStats_delayMeans() {
		PtStatsData data = new PtStatsData(List.of(), List.of(), 0, new PtStatsData.Delays(60, 3), new PtStatsData.Delays(-30, 2));

		PtVehicleStats stats = PtStatsSummaries.vehicleStats(data, PtStatsSummaries.customerStats(data, DIRECT_DISTANCE_1000));

		assertThat(stats.arrivalDelayMean()).isEqualTo(20);
		assertThat(stats.departureDelayMean()).isEqualTo(-15);
	}

	private static PtCustomerStats customerStats(PtTripRecord... trips) {
		return PtStatsSummaries.customerStats(data(List.of(trips), List.of(), 0), DIRECT_DISTANCE_1000);
	}

	private static PtStatsData data(List<PtTripRecord> trips, List<PtVehicleRecord> vehicles, double fareSum) {
		return new PtStatsData(trips, vehicles, fareSum, NO_DELAYS, NO_DELAYS);
	}

	private static PtLegRecord leg(double waitStart, double boarding, double alighting, double distance) {
		return new PtLegRecord(waitStart, boarding, alighting, distance);
	}

	private static PtTripRecord completedTrip(double departure, double arrival, PtLegRecord... legs) {
		return new PtTripRecord(Id.createPersonId("p"), departure, arrival, Id.createLinkId("a"), Id.createLinkId("b"), true,
			List.of(legs), legs.length, 0);
	}

	private static PtVehicleRecord vehicle(double firstStart, double lastEnd, double revenue, int departures, double distance,
										   double empty, double passengerDistance, double seatDistance) {
		return new PtVehicleRecord(Id.createVehicleId("v"), firstStart, lastEnd, revenue, departures, distance, empty,
			passengerDistance, seatDistance);
	}
}

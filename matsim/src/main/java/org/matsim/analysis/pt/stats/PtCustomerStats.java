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

import java.util.function.ToDoubleFunction;

/**
 * One row of {@code pt_customer_stats.csv}. Columns named as in {@code drt_customer_stats} mean the same, with one PT trip
 * in place of one DRT ride. Means are over completed trips; denied boardings and stuck agents also count stuck trips.
 *
 * @param rides                    completed transit trips
 * @param legs                     transit rides (boardings) in completed trips
 * @param waitAverage              initial wait: arrival at the first stop until boarding the first vehicle
 * @param transferWaitAverage      waits before the second and later rides of a trip
 * @param inVehicleTravelTimeMean  per trip, summed over its rides
 * @param distanceMean_m           in-vehicle network distance per trip
 * @param directDistanceMean_m     car shortest-path distance from trip origin to destination
 * @param totalTravelTimeMean      door to door, walks and waits included
 * @param fareMean                 transit fare income, refunds included, per trip
 * @param deniedBoardingRate       deniedBoardings / (boardings + deniedBoardings)
 * @param stuckRate                stuck / (rides + stuck)
 */
public record PtCustomerStats(int rides, int legs, double transfersMean, double waitAverage, double waitMax, double waitP95,
							  double waitP75, double waitMedian, double waitPercentageBelow10min, double waitPercentageBelow15min,
							  double transferWaitAverage, double transferWaitMax, double transferWaitP95, double transferWaitMedian,
							  double inVehicleTravelTimeMean, double distanceMean_m, double directDistanceMean_m,
							  double totalTravelTimeMean, double fareMean, int deniedBoardings, double deniedBoardingRate, int stuck,
							  double stuckRate) {

	/** The row whose columns have the given values; the inverse of {@link Column#value}. */
	static PtCustomerStats fromColumns(ToDoubleFunction<Column> value) {
		return new PtCustomerStats((int) value.applyAsDouble(Column.RIDES), (int) value.applyAsDouble(Column.LEGS),
			value.applyAsDouble(Column.TRANSFERS_MEAN), value.applyAsDouble(Column.WAIT_AVERAGE), value.applyAsDouble(Column.WAIT_MAX),
			value.applyAsDouble(Column.WAIT_P95), value.applyAsDouble(Column.WAIT_P75), value.applyAsDouble(Column.WAIT_MEDIAN),
			value.applyAsDouble(Column.PERCENTAGE_WT_BELOW_10), value.applyAsDouble(Column.PERCENTAGE_WT_BELOW_15),
			value.applyAsDouble(Column.TRANSFER_WAIT_AVERAGE), value.applyAsDouble(Column.TRANSFER_WAIT_MAX),
			value.applyAsDouble(Column.TRANSFER_WAIT_P95), value.applyAsDouble(Column.TRANSFER_WAIT_MEDIAN),
			value.applyAsDouble(Column.IN_VEHICLE_TRAVEL_TIME_MEAN), value.applyAsDouble(Column.DISTANCE_M_MEAN),
			value.applyAsDouble(Column.DIRECT_DISTANCE_M_MEAN), value.applyAsDouble(Column.TOTAL_TRAVEL_TIME_MEAN),
			value.applyAsDouble(Column.FARE_ALL_REFERENCES_MEAN), (int) value.applyAsDouble(Column.DENIED_BOARDINGS),
			value.applyAsDouble(Column.DENIED_BOARDING_RATE), (int) value.applyAsDouble(Column.STUCK), value.applyAsDouble(Column.STUCK_RATE));
	}

	enum Column implements StatsColumn<PtCustomerStats> {
		/** Completed trips whose analysis main mode is a transit mode. */
		RIDES("rides", PtCustomerStats::rides),
		/** Transit rides (vehicle boardings) of completed trips; a chained departure stays one ride. */
		LEGS("legs", PtCustomerStats::legs),
		/** Mean over completed trips of max(rides of the trip − 1, 0). */
		TRANSFERS_MEAN("transfers_mean", PtCustomerStats::transfersMean),
		/** Initial wait [s] = first boarding − AgentWaitingForPt at the first stop; mean. Denied boardings extend it. */
		WAIT_AVERAGE("wait_average", PtCustomerStats::waitAverage),
		/** Initial wait [s], maximum. */
		WAIT_MAX("wait_max", PtCustomerStats::waitMax),
		/** Initial wait [s], 95th percentile (commons-math default estimation, as in DRT). */
		WAIT_P95("wait_p95", PtCustomerStats::waitP95),
		/** Initial wait [s], 75th percentile. */
		WAIT_P75("wait_p75", PtCustomerStats::waitP75),
		/** Initial wait [s], median. */
		WAIT_MEDIAN("wait_median", PtCustomerStats::waitMedian),
		/** Share of initial waits strictly below 600 s, in percent. */
		PERCENTAGE_WT_BELOW_10("percentage_WT_below_10", PtCustomerStats::waitPercentageBelow10min),
		/** Share of initial waits strictly below 900 s, in percent. */
		PERCENTAGE_WT_BELOW_15("percentage_WT_below_15", PtCustomerStats::waitPercentageBelow15min),
		/** Wait [s] before the 2nd and later rides of a trip, mean. */
		TRANSFER_WAIT_AVERAGE("transferWait_average", PtCustomerStats::transferWaitAverage),
		/** Transfer wait [s], maximum. */
		TRANSFER_WAIT_MAX("transferWait_max", PtCustomerStats::transferWaitMax),
		/** Transfer wait [s], 95th percentile. */
		TRANSFER_WAIT_P95("transferWait_p95", PtCustomerStats::transferWaitP95),
		/** Transfer wait [s], median. */
		TRANSFER_WAIT_MEDIAN("transferWait_median", PtCustomerStats::transferWaitMedian),
		/** Per trip Σ (alighting − boarding) over its rides [s]; mean over completed trips. */
		IN_VEHICLE_TRAVEL_TIME_MEAN("inVehicleTravelTime_mean", PtCustomerStats::inVehicleTravelTimeMean),
		/** Per trip Σ length of links entered by the vehicle while aboard [m]; mean over completed trips. */
		DISTANCE_M_MEAN("distance_m_mean", PtCustomerStats::distanceMean_m),
		/** Fastest car path from first departure link to last arrival link [m], path + destination link; mean. */
		DIRECT_DISTANCE_M_MEAN("directDistance_m_mean", PtCustomerStats::directDistanceMean_m),
		/** Door to door [s] = last arrival − first departure, walks and waits included; mean. */
		TOTAL_TRAVEL_TIME_MEAN("totalTravelTime_mean", PtCustomerStats::totalTravelTimeMean),
		/** −Σ PersonMoneyEvent amounts with a transit transaction partner (refunds included) / max(rides, 1), as in DRT. */
		FARE_ALL_REFERENCES_MEAN("fareAllReferences_mean", PtCustomerStats::fareMean),
		/** BoardingDeniedEvents in all transit trips, stuck ones included. */
		DENIED_BOARDINGS("deniedBoardings", PtCustomerStats::deniedBoardings),
		/** deniedBoardings / (boardings + deniedBoardings), all transit trips. */
		DENIED_BOARDING_RATE("deniedBoardingRate", PtCustomerStats::deniedBoardingRate),
		/** Transit trips ended by a PersonStuckEvent. */
		STUCK("stuck", PtCustomerStats::stuck),
		/** stuck / (rides + stuck). */
		STUCK_RATE("stuckRate", PtCustomerStats::stuckRate);

		private final String header;
		private final ToDoubleFunction<PtCustomerStats> value;

		Column(String header, ToDoubleFunction<PtCustomerStats> value) {
			this.header = header;
			this.value = value;
		}

		@Override
		public String header() {
			return header;
		}

		@Override
		public double value(PtCustomerStats row) {
			return value.applyAsDouble(row);
		}
	}
}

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

import jakarta.annotation.Nullable;
import org.apache.commons.math3.stat.descriptive.DescriptiveStatistics;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.misc.StatisticsUtils;

import java.util.List;
import java.util.function.ToDoubleFunction;

/** Turns the records of one iteration into one row of each stats file. */
public final class PtStatsSummaries {

	private static final double TEN_MINUTES = 600;
	private static final double FIFTEEN_MINUTES = 900;

	private PtStatsSummaries() {
	}

	public record Rows(PtCustomerStats customerStats, PtVehicleStats vehicleStats) {
	}

	/**
	 * Both rows, with direct distances routed on the car network.
	 *
	 * @param carNetwork    from {@link CarDirectDistance#carNetwork(Network)}, built once per run
	 * @param carTravelTime the iteration's car travel times; null if the scenario has none, which leaves the direct distance NaN
	 * @param timeBinSize   bin size of the travel time calculator
	 */
	public static Rows summarize(PtStatsData data, Network network, Network carNetwork, @Nullable TravelTime carTravelTime,
								 LeastCostPathCalculatorFactory routerFactory, double timeBinSize) {
		PtCustomerStats customerStats = customerStats(data,
			CarDirectDistance.forTrips(network, carNetwork, carTravelTime, routerFactory, timeBinSize));
		return new Rows(customerStats, vehicleStats(data, customerStats));
	}

	/**
	 * @param directDistance car shortest-path distance of a completed trip
	 */
	static PtCustomerStats customerStats(PtStatsData data, ToDoubleFunction<PtTripRecord> directDistance) {
		List<PtTripRecord> completed = data.trips().stream().filter(PtTripRecord::completed).toList();

		DescriptiveStatistics waits = new DescriptiveStatistics();
		DescriptiveStatistics transferWaits = new DescriptiveStatistics();
		DescriptiveStatistics transfers = new DescriptiveStatistics();
		DescriptiveStatistics inVehicleTimes = new DescriptiveStatistics();
		DescriptiveStatistics distances = new DescriptiveStatistics();
		DescriptiveStatistics directDistances = new DescriptiveStatistics();
		DescriptiveStatistics travelTimes = new DescriptiveStatistics();
		int legs = 0;
		for (PtTripRecord trip : completed) {
			legs += trip.legs().size();
			for (int i = 0; i < trip.legs().size(); i++) {
				double wait = trip.legs().get(i).waitTime();
				if (Double.isFinite(wait)) {
					(i == 0 ? waits : transferWaits).addValue(wait);
				}
			}
			transfers.addValue(trip.transfers());
			inVehicleTimes.addValue(trip.inVehicleTime());
			distances.addValue(trip.inVehicleDistance_m());
			directDistances.addValue(directDistance.applyAsDouble(trip));
			travelTimes.addValue(trip.travelTime());
		}

		int rides = completed.size();
		int boardings = data.trips().stream().mapToInt(PtTripRecord::boardings).sum();
		int denied = data.trips().stream().mapToInt(PtTripRecord::deniedBoardings).sum();
		int stuck = data.trips().size() - rides;

		return new PtCustomerStats(rides, legs, transfers.getMean(),
			waits.getMean(), waits.getMax(), waits.getPercentile(95), waits.getPercentile(75), waits.getPercentile(50),
			StatisticsUtils.percentageBelow(waits, TEN_MINUTES), StatisticsUtils.percentageBelow(waits, FIFTEEN_MINUTES),
			transferWaits.getMean(), transferWaits.getMax(), transferWaits.getPercentile(95), transferWaits.getPercentile(50),
			inVehicleTimes.getMean(), distances.getMean(), directDistances.getMean(), travelTimes.getMean(),
			// as in DRT: all fare income, divided by served rides (by 1 without rides)
			data.fareSum() / (rides == 0 ? 1 : rides),
			denied, (double) denied / (boardings + denied),
			stuck, (double) stuck / (rides + stuck));
	}

	static PtVehicleStats vehicleStats(PtStatsData data, PtCustomerStats customerStats) {
		DescriptiveStatistics driven = new DescriptiveStatistics();
		DescriptiveStatistics empty = new DescriptiveStatistics();
		DescriptiveStatistics passengerDistance = new DescriptiveStatistics();
		double serviceDuration = 0;
		double revenueDuration = 0;
		double seatDistance = 0;
		int departures = 0;
		for (PtVehicleRecord vehicle : data.vehicles()) {
			driven.addValue(vehicle.distance_m());
			empty.addValue(vehicle.emptyDistance_m());
			passengerDistance.addValue(vehicle.passengerDistance_m());
			serviceDuration += vehicle.serviceDuration();
			revenueDuration += vehicle.revenueDuration();
			seatDistance += vehicle.seatDistance_m();
			departures += vehicle.departures();
		}

		// l_det = totalDistance / Σ directDistance, written as in DRT: driven / (rides * directDistance_m_mean)
		double detour = driven.getSum() / (customerStats.rides() * customerStats.directDistanceMean_m());

		return new PtVehicleStats(data.vehicles().size(), departures, serviceDuration, revenueDuration,
			driven.getSum(), empty.getSum(), empty.getSum() / driven.getSum(), passengerDistance.getSum(),
			driven.getMean(), empty.getMean(), passengerDistance.getMean(),
			passengerDistance.getSum() / driven.getSum(), detour,
			seatDistance, passengerDistance.getSum() / seatDistance,
			data.arrivalDelays().mean(), data.departureDelays().mean());
	}
}

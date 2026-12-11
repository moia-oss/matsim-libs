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
 * One row of {@code pt_vehicle_stats.csv}. Columns named as in {@code drt_vehicle_stats} mean the same.
 *
 * @param totalServiceDuration     per vehicle first driver start to last driver arrival, layovers included; summed
 * @param totalRevenueDuration     per scheduled departure driver start to driver arrival; summed
 * @param passengerDistanceFactor  d_p/d_t = totalPassengerDistanceTraveled / totalDistance
 * @param detour                   l_det = totalDistance / (rides × directDistance_m_mean), as in DRT
 * @param totalSeatDistance        Σ link length × capacity (seats + standing room)
 * @param loadFactor               totalPassengerDistanceTraveled / totalSeatDistance
 * @param arrivalDelayMean         mean delay of stop arrivals against the schedule
 * @param departureDelayMean       mean delay of stop departures against the schedule
 */
public record PtVehicleStats(int vehicles, int departures, double totalServiceDuration, double totalRevenueDuration,
							 double totalDistance, double totalEmptyDistance, double emptyRatio, double totalPassengerDistanceTraveled,
							 double averageDrivenDistance, double averageEmptyDistance, double averagePassengerDistanceTraveled,
							 double passengerDistanceFactor, double detour, double totalSeatDistance, double loadFactor,
							 double arrivalDelayMean, double departureDelayMean) {

	/** The row whose columns have the given values; the inverse of {@link Column#value}. */
	static PtVehicleStats fromColumns(ToDoubleFunction<Column> value) {
		return new PtVehicleStats((int) value.applyAsDouble(Column.VEHICLES), (int) value.applyAsDouble(Column.DEPARTURES),
			value.applyAsDouble(Column.TOTAL_SERVICE_DURATION), value.applyAsDouble(Column.TOTAL_REVENUE_DURATION),
			value.applyAsDouble(Column.TOTAL_DISTANCE), value.applyAsDouble(Column.TOTAL_EMPTY_DISTANCE),
			value.applyAsDouble(Column.EMPTY_RATIO), value.applyAsDouble(Column.TOTAL_PASSENGER_DISTANCE_TRAVELED),
			value.applyAsDouble(Column.AVERAGE_DRIVEN_DISTANCE), value.applyAsDouble(Column.AVERAGE_EMPTY_DISTANCE),
			value.applyAsDouble(Column.AVERAGE_PASSENGER_DISTANCE_TRAVELED), value.applyAsDouble(Column.D_P_D_T),
			value.applyAsDouble(Column.L_DET), value.applyAsDouble(Column.TOTAL_SEAT_DISTANCE), value.applyAsDouble(Column.LOAD_FACTOR),
			value.applyAsDouble(Column.ARRIVAL_DELAY_MEAN), value.applyAsDouble(Column.DEPARTURE_DELAY_MEAN));
	}

	enum Column implements StatsColumn<PtVehicleStats> {
		/** Transit vehicles that served at least one departure (started by a TransitDriverStartsEvent). */
		VEHICLES("vehicles", PtVehicleStats::vehicles),
		/** Scheduled departures served; turn-arounds ("Wenden") excluded. */
		DEPARTURES("departures", PtVehicleStats::departures),
		/** Σ over vehicles (last driver arrival − first driver start) [s], layovers included, as in DRT. */
		TOTAL_SERVICE_DURATION("totalServiceDuration", PtVehicleStats::totalServiceDuration),
		/** Σ over scheduled departures (driver arrival − driver start) [s]; layovers and turn-arounds excluded. */
		TOTAL_REVENUE_DURATION("totalRevenueDuration", PtVehicleStats::totalRevenueDuration),
		/** Σ length of links entered by transit vehicles [m]. */
		TOTAL_DISTANCE("totalDistance", PtVehicleStats::totalDistance),
		/** Σ length of links entered without passengers [m]. */
		TOTAL_EMPTY_DISTANCE("totalEmptyDistance", PtVehicleStats::totalEmptyDistance),
		/** totalEmptyDistance / totalDistance. */
		EMPTY_RATIO("emptyRatio", PtVehicleStats::emptyRatio),
		/** Σ over entered links of length × passengers aboard [m] (passenger-km × 1000). */
		TOTAL_PASSENGER_DISTANCE_TRAVELED("totalPassengerDistanceTraveled", PtVehicleStats::totalPassengerDistanceTraveled),
		/** totalDistance / vehicles [m]. */
		AVERAGE_DRIVEN_DISTANCE("averageDrivenDistance", PtVehicleStats::averageDrivenDistance),
		/** totalEmptyDistance / vehicles [m]. */
		AVERAGE_EMPTY_DISTANCE("averageEmptyDistance", PtVehicleStats::averageEmptyDistance),
		/** totalPassengerDistanceTraveled / vehicles [m]. */
		AVERAGE_PASSENGER_DISTANCE_TRAVELED("averagePassengerDistanceTraveled", PtVehicleStats::averagePassengerDistanceTraveled),
		/** totalPassengerDistanceTraveled / totalDistance: mean occupancy per vehicle-km. */
		D_P_D_T("d_p/d_t", PtVehicleStats::passengerDistanceFactor),
		/** totalDistance / (rides × directDistance_m_mean): vehicle-km per direct passenger-km, as in DRT. */
		L_DET("l_det", PtVehicleStats::detour),
		/** Σ over entered links of length × capacity (seats + standing room) [m]. */
		TOTAL_SEAT_DISTANCE("totalSeatDistance", PtVehicleStats::totalSeatDistance),
		/** totalPassengerDistanceTraveled / totalSeatDistance. */
		LOAD_FACTOR("loadFactor", PtVehicleStats::loadFactor),
		/** Mean delay [s] of VehicleArrivesAtFacilityEvents against the schedule; undefined delays skipped. */
		ARRIVAL_DELAY_MEAN("arrivalDelay_mean", PtVehicleStats::arrivalDelayMean),
		/** Mean delay [s] of VehicleDepartsAtFacilityEvents against the schedule; undefined delays skipped. */
		DEPARTURE_DELAY_MEAN("departureDelay_mean", PtVehicleStats::departureDelayMean);

		private final String header;
		private final ToDoubleFunction<PtVehicleStats> value;

		Column(String header, ToDoubleFunction<PtVehicleStats> value) {
			this.header = header;
			this.value = value;
		}

		@Override
		public String header() {
			return header;
		}

		@Override
		public double value(PtVehicleStats row) {
			return value.applyAsDouble(row);
		}
	}
}

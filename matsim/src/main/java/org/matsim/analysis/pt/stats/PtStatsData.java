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

import java.util.List;

/**
 * Everything {@link PtStatsCollector} gathered from the events of one iteration.
 *
 * @param fareSum         sum of the money transferred to transit, refunds included (positive for the operator)
 * @param arrivalDelays   delays of all vehicle arrivals at stops against the schedule
 * @param departureDelays delays of all vehicle departures from stops against the schedule
 */
public record PtStatsData(List<PtTripRecord> trips, List<PtVehicleRecord> vehicles, double fareSum, Delays arrivalDelays,
						  Delays departureDelays) {

	public record Delays(double sum, long count) {
		public double mean() {
			return sum / count;
		}
	}
}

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

package org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceChain;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;

import java.util.Map;
import java.util.Optional;

/** Chooses the vehicle and the position in its schedule at which a line service chain is inserted. */
public interface FlexibleTransitVehicleSelectionStrategy {
	Optional<LineServiceInsertion> selectVehicle(double now, Map<Id<DvrpVehicle>, VehicleEntry> vehicleEntries, LineServiceChain schedulableService);

	record LineServiceInsertion(
			VehicleEntry vehicleEntry,
			double cost,
			int insertionIndex) {
	}
}

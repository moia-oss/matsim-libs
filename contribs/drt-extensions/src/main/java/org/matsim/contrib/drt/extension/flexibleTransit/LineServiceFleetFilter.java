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

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.RequestFleetFilter;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;

import java.util.Collection;
import java.util.Map;
import java.util.Queue;

/**
 * Passes only vehicles with an active line service to the insertion search (others get no insertion anyway, see
 * {@link LineServiceInsertionCostCalculator}), and with {@link FlexibleTransitParams.StopFlexibility#segments} only vehicles whose
 * line serves both ends of the request. Keeps the order of the fleet.
 */
final class LineServiceFleetFilter implements RequestFleetFilter {

	private final LineServiceManager lineServiceManager;
	private final SegmentFilter segmentFilter;

	LineServiceFleetFilter(LineServiceManager lineServiceManager, SegmentFilter segmentFilter) {
		this.lineServiceManager = lineServiceManager;
		this.segmentFilter = segmentFilter;
	}

	@Override
	public Collection<VehicleEntry> filter(DrtRequest request, Map<Id<DvrpVehicle>, VehicleEntry> vehicleEntries, double now) {
		Map<Id<DvrpVehicle>, Queue<LineService>> active = lineServiceManager.getActiveLineServiceVehicles();
		return vehicleEntries.values().stream()
			.filter(entry -> {
				Queue<LineService> services = active.get(entry.vehicle.getId());
				if (services == null) {
					return false;
				}
				// any departure the vehicle runs, they may belong to different routes
				return services.isEmpty() || services.stream().anyMatch(service -> segmentFilter.serves(request, service.getSpec()));
			})
			.toList();
	}
}

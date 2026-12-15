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

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

/**
 * A line service and the services chained to it ({@code chainedDeparture} in the line schedule). A chain is dispatched to one
 * vehicle, which runs its services one after the other.
 */
public record LineServiceChain(LineService service, List<LineService> chainedServices) {

	/** The first service followed by the chained ones, in running order. */
	public List<LineService> allServices() {
		List<LineService> result = new ArrayList<>(1 + chainedServices.size());
		result.add(service);
		result.addAll(chainedServices);
		return result;
	}

	/**
	 * Whether the chain runs between the two services in departure order, the order in which a vehicle's services are queued
	 * (see {@link LineServiceManager#arrival}); {@code null} for no service before or after.
	 */
	public boolean runsBetween(@Nullable LineService before, @Nullable LineService after) {
		List<LineService> all = allServices();
		return (before == null || LineServiceChains.DEPARTURE_ORDER.compare(before, all.getFirst()) < 0)
			&& (after == null || LineServiceChains.DEPARTURE_ORDER.compare(all.getLast(), after) < 0);
	}
}

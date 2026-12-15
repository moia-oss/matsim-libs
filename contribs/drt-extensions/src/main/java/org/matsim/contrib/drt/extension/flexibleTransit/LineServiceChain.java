package org.matsim.contrib.drt.extension.flexibleTransit;

import java.util.ArrayList;
import java.util.List;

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
}

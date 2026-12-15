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
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceChain;
import org.matsim.pt.transitSchedule.api.*;

import java.util.*;

/**
 * Builds the line service chains of a flexible line schedule: each departure that no other departure chains to starts a chain,
 * followed by its chained departures (same route). Sorted by departure time, then route and departure id.
 */
final class LineServiceChains {

	static final Comparator<LineService> DEPARTURE_ORDER = Comparator
			.comparingDouble((LineService service) -> service.getDeparture().getDepartureTime())
			.thenComparing(service -> service.getRoute().getId())
			.thenComparing(service -> service.getDeparture().getId());

	private LineServiceChains() {
	}

	static List<LineServiceChain> of(TransitSchedule transitSchedule) {
		FlexSchedule flexSchedule = FlexSchedule.of(transitSchedule);
		Set<Id<Departure>> chainedDepartures = new HashSet<>();
		List<LineServiceChain> chains = new ArrayList<>();
		for (TransitLine line : transitSchedule.getTransitLines().values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				// on-demand route stops have no fixed time; only the mandatory stops become fixed stops
				FlexRouteSpec spec = flexSchedule.spec(route);
				List<Departure> departures = route.getDepartures().values().stream()
						.sorted(Comparator.comparingDouble(Departure::getDepartureTime))
						.toList();
				for (Departure departure : departures) {
					if (chainedDepartures.contains(departure.getId())) {
						continue;
					}
					List<LineService> chained = new ArrayList<>();
					addChained(line, route, spec, departure, chainedDepartures, chained);
					chains.add(new LineServiceChain(new LineService(line, route, departure, spec), chained));
				}
			}
		}
		chains.sort(Comparator.comparing(LineServiceChain::service, DEPARTURE_ORDER));
		return List.copyOf(chains);
	}

	private static void addChained(TransitLine line, TransitRoute route, FlexRouteSpec spec, Departure departure,
								   Set<Id<Departure>> chainedDepartures, List<LineService> chained) {
		for (ChainedDeparture chainedDeparture : departure.getChainedDepartures()) {
			chainedDepartures.add(chainedDeparture.getChainedDepartureId());
			Departure following = route.getDepartures().get(chainedDeparture.getChainedDepartureId());
			chained.add(new LineService(line, route, following, spec));
			addChained(line, route, spec, following, chainedDepartures, chained);
		}
	}
}

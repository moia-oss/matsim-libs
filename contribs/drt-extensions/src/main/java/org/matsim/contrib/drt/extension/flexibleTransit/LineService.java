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

import com.google.common.base.Verify;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.network.Link;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

public class LineService {

	private final TransitLine line;
	private final TransitRoute route;
	private final Departure departure;
	private final FlexRouteSpec spec;

	private final Map<Id<Link>, TransitRouteStop> routeStopsByLink = new IdMap<>(Link.class);

	private TransitRouteStop lastCheckpoint;
	private int lastCheckpointIdx = -1;

	public LineService(TransitLine line, TransitRoute route, Departure departure) {
		this(line, route, departure, FlexRouteSpec.of(route));
	}

	public LineService(TransitLine line, TransitRoute route, Departure departure, FlexRouteSpec spec) {
		this.line = line;
		this.route = route;
		this.departure = departure;
		this.spec = spec;

		for (TransitRouteStop stop : spec.mandatoryStops()) {
			routeStopsByLink.put(stop.getStopFacility().getLinkId(), stop);
		}
	}

	public Id<Link> getStartLink() {
		return route.getRoute().getStartLinkId();
	}

	public Id<Link> getEndLink() {
		return route.getRoute().getEndLinkId();
	}

	public TransitLine getLine() {
		return line;
	}

	public TransitRoute getRoute() {
		return route;
	}

	public Departure getDeparture() {
		return departure;
	}

	public FlexRouteSpec getSpec() {
		return spec;
	}

	/** The mandatory stops of the route, which this service serves as fixed stops. */
	public List<TransitRouteStop> getMandatoryStops() {
		return spec.mandatoryStops();
	}

	public Optional<TransitRouteStop> getRouteStop(Link link) {
		return Optional.ofNullable(routeStopsByLink.get(link.getId()));
	}

	/**
	 *
	 * @param stop
	 * @return true if the given stop was the last stop of the transit route
	 */
	public boolean advance(TransitRouteStop stop) {
		lastCheckpointIdx++;
		Verify.verify(getMandatoryStops().get(lastCheckpointIdx).equals(stop));
		if(getMandatoryStops().size() - 1 == lastCheckpointIdx) {
			return true;
		}
		return false;
	}

	public Optional<TransitRouteStop> getLastCheckpoint() {
		return lastCheckpointIdx < 0 ? Optional.empty() : Optional.of(getMandatoryStops().get(lastCheckpointIdx));
	}

	public OptionalInt getLastCheckpointIdx() {
		return lastCheckpointIdx < 0 ? OptionalInt.empty() : OptionalInt.of(lastCheckpointIdx);
	}
}

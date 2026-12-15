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
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;

import java.util.List;

/**
 * One departure of a flexible line: the line, its route and departure from the transit schedule, and the {@link FlexRouteSpec}
 * that says which stops of the route are mandatory. While the vehicle drives the service, it tracks the last mandatory stop
 * reached, so that stops are served in route order.
 */
public class LineService {

	private final TransitLine line;
	private final TransitRoute route;
	private final Departure departure;
	private final FlexRouteSpec spec;
	private final boolean chainedFromPrevious;

	private int lastCheckpointIdx = -1;

	public LineService(TransitLine line, TransitRoute route, Departure departure) {
		this(line, route, departure, FlexRouteSpec.of(route));
	}

	public LineService(TransitLine line, TransitRoute route, Departure departure, FlexRouteSpec spec) {
		this(line, route, departure, spec, false);
	}

	/** @param chainedFromPrevious whether the departure continues an earlier departure of its chain */
	LineService(TransitLine line, TransitRoute route, Departure departure, FlexRouteSpec spec, boolean chainedFromPrevious) {
		this.line = line;
		this.route = route;
		this.departure = departure;
		this.spec = spec;
		this.chainedFromPrevious = chainedFromPrevious;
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

	/**
	 * Whether the departure continues an earlier departure of its chain, run by the same vehicle. Only then the open segment of
	 * that earlier departure leads up to this one; before the first departure of a chain, the vehicle carries no passengers.
	 */
	public boolean isChainedFromPrevious() {
		return chainedFromPrevious;
	}

	/** The mandatory stops of the route, which this service serves as fixed stops. */
	public List<TransitRouteStop> getMandatoryStops() {
		return spec.mandatoryStops();
	}

	/**
	 * Marks the next mandatory stop as reached. The stop must be the next one in route order.
	 *
	 * @return true if the stop was the last mandatory stop of the route
	 */
	boolean advance(TransitRouteStop stop) {
		lastCheckpointIdx++;
		Verify.verify(getMandatoryStops().get(lastCheckpointIdx).equals(stop));
		return lastCheckpointIdx == getMandatoryStops().size() - 1;
	}
}

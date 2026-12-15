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
import org.matsim.api.core.v01.events.Event;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;

import java.util.Map;

/** No vehicle could be found for a line service chain: none of its departures is served. */
public class LineServiceCancelledEvent extends Event {

	public static final String EVENT_TYPE = "Flexible line service cancelled";
	public static final String ATTRIBUTE_MODE = "mode";
	public static final String ATTRIBUTE_LINE_ID = "line";
	public static final String ATTRIBUTE_ROUTE_ID = "route";
	public static final String ATTRIBUTE_DEPARTURE_TIME = "departureTime";
	public static final String ATTRIBUTE_SERVICES = "services";

	private final String mode;
	private final Id<TransitLine> transitLineId;
	private final Id<TransitRoute> transitRouteId;
	private final double departureTime;
	private final int services;

	/**
	 * @param departureTime first departure of the chain
	 * @param services      number of departures in the chain
	 */
	public LineServiceCancelledEvent(double time, String mode, Id<TransitLine> transitLineId, Id<TransitRoute> transitRouteId,
									 double departureTime, int services) {
		super(time);
		this.mode = mode;
		this.transitLineId = transitLineId;
		this.transitRouteId = transitRouteId;
		this.departureTime = departureTime;
		this.services = services;
	}

	@Override
	public String getEventType() {
		return EVENT_TYPE;
	}

	public String getMode() {
		return mode;
	}

	public Id<TransitLine> getTransitLineId() {
		return transitLineId;
	}

	public Id<TransitRoute> getTransitRouteId() {
		return transitRouteId;
	}

	public double getDepartureTime() {
		return departureTime;
	}

	public int getServices() {
		return services;
	}

	@Override
	public Map<String, String> getAttributes() {
		Map<String, String> attr = super.getAttributes();
		attr.put(ATTRIBUTE_MODE, mode);
		attr.put(ATTRIBUTE_LINE_ID, "" + transitLineId);
		attr.put(ATTRIBUTE_ROUTE_ID, "" + transitRouteId);
		attr.put(ATTRIBUTE_DEPARTURE_TIME, "" + departureTime);
		attr.put(ATTRIBUTE_SERVICES, "" + services);
		return attr;
	}
}

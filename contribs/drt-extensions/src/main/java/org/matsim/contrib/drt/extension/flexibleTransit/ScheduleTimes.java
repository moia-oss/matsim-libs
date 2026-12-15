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

import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;

/**
 * How a flexible line service reads the time fields of a mandatory route stop, as offsets from the departure of the
 * service:
 * <ul>
 * <li>latest arrival: the arrival offset; at the first mandatory stop the latest departure (no passenger of the service arrives
 * there, and the service may start until its latest departure); at the last mandatory stop the latest departure offset if set
 * (it is the latest arrival there), else the arrival offset;</li>
 * <li>earliest departure: the departure offset if the stop awaits its departure time, else none;</li>
 * <li>latest departure: the latest departure offset if set, else the departure offset.</li>
 * </ul>
 * The earliest arrival has no field: it follows from the drive from the previous stop.
 */
public final class ScheduleTimes {

	private ScheduleTimes() {
	}

	public static double latestArrivalOffset(TransitRoute route, TransitRouteStop stop) {
		if (isFirstStop(route, stop)) {
			return latestDepartureOffset(stop);
		}
		if (isLastStop(route, stop) && stop.getLatestDepartureOffset().isDefined()) {
			return stop.getLatestDepartureOffset().seconds();
		}
		return stop.getArrivalOffset().seconds();
	}

	public static OptionalTime earliestDepartureOffset(TransitRouteStop stop) {
		return stop.isAwaitDepartureTime() ? stop.getDepartureOffset() : OptionalTime.undefined();
	}

	public static double latestDepartureOffset(TransitRouteStop stop) {
		OptionalTime latest = stop.getLatestDepartureOffset();
		return latest.isDefined() ? latest.seconds() : stop.getDepartureOffset().seconds();
	}

	/** The first mandatory stop; a flexible route starts with one (checked by the line service manager). */
	private static boolean isFirstStop(TransitRoute route, TransitRouteStop stop) {
		for (TransitRouteStop routeStop : route.getStops()) {
			if (!routeStop.isOnDemand()) {
				return routeStop == stop;
			}
		}
		return false;
	}

	/** The last mandatory stop; on-demand stops after it belong to the open segment. */
	private static boolean isLastStop(TransitRoute route, TransitRouteStop stop) {
		for (TransitRouteStop routeStop : route.getStops().reversed()) {
			if (!routeStop.isOnDemand()) {
				return routeStop == stop;
			}
		}
		return false;
	}
}

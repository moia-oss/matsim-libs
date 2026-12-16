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
 * service. Each field has one role:
 * <ul>
 * <li>{@code arrivalOffset}: the latest arrival;</li>
 * <li>{@code departureOffset}: the timetable time; with {@code awaitDeparture} also the earliest departure (the vehicle does
 * not leave before it), without it the vehicle may leave earlier;</li>
 * <li>{@code latestDepartureOffset}: the latest departure; required at every mandatory stop ({@link FlexRouteSpec#of}).</li>
 * </ul>
 * Two stops differ: at the first mandatory stop no passenger of the service arrives, so its latest arrival is its latest
 * departure; at the last mandatory stop no one departs, so {@code latestDepartureOffset} is its latest arrival. The earliest
 * arrival has no field: it follows from the drive from the previous stop. A missing arrival or departure offset falls back to
 * the other one, as transit schedules usually omit the arrival at the first stop and the departure at the last.
 */
public final class ScheduleTimes {

	private ScheduleTimes() {
	}

	public static double latestArrivalOffset(TransitRoute route, TransitRouteStop stop) {
		if (isFirstStop(route, stop)) {
			return latestDepartureOffset(stop);
		}
		if (isLastStop(route, stop)) {
			return latestDepartureOffset(stop);
		}
		return arrivalOffset(stop);
	}

	public static OptionalTime earliestDepartureOffset(TransitRouteStop stop) {
		return stop.isAwaitDepartureTime() ? OptionalTime.defined(departureOffset(stop)) : OptionalTime.undefined();
	}

	/** @throws IllegalArgumentException if the stop has no latest departure offset */
	public static double latestDepartureOffset(TransitRouteStop stop) {
		OptionalTime latest = stop.getLatestDepartureOffset();
		if (latest.isUndefined()) {
			throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " has no latestDepartureOffset");
		}
		return latest.seconds();
	}

	/** The arrival offset, or the departure offset if the stop has no arrival offset. */
	public static double arrivalOffset(TransitRouteStop stop) {
		return stop.getArrivalOffset().or(stop.getDepartureOffset()).seconds();
	}

	/** The departure offset, or the arrival offset if the stop has no departure offset. */
	public static double departureOffset(TransitRouteStop stop) {
		return stop.getDepartureOffset().or(stop.getArrivalOffset()).seconds();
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

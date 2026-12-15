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

package org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.utils.objectattributes.attributable.AttributesUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One-off converter of the old flexible transit schedules: optional stops described by facility attributes
 * {@code drt:<line>:<route>:previous} and {@code ...:next} become on-demand stops ({@code onDemand=true}) in the route profile,
 * placed after the mandatory stop that opens their segment, and the attributes are removed. A stop whose next stop is the first
 * stop of the route, after the last stop, goes into the open segment at the route end.
 * <p>
 * Usage: {@code ConvertOptionalStopAttributes <input schedule> <output schedule>}
 */
public final class ConvertOptionalStopAttributes {

	private ConvertOptionalStopAttributes() {
	}

	public static void main(String[] args) {
		if (args.length != 2) {
			throw new IllegalArgumentException("Usage: ConvertOptionalStopAttributes <input schedule> <output schedule>");
		}
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new TransitScheduleReader(scenario).readFile(args[0]);
		convert(scenario.getTransitSchedule());
		new TransitScheduleWriter(scenario.getTransitSchedule()).writeFile(args[1]);
	}

	/** Converts the schedule in place. */
	public static void convert(TransitSchedule schedule) {
		for (TransitLine line : schedule.getTransitLines().values()) {
			for (TransitRoute route : List.copyOf(line.getRoutes().values())) {
				String prefix = "drt:" + line.getId() + ":" + route.getId() + ":";
				Map<Integer, List<TransitStopFacility>> onDemandAfter = new LinkedHashMap<>();
				for (TransitStopFacility facility : schedule.getFacilities().values()) {
					Object previous = facility.getAttributes().removeAttribute(prefix + "previous");
					Object next = facility.getAttributes().removeAttribute(prefix + "next");
					if (previous == null && next == null) {
						continue;
					}
					if (previous == null || next == null) {
						throw new IllegalArgumentException("Stop " + facility.getId() + " has only one of " + prefix + "previous/next");
					}
					int k = segmentStart(route, previous.toString(), next.toString(), facility);
					onDemandAfter.computeIfAbsent(k, i -> new ArrayList<>()).add(facility);
				}
				if (!onDemandAfter.isEmpty()) {
					line.removeRoute(route);
					line.addRoute(withOnDemandStops(schedule.getFactory(), route, onDemandAfter));
				}
			}
		}
	}

	/** Index of the stop that opens the segment from {@code previous} to {@code next}. */
	private static int segmentStart(TransitRoute route, String previous, String next, TransitStopFacility facility) {
		List<TransitRouteStop> stops = route.getStops();
		for (int k = 0; k < stops.size(); k++) {
			if (stops.get(k).getStopFacility().getId().toString().equals(previous)) {
				// the open segment after the last stop ends at the first stop of the chained departure
				TransitRouteStop end = k + 1 < stops.size() ? stops.get(k + 1) : stops.getFirst();
				if (!end.getStopFacility().getId().toString().equals(next)) {
					throw new IllegalArgumentException("Stop " + facility.getId() + " lies between " + previous + " and " + next
						+ ", but on route " + route.getId() + " the stop after " + previous + " is " + end.getStopFacility().getId());
				}
				return k;
			}
		}
		throw new IllegalArgumentException("Stop " + facility.getId() + ": previous stop " + previous + " is not on route " + route.getId());
	}

	private static TransitRoute withOnDemandStops(TransitScheduleFactory factory, TransitRoute route,
												  Map<Integer, List<TransitStopFacility>> onDemandAfter) {
		List<TransitRouteStop> stops = new ArrayList<>();
		for (int k = 0; k < route.getStops().size(); k++) {
			stops.add(route.getStops().get(k));
			for (TransitStopFacility facility : onDemandAfter.getOrDefault(k, List.of())) {
				stops.add(factory.createTransitRouteStopBuilder(facility).onDemand(true).build());
			}
		}
		TransitRoute converted = factory.createTransitRoute(route.getId(), route.getRoute(), stops, route.getTransportMode());
		converted.setDescription(route.getDescription());
		AttributesUtils.copyTo(route.getAttributes(), converted.getAttributes());
		for (Departure departure : route.getDepartures().values()) {
			converted.addDeparture(departure);
		}
		return converted;
	}
}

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

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Old segment attributes on stop facilities become on-demand stops in the route profile. */
class ConvertOptionalStopAttributesTest {

	private static final String PREFIX = "drt:line:r:";

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility a = facility("a"), b = facility("b"), c = facility("c");
	private final TransitStopFacility x = facility("x"), y = facility("y");

	@Test
	void optionalStopsAreInsertedAfterTheirSegmentStart_includingTheOpenSegment() {
		mark(x, "a", "b");
		mark(y, "c", "a");
		TransitSchedule schedule = schedule();
		TransitRoute before = route(schedule);

		ConvertOptionalStopAttributes.convert(schedule);

		TransitRoute after = route(schedule);
		assertThat(after.getStops()).extracting(s -> s.getStopFacility().getId().toString())
				.containsExactly("a", "x", "b", "c", "y");
		assertThat(after.getStops()).extracting(TransitRouteStop::isOnDemand).containsExactly(false, true, false, false, true);
		assertThat(after.getStops().get(2)).isSameAs(before.getStops().get(1));
		assertThat(after.getDepartures()).containsOnlyKeys(Id.create("d", Departure.class));
		assertThat(after.getDescription()).isEqualTo("desc");
		assertThat(x.getAttributes().getAttribute(PREFIX + "previous")).isNull();
		assertThat(y.getAttributes().getAttribute(PREFIX + "next")).isNull();
	}

	@Test
	void routeWithoutOptionalStopsStaysUnchanged() {
		TransitSchedule schedule = schedule();
		TransitRoute before = route(schedule);
		ConvertOptionalStopAttributes.convert(schedule);
		assertThat(route(schedule)).isSameAs(before);
	}

	@Test
	void nextMustBeTheStopAfterPrevious() {
		mark(x, "a", "c");
		assertThatThrownBy(() -> ConvertOptionalStopAttributes.convert(schedule()))
				.hasMessageContaining("the stop after a is b");
	}

	@Test
	void incompleteAttributesAreRejected() {
		x.getAttributes().putAttribute(PREFIX + "previous", "a");
		assertThatThrownBy(() -> ConvertOptionalStopAttributes.convert(schedule())).hasMessageContaining("only one of");
	}

	// ---------------------------------------------------------------------------------------------------------------

	private void mark(TransitStopFacility facility, String previous, String next) {
		facility.getAttributes().putAttribute(PREFIX + "previous", previous);
		facility.getAttributes().putAttribute(PREFIX + "next", next);
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private TransitSchedule schedule() {
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(a, b, c, x, y).forEach(schedule::addStopFacility);
		List<TransitRouteStop> stops = List.of(a, b, c).stream()
				.map(s -> f.createTransitRouteStopBuilder(s).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build()).toList();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, stops, "flex");
		route.setDescription("desc");
		route.addDeparture(f.createDeparture(Id.create("d", Departure.class), 3600));
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private static TransitRoute route(TransitSchedule schedule) {
		return schedule.getTransitLines().get(Id.create("line", TransitLine.class)).getRoutes().get(Id.create("r", TransitRoute.class));
	}
}

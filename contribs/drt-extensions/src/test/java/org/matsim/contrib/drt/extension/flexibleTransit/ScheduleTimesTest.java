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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.concurrent.ForkJoinPool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.network.NetworkUtils;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Time windows of a fixed stop after matsim-org#5331 (variant A): latest arrival = arrival offset (first stop: latest
 * departure, last stop: latest departure offset if set), earliest departure = departure offset if the stop awaits it, latest departure = latest
 * departure offset, else departure offset. On-demand stops are no fixed stops; a route must start with a mandatory stop.
 */
class ScheduleTimesTest {

	private static final double DEPARTURE = 3600;

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final Network network = createNetwork();
	private final TransitStopFacility s1 = facility("s1", "0_1");
	private final TransitStopFacility s2 = facility("s2", "1_2");
	private final ForkJoinPool pool = new ForkJoinPool(1);

	@AfterEach
	void shutdown() {
		pool.shutdown();
	}

	@Test
	void withoutNewFieldsTheOffsetsAreLatestTimes() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510).build();
		TransitRoute route = route(first(), mid, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, mid)).isEqualTo(420);
		assertThat(ScheduleTimes.earliestDepartureOffset(mid).isDefined()).isFalse();
		assertThat(ScheduleTimes.latestDepartureOffset(mid)).isEqualTo(510);
	}

	@Test
	void latestDepartureOffsetIsTheLatestDepartureAndAtTheLastStopTheLatestArrival() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.latestDepartureOffset(600).build();
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900)
				.latestDepartureOffset(1000).build();
		TransitRoute route = route(first(), mid, last);

		assertThat(ScheduleTimes.latestDepartureOffset(mid)).isEqualTo(600);
		assertThat(ScheduleTimes.latestArrivalOffset(route, mid)).isEqualTo(420); // variant A: unchanged
		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(1000);
	}

	/** Counter-check: before, the earliest departure with awaitDeparture was the arrival offset (420). */
	@Test
	void awaitDepartureHoldsTheVehicleUntilTheDepartureOffset() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.awaitDepartureTime(true).build();
		TransitRoute route = route(first(), mid, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.earliestDepartureOffset(mid).seconds()).isEqualTo(510);

		FixedStopTask task = fixedStop(route, mid, DEPARTURE + 400);
		assertThat(task.calcEarliestDepartureTime()).isEqualTo(DEPARTURE + 510);
	}

	@Test
	void fixedStopTaskUsesTheLatestDepartureOffset() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.latestDepartureOffset(600).build();
		TransitRoute route = route(first(), mid, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		FixedStopTask task = fixedStop(route, mid, DEPARTURE + 400);
		assertThat(task.calcLatestArrivalTime()).isEqualTo(DEPARTURE + 420);
		assertThat(task.calcLatestDepartureTime()).isEqualTo(DEPARTURE + 600);
		assertThat(task.calcEarliestDepartureTime()).isEqualTo(DEPARTURE + 400); // no awaitDeparture, no minimum stop
	}

	/**
	 * At the first mandatory stop the vehicle may arrive until the latest departure: no passenger of the service arrives there,
	 * and the vehicle selection and the line service manager let the service start there until its latest departure.
	 */
	@Test
	void latestArrivalAtTheFirstStopIsItsLatestDeparture() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0)
				.latestDepartureOffset(300).build();
		TransitRoute route = route(first, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, first)).isEqualTo(300);
		assertThat(fixedStop(route, first, DEPARTURE - 60).calcLatestArrivalTime()).isEqualTo(DEPARTURE + 300);
	}

	/** Without a latest departure, the first stop's latest arrival is its departure offset (not an earlier arrival offset). */
	@Test
	void latestArrivalAtTheFirstStopWithoutLatestDepartureIsItsDeparture() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(120).build();
		TransitRoute route = route(first, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, first)).isEqualTo(120);
	}

	/** Missing offsets as usual in transit schedules: the arrival falls back to the departure and vice versa. */
	@Test
	void missingArrivalOrDepartureOffsetFallsBackToTheOther() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).departureOffset(60).awaitDepartureTime(true).build();
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).build();
		TransitRoute route = route(first, last);

		assertThat(ScheduleTimes.arrivalOffset(first)).isEqualTo(60);
		assertThat(ScheduleTimes.departureOffset(last)).isEqualTo(900);
		assertThat(ScheduleTimes.earliestDepartureOffset(first).seconds()).isEqualTo(60);
		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(900);
		assertThat(ScheduleTimes.latestDepartureOffset(last)).isEqualTo(900);
	}

	/** On-demand stops after the last mandatory stop (open segment) do not change which stop is the last one. */
	@Test
	void lastMandatoryStopBeforeTheOpenSegmentIsTheLastStop() {
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900)
				.latestDepartureOffset(1000).build();
		TransitRoute route = route(f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).build(), last,
				f.createTransitRouteStopBuilder(s1).onDemand(true).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(1000);
	}

	@Test
	void routeStartingWithAnOnDemandStopIsRejected() {
		TransitRouteStop onDemand = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.onDemand(true).build();
		TransitSchedule schedule = schedule(route(onDemand,
				f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build()));
		FlexibleTransitVehicleSelectionStrategy none = (now, entries, chain) -> java.util.Optional.empty();
		Fleet fleet = com.google.common.collect.ImmutableMap::<Id<DvrpVehicle>, DvrpVehicle>of;

		assertThatThrownBy(() -> new LineServiceManager(schedule, none, network, null, null, pool, (v, now) -> null,
				fleet, mock(EventsManager.class), null, 0, "drt")).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("starts with on-demand stop").hasMessageContaining("s1");
	}

	// ---------------------------------------------------------------------------------------------------------------

	private TransitRouteStop first() {
		return f.createTransitRouteStopBuilder(s2).arrivalOffset(0).departureOffset(0).build();
	}

	private FixedStopTask fixedStop(TransitRoute route, TransitRouteStop stop, double begin) {
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		LineService service = new LineService(line, route, route.getDepartures().values().iterator().next());
		Link link = network.getLinks().get(stop.getStopFacility().getLinkId());
		return new FixedStopTask(begin, begin, link, stop, service);
	}

	private TransitRoute route(TransitRouteStop... stops) {
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(stops), "flex");
		route.addDeparture(f.createDeparture(Id.create("d", Departure.class), DEPARTURE));
		return route;
	}

	private TransitSchedule schedule(TransitRoute route) {
		TransitSchedule schedule = f.createTransitSchedule();
		schedule.addStopFacility(s1);
		schedule.addStopFacility(s2);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private TransitStopFacility facility(String id, String linkId) {
		TransitStopFacility s = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(0, 0),
				false);
		s.setLinkId(Id.createLinkId(linkId));
		return s;
	}

	private static Network createNetwork() {
		Network network = NetworkUtils.createNetwork();
		Node n0 = NetworkUtils.createAndAddNode(network, Id.createNodeId(0), new Coord(0, 0));
		Node n1 = NetworkUtils.createAndAddNode(network, Id.createNodeId(1), new Coord(1000, 0));
		Node n2 = NetworkUtils.createAndAddNode(network, Id.createNodeId(2), new Coord(2000, 0));
		NetworkUtils.createAndAddLink(network, Id.createLinkId("0_1"), n0, n1, 1000, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("1_2"), n1, n2, 1000, 10, 1000, 1);
		return network;
	}
}

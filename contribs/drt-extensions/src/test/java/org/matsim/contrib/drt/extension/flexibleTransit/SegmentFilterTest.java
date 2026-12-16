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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import com.google.common.collect.ImmutableList;

/**
 * {@link SegmentFilter} for on-demand stops: an on-demand stop may be used only between the mandatory stops that open and close
 * one of its segments, found by their position in the route. Route m0, o1, m1, m2, o2: segment 0 (m0 to m1) has o1, the open
 * segment after m2 (up to m0 of the chained departure) has o2, the other segments are empty. Stop "free" is on no route.
 */
class SegmentFilterTest {

	/** Latest departure of every planned mandatory stop; a request starting later cannot join it. */
	private static final double STOP_LATEST_DEPARTURE = 1000;

	private final IntegerLoadType loadType = new IntegerLoadType("passengers");
	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final Link depot = link("depot"), noStop = link("noStop");

	private final TransitStopFacility m0 = facility("m0"), m1 = facility("m1"), m2 = facility("m2");
	private final TransitStopFacility o1 = facility("o1"), o2 = facility("o2"), free = facility("free");
	private final TransitRouteStop m0Stop = mandatory(m0), m1Stop = mandatory(m1), m2Stop = mandatory(m2);
	private final List<FlexRouteSpec> specs = new ArrayList<>();
	private final FlexRouteSpec spec = spec(route("r", List.of(m0Stop, onDemand(o1), m1Stop, m2Stop, onDemand(o2))));

	private final Map<TransitStopFacility, Link> links = new LinkedHashMap<>();
	private double requestEarliestStart = 0;
	/** Whether the departures in the plan continue an earlier departure of their chain (see LineService). */
	private boolean chainedDepartures = false;

	@Test
	void onDemandStopBetweenItsSegmentStops_isAllowed() {
		// m0 [o1] m1 m2 → o1 boards between m0 and m1, alights at m1
		assertThat(allows(StopFlexibility.stopNetwork, o1, m1, 1, 2, m0Stop, m1Stop, m2Stop)).isTrue();
	}

	@Test
	void onDemandStopInAnotherSegment_isRefused() {
		// m0 m1 [o1] m2 → o1 between m1 and m2
		assertThat(allows(StopFlexibility.stopNetwork, o1, m2, 2, 3, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	@Test
	void mandatoryStopAlreadyServed_isNotChecked() {
		// m0 served: [o1] m1 m2
		assertThat(allows(StopFlexibility.stopNetwork, o1, m1, 0, 1, m1Stop, m2Stop)).isTrue();
	}

	@Test
	void openSegmentEndsAtTheFirstStopOfTheChainedDeparture() {
		// m2 [o2] m0 (chained departure) m1
		assertThat(allows(StopFlexibility.stopNetwork, o2, m0, 1, 2, m2Stop, m0Stop, m1Stop)).isTrue();
		// m0 m1 [o2] m2: o2 in segment 1
		assertThat(allows(StopFlexibility.stopNetwork, o2, m2, 2, 3, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	/**
	 * No passengers on the drive to the first departure of a chain: the open segment before it belongs to no departure. Here
	 * the vehicle drives from the depot to m0; o2 lies in the open segment of the route.
	 */
	@Test
	void openSegmentBeforeTheFirstDepartureOfAChain_isRefused() {
		chainedDepartures = false;
		assertThat(allows(StopFlexibility.stopNetwork, o2, m0, 0, 1, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	/** The same position before a chained departure whose previous departure is already served: the open segment of that one. */
	@Test
	void openSegmentBeforeAChainedDeparture_isAllowedAlsoIfThePreviousIsServed() {
		chainedDepartures = true;
		assertThat(allows(StopFlexibility.stopNetwork, o2, m0, 0, 1, m0Stop, m1Stop, m2Stop)).isTrue();
	}

	@Test
	void mandatoryStopOnlyIntoItsStopTask() {
		// boarding at m1 after m0 would be a detour (no merge into the m1 stop)
		assertThat(allows(StopFlexibility.stopNetwork, m1, m2, 1, 3, m0Stop, m1Stop, m2Stop)).isFalse();
		// boarding right after the m1 stop
		assertThat(allows(StopFlexibility.stopNetwork, m1, m2, 2, 3, m0Stop, m1Stop, m2Stop)).isTrue();
	}

	/**
	 * Counter-check: boarding at a mandatory stop only into its stop task. Here the m1 stop task ends before the request may
	 * start, so the scheduler would add a new stop at m1; before, this was allowed because the previous waypoint is on the link.
	 */
	@Test
	void mandatoryStop_noNewStopTask() {
		requestEarliestStart = STOP_LATEST_DEPARTURE + 1;
		double cost = cost(StopFlexibility.stopNetwork, schedule(), spec, request(link(m1), link(m2)), 2, 3,
				m0Stop, m1Stop, m2Stop);
		assertThat(cost).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
	}

	/**
	 * Counter-check: alighting into the last stop of a departure whose chained departure starts on the same link. Before, a
	 * mandatory stop next on the same link refused every insertion right before it.
	 */
	@Test
	void alightingAtTheLastStop_beforeAChainedDepartureOnTheSameLink() {
		TransitStopFacility a = facility("loopA"), b = facility("loopB");
		TransitRouteStop aFirst = mandatory(a), bStop = mandatory(b), aLast = mandatory(a);
		FlexRouteSpec loop = spec(route("loop", List.of(aFirst, bStop, aLast)));
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(a, b).forEach(schedule::addStopFacility);

		// [noStop →] b, aLast [→ a], aFirst (chained departure)
		double cost = cost(StopFlexibility.stopNetwork, schedule, loop, request(noStop, link(a)), 0, 2, bStop, aLast, aFirst);
		assertThat(cost).isEqualTo(42.);
	}

	@Test
	void stopOnNoSegment_isFreeWithStopNetwork_refusedWithSegments() {
		assertThat(allows(StopFlexibility.stopNetwork, free, m1, 1, 2, m0Stop, m1Stop, m2Stop)).isTrue();
		assertThat(allows(StopFlexibility.segments, free, m1, 1, 2, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	@Test
	void linkWithoutStop_isFreeWithStopNetwork_refusedWithSegments() {
		assertThat(allowsOnLinks(StopFlexibility.stopNetwork, noStop, link(m1), 1, 2, m0Stop, m1Stop, m2Stop)).isTrue();
		assertThat(allowsOnLinks(StopFlexibility.segments, noStop, link(m1), 1, 2, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	@Test
	void segments_allowsStopsWithinTheirSegment() {
		assertThat(allows(StopFlexibility.segments, o1, m1, 1, 2, m0Stop, m1Stop, m2Stop)).isTrue();
		assertThat(allows(StopFlexibility.segments, o1, m2, 2, 3, m0Stop, m1Stop, m2Stop)).isFalse();
	}

	@Test
	void serves_onlyRestrictsSegments() {
		SegmentFilter stopNetwork = new SegmentFilter(StopFlexibility.stopNetwork, schedule());
		SegmentFilter segments = new SegmentFilter(StopFlexibility.segments, schedule());
		assertThat(stopNetwork.serves(request(link(free), link(m1)), spec)).isTrue();
		assertThat(segments.serves(request(link(free), link(m1)), spec)).isFalse();
		assertThat(segments.serves(request(link(o1), link(m1)), spec)).isTrue();
		assertThat(segments.serves(request(link(o2), noStop), spec)).isFalse();
	}

	/**
	 * Counter-check R2: stop m1_twin shares the link of mandatory stop m1. Before, the link stood for m1_twin only (the last
	 * stop read), so boarding there was treated as a free stop and allowed with a detour. Now the link counts as mandatory stop.
	 */
	@Test
	void twoStopsOnOneLink_mandatoryStopCounts() {
		TransitStopFacility twin = f.createTransitStopFacility(Id.create("m1_twin", TransitStopFacility.class), null, false);
		twin.setLinkId(m1.getLinkId());
		links.put(twin, link(m1));
		TransitSchedule schedule = schedule();
		schedule.addStopFacility(twin);

		// m0 m1 m2, board at index 0 (before m0) on the m1 link: a detour to a mandatory stop
		double cost = cost(StopFlexibility.stopNetwork, schedule, spec, request(link(m1), link(m2)), 0, 3,
				m0Stop, m1Stop, m2Stop);
		assertThat(cost).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
	}

	/**
	 * Counter-check: a stop served twice (figure-eight a, o1, b, a, o2, c). o2 belongs to the segment opened by the second a.
	 * Before, the segment start was compared by stop id, so o2 was allowed right after the first a.
	 */
	@Test
	void stopServedTwice_segmentFoundByPosition() {
		TransitStopFacility a = facility("a"), b = facility("b"), c = facility("c");
		TransitStopFacility o1x = facility("o1x"), o2x = facility("o2x");
		TransitRouteStop aFirst = mandatory(a), bStop = mandatory(b), aSecond = mandatory(a), cStop = mandatory(c);
		FlexRouteSpec eight = spec(route("eight",
				List.of(aFirst, onDemand(o1x), bStop, aSecond, onDemand(o2x), cStop)));
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(a, b, c, o1x, o2x).forEach(schedule::addStopFacility);

		// a(first) [o2x → noStop] b
		double wrongSegment = cost(StopFlexibility.stopNetwork, schedule, eight, request(link(o2x), noStop), 1, 1,
				aFirst, bStop);
		assertThat(wrongSegment).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);

		// a(second) [o2x → noStop] c
		double rightSegment = cost(StopFlexibility.stopNetwork, schedule, eight, request(link(o2x), noStop), 1, 1,
				aSecond, cStop);
		assertThat(rightSegment).isEqualTo(42.);
	}

	/**
	 * Counter-check, departures of two routes one after the other (r, then s): r m0 m1 m2 [open segment o2], s n0 p1 n1. Before,
	 * the whole plan was judged by the route of the first departure.
	 */
	@Test
	void secondRouteInThePlan_isJudgedByItsOwnRoute() {
		TransitStopFacility n0 = facility("n0"), p1 = facility("p1"), n1 = facility("n1");
		TransitRouteStop n0Stop = mandatory(n0), n1Stop = mandatory(n1);
		spec(route("s", List.of(n0Stop, onDemand(p1), n1Stop)));
		TransitSchedule schedule = schedule();
		List.of(n0, p1, n1).forEach(schedule::addStopFacility);
		TransitRouteStop[] plan = {m0Stop, m1Stop, m2Stop, n0Stop, n1Stop};

		// on-demand stop p1 of s, between n0 and n1 (segments): was refused, r has no segment for p1
		assertThat(cost(StopFlexibility.segments, schedule, spec, request(link(p1), link(n1)), 4, 5, plan)).isEqualTo(42.);
		// open segment of r towards the departure of s: was refused, n0 is not in r
		assertThat(cost(StopFlexibility.segments, schedule, spec, request(link(o2), link(n0)), 3, 4, plan)).isEqualTo(42.);
		// mandatory stop n1 of s, boarding with a detour before n0 (stopNetwork): was allowed as a stop on no segment of r
		assertThat(cost(StopFlexibility.stopNetwork, schedule, spec, request(link(n1), noStop), 3, 3, plan))
				.isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
	}

	@Test
	void mandatoryIndexOf_comparesTheRouteStop() {
		TransitStopFacility a = facility("a2"), b = facility("b2");
		TransitRouteStop aFirst = mandatory(a), bStop = mandatory(b), aSecond = mandatory(a);
		FlexRouteSpec eight = spec(route("eight2", List.of(aFirst, bStop, aSecond)));
		assertThat(eight.mandatoryIndexOf(aFirst)).isEqualTo(0);
		assertThat(eight.mandatoryIndexOf(aSecond)).isEqualTo(2);
		assertThat(eight.mandatoryIndexOf(mandatory(a))).isEqualTo(-1);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private boolean allows(StopFlexibility flexibility, TransitStopFacility from, TransitStopFacility to, int pickupIndex,
						   int dropoffIndex, TransitRouteStop... plan) {
		return allowsOnLinks(flexibility, link(from), link(to), pickupIndex, dropoffIndex, plan);
	}

	private boolean allowsOnLinks(StopFlexibility flexibility, Link from, Link to, int pickupIndex, int dropoffIndex,
								  TransitRouteStop... plan) {
		SegmentFilter filter = new SegmentFilter(flexibility, schedule());
		DrtRequest request = request(from, to);
		LineService service = mock(LineService.class);
		when(service.getSpec()).thenReturn(spec);
		return filter.allows(request, insertion(request, pickupIndex, dropoffIndex, plan), service);
	}

	// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
	@Test
	void refusal_namesTheFailingCheck() {
		assertThat(refusal(StopFlexibility.stopNetwork, o1, m1, 1, 2, m0Stop, m1Stop, m2Stop)).isNull();
		// m0 m1 [o1] m2: no segment of o1 starts at m1
		assertThat(refusal(StopFlexibility.stopNetwork, o1, m2, 2, 3, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_PREVIOUS_FIXED);
		// m0 [o1] m2: the segment of o1 starts at m0 but ends at m1
		assertThat(refusal(StopFlexibility.stopNetwork, o1, m2, 1, 2, m0Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_NEXT_FIXED);
		// boarding at m1 after m0: a detour to a mandatory stop
		assertThat(refusal(StopFlexibility.stopNetwork, m1, m2, 1, 3, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_FIXED_PREVIOUS_LINK);
		assertThat(refusal(StopFlexibility.segments, free, m1, 1, 2, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_NOT_ON_SEGMENT);
		assertThat(refusal(StopFlexibility.none, m1, m2, 2, 1, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_NOT_BEFORE_DROPOFF);
		assertThat(refusal(StopFlexibility.none, m1, m2, 2, 2, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_NOT_BEFORE_DROPOFF);
		assertThat(refusal(StopFlexibility.none, m1, m2, 1, 3, m0Stop, m1Stop, m2Stop))
			.isEqualTo(InsertionDiagnostics.Reason.PICKUP_PREVIOUS_LINK_MISMATCH);
	}

	// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
	private InsertionDiagnostics.Reason refusal(StopFlexibility flexibility, TransitStopFacility from, TransitStopFacility to,
												int pickupIndex, int dropoffIndex, TransitRouteStop... plan) {
		SegmentFilter filter = new SegmentFilter(flexibility, schedule());
		DrtRequest request = request(link(from), link(to));
		LineService service = mock(LineService.class);
		when(service.getSpec()).thenReturn(spec);
		return filter.refusal(request, insertion(request, pickupIndex, dropoffIndex, plan), service);
	}

	private double cost(StopFlexibility flexibility, TransitSchedule schedule, FlexRouteSpec routeSpec, DrtRequest request,
						int pickupIndex, int dropoffIndex, TransitRouteStop... plan) {
		Insertion insertion = insertion(request, pickupIndex, dropoffIndex, plan);
		LineService service = mock(LineService.class);
		when(service.getSpec()).thenReturn(routeSpec);
		LineServiceManager manager = mock(LineServiceManager.class);
		Queue<LineService> services = new LinkedList<>(List.of(service));
		Id<DvrpVehicle> vehicleId = insertion.vehicleEntry.vehicle.getId();
		when(manager.getActiveLineServiceVehicles()).thenReturn(Map.of(vehicleId, services));
		InsertionCostCalculator delegate = (r, i, d) -> 42.;
		return new LineServiceInsertionCostCalculator(manager, delegate, flexibility, schedule).calculate(request, insertion,
				null);
	}

	/** The vehicle starts at the depot; the plan is its mandatory stops. Dropoff at the pickup index follows the pickup. */
	private Insertion insertion(DrtRequest request, int pickupIndex, int dropoffIndex, TransitRouteStop... plan) {
		List<StopWaypoint> stops = new ArrayList<>();
		for (TransitRouteStop stop : plan) {
			stops.add(waypoint(stop));
		}
		DvrpVehicle vehicle = mock(DvrpVehicle.class);
		when(vehicle.getId()).thenReturn(Id.create("v", DvrpVehicle.class));
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, depot), depot, 0, loadType.getEmptyLoad());
		List<Double> stays = new ArrayList<>();
		stops.forEach(s -> stays.add(0.));
		VehicleEntry entry = new VehicleEntry(vehicle, start, ImmutableList.copyOf(stops), new double[stops.size() + 2], stays, 0);

		Waypoint.Pickup pu = new Waypoint.Pickup(request);
		Waypoint.Dropoff dof = new Waypoint.Dropoff(request);
		InsertionPoint pickup = new InsertionPoint(pickupIndex, entry.getWaypoint(pickupIndex), pu,
				entry.getWaypoint(pickupIndex + 1));
		Waypoint beforeDropoff = dropoffIndex == pickupIndex ? pu : entry.getWaypoint(dropoffIndex);
		InsertionPoint dropoff = new InsertionPoint(dropoffIndex, beforeDropoff, dof, entry.getWaypoint(dropoffIndex + 1));
		return new Insertion(entry, pickup, dropoff, loadType.fromInt(1));
	}

	private FixedStopWaypoint waypoint(TransitRouteStop stop) {
		FixedStopTask task = mock(FixedStopTask.class);
		when(task.getStop()).thenReturn(stop);
		FlexRouteSpec routeSpec = specs.stream().filter(sp -> sp.mandatoryIndexOf(stop) >= 0).findFirst().orElseThrow();
		LineService service = mock(LineService.class);
		when(service.getSpec()).thenReturn(routeSpec);
		when(service.isChainedFromPrevious()).thenReturn(chainedDepartures);
		when(task.getLineService()).thenReturn(service);
		Link link = link(stop.getStopFacility()); // outside when(): creates a mock itself
		when(task.getLink()).thenReturn(link);
		when(task.calcLatestDepartureTime()).thenReturn(STOP_LATEST_DEPARTURE);
		FixedStopWaypoint waypoint = mock(FixedStopWaypoint.class);
		when(waypoint.getTask()).thenReturn(task);
		when(waypoint.getLink()).thenReturn(link);
		return waypoint;
	}

	private TransitSchedule schedule() {
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(m0, m1, m2, o1, o2, free).forEach(schedule::addStopFacility);
		return schedule;
	}

	private DrtRequest request(Link from, Link to) {
		DrtRequest request = mock(DrtRequest.class);
		when(request.getFromLink()).thenReturn(from);
		when(request.getToLink()).thenReturn(to);
		when(request.getEarliestStartTime()).thenReturn(requestEarliestStart);
		when(request.getLoad()).thenReturn(loadType.fromInt(1));
		return request;
	}

	/** Specs are registered so that each mandatory stop of a plan finds the route of its departure. */
	private FlexRouteSpec spec(TransitRoute route) {
		FlexRouteSpec routeSpec = FlexRouteSpec.of(route);
		specs.add(routeSpec);
		return routeSpec;
	}

	private TransitRoute route(String id, List<TransitRouteStop> stops) {
		return f.createTransitRoute(Id.create(id, TransitRoute.class), null, stops, "flex");
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private Link link(TransitStopFacility facility) {
		return links.computeIfAbsent(facility, x -> link(x.getLinkId().toString()));
	}

	private static Link link(String id) {
		Link link = mock(Link.class);
		when(link.getId()).thenReturn(Id.createLinkId(id));
		return link;
	}

	private TransitRouteStop mandatory(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
	}

	private TransitRouteStop onDemand(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).onDemand(true).build();
	}
}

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

import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import com.google.common.collect.ImmutableList;

/** Only vehicles on an active line service reach the insertion search; with segments only those whose line serves the request. */
class LineServiceFleetFilterTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility m0 = facility("m0"), m1 = facility("m1"), other = facility("other");
	private final FlexRouteSpec line = FlexRouteSpec.of(f.createTransitRoute(Id.create("r", TransitRoute.class), null,
			List.of(stop(m0), stop(m1)), "flex"));

	private final VehicleEntry first = entry("first"), idle = entry("idle"), last = entry("last");
	private final Map<Id<DvrpVehicle>, VehicleEntry> fleet = new LinkedHashMap<>();

	{
		fleet.put(first.vehicle.getId(), first);
		fleet.put(idle.vehicle.getId(), idle);
		fleet.put(last.vehicle.getId(), last);
	}

	@Test
	void vehiclesWithoutLineService_areDropped_orderKept() {
		LineServiceFleetFilter filter = filter(StopFlexibility.stopNetwork);
		assertThat(filter.filter(request(m0, other), fleet, 0)).containsExactly(first, last);
	}

	@Test
	void segments_dropsVehiclesWhoseLineDoesNotServeTheRequest() {
		assertThat(filter(StopFlexibility.segments).filter(request(m0, m1), fleet, 0)).containsExactly(first, last);
		assertThat(filter(StopFlexibility.segments).filter(request(m0, other), fleet, 0)).isEmpty();
	}

	/** Counter-check: a vehicle runs a departure of r, then one of a route serving "other". Before, only the first counted. */
	@Test
	void segments_keepsAVehicleWhoseLaterDepartureServesTheRequest() {
		FlexRouteSpec toOther = FlexRouteSpec.of(f.createTransitRoute(Id.create("s", TransitRoute.class), null,
				List.of(stop(m0), stop(other)), "flex"));
		LineService first = mock(LineService.class), second = mock(LineService.class);
		when(first.getSpec()).thenReturn(line);
		when(second.getSpec()).thenReturn(toOther);
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(m0, m1, other).forEach(schedule::addStopFacility);
		Map<Id<DvrpVehicle>, Queue<LineService>> active = Map.of(this.first.vehicle.getId(),
				new LinkedList<>(List.of(first, second)));
		LineServiceManager manager = mock(LineServiceManager.class);
		when(manager.getActiveLineServiceVehicles()).thenReturn(active);
		LineServiceFleetFilter filter = new LineServiceFleetFilter(manager, new SegmentFilter(StopFlexibility.segments, schedule));

		assertThat(filter.filter(request(m0, other), fleet, 0)).containsExactly(this.first);
	}

	/**
	 * A ride carried over to the next departure (Nico, 2026-12-18): the vehicle runs a departure of r (m0, m1), then one of a
	 * route s (m1, other); the passenger boards at m0 on r and alights at other on s. No single departure serves both ends, the
	 * two together do; where the stops fit in the plan is the segment filter's insertion check, not the fleet filter's.
	 */
	@Test
	void segments_keepsAVehicleWhoseDeparturesTogetherServeTheRequest() {
		FlexRouteSpec next = FlexRouteSpec.of(f.createTransitRoute(Id.create("s", TransitRoute.class), null,
				List.of(stop(m1), stop(other)), "flex"));
		LineService first = mock(LineService.class), second = mock(LineService.class);
		when(first.getSpec()).thenReturn(line);
		when(second.getSpec()).thenReturn(next);
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(m0, m1, other).forEach(schedule::addStopFacility);
		Map<Id<DvrpVehicle>, Queue<LineService>> active = Map.of(this.first.vehicle.getId(),
				new LinkedList<>(List.of(first, second)));
		LineServiceManager manager = mock(LineServiceManager.class);
		when(manager.getActiveLineServiceVehicles()).thenReturn(active);
		LineServiceFleetFilter filter = new LineServiceFleetFilter(manager, new SegmentFilter(StopFlexibility.segments, schedule));

		assertThat(filter.filter(request(m0, other), fleet, 0)).containsExactly(this.first);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private LineServiceFleetFilter filter(StopFlexibility flexibility) {
		TransitSchedule schedule = f.createTransitSchedule();
		List.of(m0, m1, other).forEach(schedule::addStopFacility);
		LineService service = mock(LineService.class);
		when(service.getSpec()).thenReturn(line);
		Map<Id<DvrpVehicle>, Queue<LineService>> active = Map.of(
				first.vehicle.getId(), new LinkedList<>(List.of(service)),
				last.vehicle.getId(), new LinkedList<>(List.of(service)));
		LineServiceManager manager = mock(LineServiceManager.class);
		when(manager.getActiveLineServiceVehicles()).thenReturn(active);
		return new LineServiceFleetFilter(manager, new SegmentFilter(flexibility, schedule));
	}

	private VehicleEntry entry(String id) {
		DvrpVehicle vehicle = mock(DvrpVehicle.class);
		when(vehicle.getId()).thenReturn(Id.create(id, DvrpVehicle.class));
		Link depot = link(other);
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, depot), depot, 0,
				new IntegerLoadType("passengers").getEmptyLoad());
		return new VehicleEntry(vehicle, start, ImmutableList.of(), new double[2], List.of(), 0);
	}

	private DrtRequest request(TransitStopFacility from, TransitStopFacility to) {
		Link fromLink = link(from), toLink = link(to);
		DrtRequest request = mock(DrtRequest.class);
		when(request.getFromLink()).thenReturn(fromLink);
		when(request.getToLink()).thenReturn(toLink);
		return request;
	}

	private static Link link(TransitStopFacility facility) {
		Link link = mock(Link.class);
		when(link.getId()).thenReturn(facility.getLinkId());
		return link;
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private org.matsim.pt.transitSchedule.api.TransitRouteStop stop(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
	}
}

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtDriveTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.core.network.NetworkUtils;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;

/**
 * At a mandatory stop a pickup may only be merged into an existing stop task. Index 0 is
 * the vehicle's current task: merging is allowed into an ongoing stop, not into a stay (e.g. at the terminus) or a
 * drive. Index {@code i >= 1} is the planned stop {@code i - 1}.
 */
class StopMergeTest {

	private static final double EARLIEST_START = 1000;

	private final IntegerLoadType loadType = new IntegerLoadType("passengers");
	private final Network network = createNetwork();
	private final Link stopLink = link("0_1");
	private final Link otherLink = link("1_2");
	private final DrtRequest request = request(stopLink, otherLink, EARLIEST_START);

	@Test
	void index0_ongoingStopOnTheOriginLink_merges() {
		assertThat(merges(entry(new DefaultDrtStopTask(900, 1100, stopLink)), 0)).isTrue();
	}

	@Test
	void index0_ongoingStayOnTheOriginLink_doesNotMerge() {
		assertThat(merges(entry(new DrtStayTask(0, 1100, stopLink)), 0)).isFalse();
	}

	@Test
	void index0_ongoingDriveFromTheOriginLink_doesNotMerge() {
		VrpPathWithTravelData path = mock(VrpPathWithTravelData.class);
		when(path.getFromLink()).thenReturn(stopLink);
		when(path.getToLink()).thenReturn(otherLink);
		when(path.getDepartureTime()).thenReturn(900.);
		when(path.getArrivalTime()).thenReturn(1000.);
		assertThat(merges(entry(new DrtDriveTask(path, DrtDriveTask.TYPE)), 0)).isFalse();
	}

	@Test
	void index1_plannedStopOnTheOriginLink_merges() {
		assertThat(merges(entry(new DrtStayTask(0, 1100, otherLink), new DefaultDrtStopTask(1200, 1260, stopLink)), 1))
				.isTrue();
	}

	@Test
	void index1_plannedStopEndingBeforeTheRequestMayStart_doesNotMerge() {
		// a stop whose latest departure (e.g. from a boarded pickup's latest start) is before the request may start
		DrtStopTask early = mock(DrtStopTask.class);
		when(early.getLink()).thenReturn(stopLink);
		when(early.calcLatestDepartureTime()).thenReturn(EARLIEST_START - 1);
		assertThat(merges(entry(new DrtStayTask(0, 600, otherLink), early), 1)).isFalse();
	}

	@Test
	void index1_plannedStopOnAnotherLink_doesNotMerge() {
		assertThat(merges(entry(new DrtStayTask(0, 1100, stopLink), new DefaultDrtStopTask(1200, 1260, otherLink)), 1))
				.isFalse();
	}

	/**
	 * Counter-check of the filter: without on-demand insertions, boarding into the ongoing stop at index 0 is feasible
	 * (before: refused by {@code pickup.index > 0}), boarding at index 0 from a stay is not.
	 */
	@Test
	void calculator_allowsIndex0OnlyIntoTheOngoingStop() {
		assertThat(cost(entry(new DefaultDrtStopTask(900, 1100, stopLink),
				new DefaultDrtStopTask(1200, 1260, otherLink)))).isEqualTo(42.);
		assertThat(cost(entry(new DrtStayTask(0, 1100, stopLink), new DefaultDrtStopTask(1200, 1260, otherLink))))
				.isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
	}

	/** A flexible transit mode serves line requests only: a vehicle without an active line service gets no insertion. */
	@Test
	void calculator_vehicleWithoutLineService_isInfeasible() {
		assertThat(cost(entry(new DefaultDrtStopTask(900, 1100, stopLink), new DefaultDrtStopTask(1200, 1260, otherLink)),
				false)).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
	}

	/**
	 * A vehicle whose chain is planned in part: a dropoff behind its last planned stop (the marker) is refused, a dropoff into
	 * the marker is not. Without pending services the same dropoff is fine. The segment filter allows all here (with
	 * {@code none} it would refuse the dropoff without a stop anyway).
	 */
	@Test
	void calculator_dropoffBehindTheMarkerOfAChainPlannedInPart_isInfeasible() {
		VehicleEntry markerElsewhere = entry(new DefaultDrtStopTask(900, 1100, stopLink),
				new DefaultDrtStopTask(1200, 1260, stopLink));
		assertThat(cost(markerElsewhere, true, true)).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
		assertThat(cost(markerElsewhere, true, false, allowAll())).isEqualTo(42.);

		VehicleEntry markerAtDestination = entry(new DefaultDrtStopTask(900, 1100, stopLink),
				new DefaultDrtStopTask(1200, 1260, otherLink));
		assertThat(cost(markerAtDestination, true, true)).isEqualTo(42.);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private boolean merges(VehicleEntry entry, int pickupIndex) {
		return StopMerge.pickupMergesIntoExistingStop(request, new InsertionPoint(pickupIndex, null, null, null), entry);
	}

	/** Pickup at index 0 (after the start), dropoff at index 1 (after the first planned stop on the destination link). */
	private double cost(VehicleEntry entry) {
		return cost(entry, true);
	}

	private double cost(VehicleEntry entry, boolean activeLineService) {
		return cost(entry, activeLineService, false, null);
	}

	private double cost(VehicleEntry entry, boolean activeLineService, boolean pendingServices) {
		return cost(entry, activeLineService, pendingServices, allowAll());
	}

	private static SegmentFilter allowAll() {
		SegmentFilter allowAll = mock(SegmentFilter.class);
		when(allowAll.allows(any(), any(), any())).thenReturn(true);
		return allowAll;
	}

	private double cost(VehicleEntry entry, boolean activeLineService, boolean pendingServices, SegmentFilter filter) {
		Waypoint.Pickup pu = new Waypoint.Pickup(request);
		Waypoint.Dropoff dof = new Waypoint.Dropoff(request);
		InsertionPoint pickup = new InsertionPoint(0, entry.start, pu, entry.getWaypoint(1));
		InsertionPoint dropoff = new InsertionPoint(1, entry.getWaypoint(1), dof, entry.getWaypoint(2));
		Insertion insertion = new Insertion(entry, pickup, dropoff, loadType.fromInt(1));

		LineServiceManager manager = mock(LineServiceManager.class);
		Queue<LineService> services = new LinkedList<>(List.of(mock(LineService.class)));
		Id<DvrpVehicle> vehicleId = entry.vehicle.getId();
		when(manager.getActiveLineServiceVehicles()).thenReturn(activeLineService ? Map.of(vehicleId, services) : Map.of());
		when(manager.hasPendingServices(vehicleId)).thenReturn(pendingServices);
		InsertionCostCalculator delegate = (r, i, d) -> 42.;

		LineServiceInsertionCostCalculator calculator = filter != null ?
				new LineServiceInsertionCostCalculator(manager, delegate, filter) :
				new LineServiceInsertionCostCalculator(manager, delegate, FlexibleTransitParams.StopFlexibility.none,
						new TransitScheduleFactoryImpl().createTransitSchedule());
		return calculator.calculate(request, insertion, null);
	}

	/** Start = the given current task; further tasks that are stops become the planned stops. */
	private VehicleEntry entry(Task current, Task... later) {
		DvrpVehicle vehicle = mock(DvrpVehicle.class);
		when(vehicle.getId()).thenReturn(Id.create("v", DvrpVehicle.class));
		Link startLink = current instanceof DrtDriveTask drive ? drive.getPath().getFromLink()
				: ((org.matsim.contrib.dvrp.schedule.StayTask) current).getLink();
		List<StopWaypoint> stops = new ArrayList<>();
		for (Task t : later) {
			if (t instanceof DrtStopTask stop) {
				stops.add(new StopWaypointImpl(stop, loadType.getEmptyLoad(), loadType, false));
			}
		}
		List<Double> stays = new ArrayList<>();
		stops.forEach(x -> stays.add(0.));
		return new VehicleEntry(vehicle, new Waypoint.Start(current, startLink, 900, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.copyOf(stops), new double[stops.size() + 2], stays, 900);
	}

	private static DrtRequest request(Link from, Link to, double earliestStart) {
		DrtRequest request = mock(DrtRequest.class);
		when(request.getFromLink()).thenReturn(from);
		when(request.getToLink()).thenReturn(to);
		when(request.getEarliestStartTime()).thenReturn(earliestStart);
		when(request.getLoad()).thenReturn(new IntegerLoadType("passengers").fromInt(1));
		return request;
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

	private Link link(String id) {
		return network.getLinks().get(Id.createLinkId(id));
	}
}

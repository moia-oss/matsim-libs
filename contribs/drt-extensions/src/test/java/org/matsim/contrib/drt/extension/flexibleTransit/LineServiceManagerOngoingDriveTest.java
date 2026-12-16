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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ForkJoinPool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.schedule.DrtDriveTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.schedule.DrtTaskFactoryImpl;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.fleet.FleetSpecificationImpl;
import org.matsim.contrib.dvrp.fleet.Fleets;
import org.matsim.contrib.dvrp.fleet.ImmutableDvrpVehicleSpecification;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.DivertedVrpPath;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.contrib.dvrp.schedule.Schedule;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.contrib.dvrp.tracker.OnlineDriveTaskTracker;
import org.matsim.contrib.dvrp.util.LinkTimePair;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Inserting a line service at index 0 while the vehicle is driving to its first stop: the ongoing drive must be
 * diverted to the start of the line service instead of appending a second drive task (#343).
 * <p>
 * Uses a real {@link Schedule} and a mocked {@link OnlineDriveTaskTracker} that applies the diversion to the drive
 * task like the real tracker does.
 */
class LineServiceManagerOngoingDriveTest {

	private static final double NOW = 50;
	private static final double LINE_DEPARTURE = NOW + 1800; // the manager schedules chains exactly 1800 s ahead
	private static final double SERVICE_END = 30 * 3600;

	private final IntegerLoadType loadType = new IntegerLoadType("passengers");
	private final TravelTime travelTime = new FreeSpeedTravelTime();
	private final Network network = createNetwork();
	private final LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
			new OnlyTimeDependentTravelDisutility(travelTime), travelTime);
	private final DrtTaskFactory taskFactory = new DrtTaskFactoryImpl();
	private final ForkJoinPool pool = new ForkJoinPool(1);

	@AfterEach
	void shutdown() {
		pool.shutdown();
	}

	/** Case A: drive -> stop. The ongoing drive is the last task left after cutting the schedule. */
	@Test
	void ongoingDriveDirectlyToFirstStop_isDiverted() {
		runAndCheck(false);
	}

	/** Case B: drive -> stay (wait for pickup) -> stop. */
	@Test
	void ongoingDriveWithWaitBeforeFirstStop_isDiverted() {
		runAndCheck(true);
	}

	private void runAndCheck(boolean waitBeforeFirstStop) {
		Link depot = link("0_1");
		DvrpVehicle vehicle = createVehicle(depot);
		Schedule schedule = vehicle.getSchedule();

		// initial stay until the drive starts at NOW
		schedule.addTask(taskFactory.createStayTask(vehicle, 0, NOW, depot));
		schedule.nextTask();

		// ongoing drive to the first (on-demand) stop on link 2_3
		Link firstStopLink = link("2_3");
		VrpPathWithTravelData originalPath = VrpPaths.calcAndCreatePath(depot, firstStopLink, NOW, router, travelTime);
		DrtDriveTask drive = taskFactory.createDriveTask(vehicle, originalPath, DrtDriveTask.TYPE);
		schedule.addTask(drive);

		double stopBegin = drive.getEndTime();
		if (waitBeforeFirstStop) {
			stopBegin = drive.getEndTime() + 200;
			schedule.addTask(taskFactory.createStayTask(vehicle, drive.getEndTime(), stopBegin, firstStopLink));
		}
		DrtStopTask firstStop = taskFactory.createStopTask(vehicle, stopBegin, stopBegin + 60, firstStopLink);
		schedule.addTask(firstStop);
		schedule.addTask(taskFactory.createStayTask(vehicle, firstStop.getEndTime(), SERVICE_END, firstStopLink));

		schedule.nextTask(); // drive starts
		assertThat(schedule.getCurrentTask()).isSameAs(drive);

		// diversion point: the vehicle is about to leave link 0_1 and can still choose its next link at node 1
		LinkTimePair diversionPoint = new LinkTimePair(link("1_2"), NOW + originalPath.getLinkTravelTime(0));
		OnlineDriveTaskTracker tracker = mockTracker(drive, originalPath, diversionPoint);
		drive.initTaskTracker(tracker);

		StopWaypoint firstStopWaypoint = new StopWaypointImpl(firstStop, loadType.getEmptyLoad(), loadType, false);
		VehicleEntry entry = new VehicleEntry(vehicle,
				new Waypoint.Start(drive, diversionPoint.link, diversionPoint.time, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(firstStopWaypoint), new double[] { 0, 0, 0 }, List.of(0.),
				NOW);

		Fleet fleet = () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
		FlexibleTransitVehicleSelectionStrategy insertAtIndexZero = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));

		LineServiceManager manager = new LineServiceManager(createTransitSchedule(), insertAtIndexZero, network,
				travelTime, router, pool, (v, now) -> v == vehicle ? entry : null, fleet, mock(EventsManager.class),
				taskFactory, FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME, "drt");

		manager.doSimStep(NOW);

		// the ongoing drive has been diverted once, from the diversion point to the line start
		verify(tracker, times(1)).divertPath(any());
		assertThat(schedule.getCurrentTask()).isSameAs(drive);
		assertThat(drive.getPath().getToLink()).isEqualTo(link("3_4"));

		List<Task> after = new ArrayList<>(schedule.getTasks().subList(drive.getTaskIdx() + 1, schedule.getTaskCount()));
		// no second drive task directly after the ongoing drive: the vehicle waits at the line start
		assertThat(after.getFirst()).isInstanceOf(DrtStayTask.class);
		assertThat(after.getFirst().getBeginTime()).isEqualTo(drive.getEndTime());

		List<FixedStopTask> lineStops = after.stream().filter(FixedStopTask.class::isInstance)
				.map(FixedStopTask.class::cast).toList();
		assertThat(lineStops).hasSize(2);
		assertThat(lineStops.getFirst().getLink()).isEqualTo(link("3_4"));
		assertThat(lineStops.getFirst().getBeginTime()).isEqualTo(LINE_DEPARTURE);
		assertThat(lineStops.getLast().getLink()).isEqualTo(link("4_5"));

		// the on-demand stop is served after the line service
		List<DrtStopTask> onDemandStops = after.stream().filter(DrtStopTask.class::isInstance)
				.map(DrtStopTask.class::cast).filter(t -> !(t instanceof FixedStopTask)).toList();
		assertThat(onDemandStops).hasSize(1);
		assertThat(onDemandStops.getFirst().getLink()).isEqualTo(firstStopLink);
		assertThat(onDemandStops.getFirst().getBeginTime()).isGreaterThan(lineStops.getLast().getEndTime());
	}

	/**
	 * Counter-check, logic review finding 2: the vehicle is on the last link of its drive, no diversion is possible
	 * ({@code getDiversionPoint() == null}). Before, the drive was diverted anyway (NullPointerException in the real tracker).
	 * Now it is driven to its end, and the drive to the line start follows.
	 */
	@Test
	void ongoingDriveOnItsLastLink_isFinished_driveToTheLineFollows() {
		Link depot = link("0_1");
		DvrpVehicle vehicle = createVehicle(depot, SERVICE_END);
		Schedule schedule = vehicle.getSchedule();
		schedule.addTask(taskFactory.createStayTask(vehicle, 0, NOW, depot));
		schedule.nextTask();
		Link firstStopLink = link("2_3");
		DrtDriveTask drive = taskFactory.createDriveTask(vehicle,
				VrpPaths.calcAndCreatePath(depot, firstStopLink, NOW, router, travelTime), DrtDriveTask.TYPE);
		schedule.addTask(drive);
		DrtStopTask firstStop = taskFactory.createStopTask(vehicle, drive.getEndTime(), drive.getEndTime() + 60, firstStopLink);
		schedule.addTask(firstStop);
		schedule.addTask(taskFactory.createStayTask(vehicle, firstStop.getEndTime(), SERVICE_END, firstStopLink));
		schedule.nextTask();

		OnlineDriveTaskTracker tracker = mock(OnlineDriveTaskTracker.class);
		when(tracker.getDiversionPoint()).thenReturn(null);
		doThrow(new NullPointerException("no diversion point")).when(tracker).divertPath(any());
		drive.initTaskTracker(tracker);
		// as VehicleDataEntryFactoryImpl without a diversion point: the vehicle starts at the end of its drive
		VehicleEntry entry = new VehicleEntry(vehicle,
				new Waypoint.Start(drive, firstStopLink, drive.getEndTime(), loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(new StopWaypointImpl(firstStop, loadType.getEmptyLoad(), loadType, false)),
				new double[] { 0, 0, 0 }, List.of(0.), NOW);

		manager(vehicle, entry).doSimStep(NOW);

		verify(tracker, never()).divertPath(any());
		assertThat(drive.getPath().getToLink()).isEqualTo(firstStopLink);
		Task next = schedule.getTasks().get(drive.getTaskIdx() + 1);
		assertThat(next).isInstanceOf(DrtDriveTask.class);
		assertThat(((DrtDriveTask) next).getPath().getFromLink()).isEqualTo(firstStopLink);
		assertThat(((DrtDriveTask) next).getPath().getToLink()).isEqualTo(link("3_4"));
		assertThat(next.getBeginTime()).isEqualTo(drive.getEndTime());
	}

	/**
	 * Counter-check, logic review finding 3: the line service ends after the service end of the vehicle (the vehicle selection
	 * refuses that, a strategy may not). Before, the final stay began after its end; now it begins and ends with the last stop.
	 */
	@Test
	void finalStay_neverEndsBeforeItBegins() {
		Link depot = link("0_1");
		DvrpVehicle vehicle = createVehicle(depot, LINE_DEPARTURE + 100); // the line runs until LINE_DEPARTURE + 300
		Schedule schedule = vehicle.getSchedule();
		schedule.addTask(taskFactory.createStayTask(vehicle, 0, LINE_DEPARTURE + 100, depot));
		schedule.nextTask();
		VehicleEntry entry = new VehicleEntry(vehicle,
				new Waypoint.Start(schedule.getCurrentTask(), depot, NOW, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(), new double[] { 0, 0 }, List.of(), NOW);

		manager(vehicle, entry).doSimStep(NOW);

		Task last = schedule.getTasks().getLast();
		assertThat(last).isInstanceOf(DrtStayTask.class);
		assertThat(last.getEndTime()).isGreaterThanOrEqualTo(last.getBeginTime());
		assertThat(last.getBeginTime()).isEqualTo(schedule.getTasks().get(last.getTaskIdx() - 1).getEndTime());
	}

	private LineServiceManager manager(DvrpVehicle vehicle, VehicleEntry entry) {
		Fleet fleet = () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
		FlexibleTransitVehicleSelectionStrategy insertAtIndexZero = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));
		return new LineServiceManager(createTransitSchedule(), insertAtIndexZero, network, travelTime, router, pool,
				(v, now) -> v == vehicle ? entry : null, fleet, mock(EventsManager.class), taskFactory,
				FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME, "drt");
	}

	private static OnlineDriveTaskTracker mockTracker(DrtDriveTask drive, VrpPathWithTravelData originalPath,
			LinkTimePair diversionPoint) {
		OnlineDriveTaskTracker tracker = mock(OnlineDriveTaskTracker.class);
		when(tracker.getDiversionPoint()).thenReturn(diversionPoint);
		doAnswer(invocation -> {
			VrpPathWithTravelData newSubPath = invocation.getArgument(0);
			assertThat(newSubPath.getFromLink()).isEqualTo(diversionPoint.link);
			assertThat(newSubPath.getDepartureTime()).isEqualTo(diversionPoint.time);
			// same behaviour as OnlineDriveTaskTrackerImpl: link index 1 is the diversion link 1_2
			drive.pathDiverted(new DivertedVrpPath(originalPath, newSubPath, 1), newSubPath.getArrivalTime());
			return null;
		}).when(tracker).divertPath(any());
		return tracker;
	}

	private DvrpVehicle createVehicle(Link depot) {
		return createVehicle(depot, SERVICE_END);
	}

	private DvrpVehicle createVehicle(Link depot, double serviceEnd) {
		FleetSpecificationImpl fleetSpecification = new FleetSpecificationImpl();
		fleetSpecification.addVehicleSpecification(ImmutableDvrpVehicleSpecification.newBuilder()
				.id(Id.create("v1", DvrpVehicle.class))
				.startLinkId(depot.getId())
				.capacity(8)
				.serviceBeginTime(0)
				.serviceEndTime(serviceEnd)
				.build());
		return Fleets.createDefaultFleet(fleetSpecification, s -> depot).getVehicles().values().iterator().next();
	}

	private TransitSchedule createTransitSchedule() {
		TransitScheduleFactory f = new TransitScheduleFactoryImpl();
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility s1 = f.createTransitStopFacility(Id.create("s1", TransitStopFacility.class),
				new Coord(3500, 0), false);
		s1.setLinkId(link("3_4").getId());
		TransitStopFacility s2 = f.createTransitStopFacility(Id.create("s2", TransitStopFacility.class),
				new Coord(4500, 0), false);
		s2.setLinkId(link("4_5").getId());
		schedule.addStopFacility(s1);
		schedule.addStopFacility(s2);

		TransitRouteStop rs1 = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRouteStop rs2 = f.createTransitRouteStopBuilder(s2).arrivalOffset(300).departureOffset(300).latestDepartureOffset(300).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(rs1, rs2), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), LINE_DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	/** Nodes 0..5 on a line, 1000 m apart, links in both directions, 10 m/s. */
	private static Network createNetwork() {
		Network network = NetworkUtils.createNetwork();
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= 5; i++) {
			nodes.add(NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 1000, 0)));
		}
		for (int i = 0; i < 5; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i + "_" + (i + 1)), nodes.get(i), nodes.get(i + 1),
					1000, 10, 1000, 1);
			NetworkUtils.createAndAddLink(network, Id.createLinkId((i + 1) + "_" + i), nodes.get(i + 1), nodes.get(i),
					1000, 10, 1000, 1);
		}
		return network;
	}

	private Link link(String id) {
		return network.getLinks().get(Id.createLinkId(id));
	}
}

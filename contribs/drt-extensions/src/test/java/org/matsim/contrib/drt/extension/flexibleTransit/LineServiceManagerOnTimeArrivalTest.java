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
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.stops.PrebookingStopTimeCalculator;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.schedule.DrtTaskFactoryImpl;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.fleet.FleetSpecificationImpl;
import org.matsim.contrib.dvrp.fleet.Fleets;
import org.matsim.contrib.dvrp.fleet.ImmutableDvrpVehicleSpecification;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.contrib.dvrp.schedule.Schedule;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Scheduling a line service whose offset to the second stop equals the drive time exactly: the vehicle arrives on
 * time, which is feasible, so the line service is scheduled.
 */
class LineServiceManagerOnTimeArrivalTest {

	private static final double LINE_DEPARTURE = 7200;
	private static final double NOW = LINE_DEPARTURE - FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME;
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

	@Test
	void arrivingExactlyAtTheDepartureOffsetIsFeasible() {
		Link firstStopLink = link("0_1");
		Link secondStopLink = link("1_2");
		double driveTime = VrpPaths.calcAndCreatePath(firstStopLink, secondStopLink, LINE_DEPARTURE, router, travelTime)
				.getTravelTime();

		DvrpVehicle vehicle = createVehicle(firstStopLink);
		Schedule schedule = vehicle.getSchedule();
		DrtStayTask stay = taskFactory.createStayTask(vehicle, 0, SERVICE_END, firstStopLink);
		schedule.addTask(stay);
		schedule.nextTask();

		VehicleEntry entry = new VehicleEntry(vehicle,
				new Waypoint.Start(stay, firstStopLink, NOW, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(), new double[] { 0, 0 }, List.of(), NOW);
		Fleet fleet = () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
		FlexibleTransitVehicleSelectionStrategy insertAtIndexZero = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));

		LineServiceManager manager = new LineServiceManager(createTransitSchedule(driveTime), insertAtIndexZero,
				network, travelTime, router, pool, (v, now) -> v == vehicle ? entry : null, fleet,
				mock(EventsManager.class), taskFactory, FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME, "drt");

		manager.doSimStep(NOW);

		List<FixedStopTask> lineStops = schedule.getTasks().stream().filter(FixedStopTask.class::isInstance)
				.map(FixedStopTask.class::cast).toList();
		assertThat(lineStops).hasSize(2);
		assertThat(lineStops.getLast().getBeginTime()).isEqualTo(LINE_DEPARTURE + driveTime);
	}

	/**
	 * An early vehicle begins the first stop the boarding time (drt stop duration) before the departure, so a passenger boards
	 * during the wait and the vehicle leaves at the departure time. The wait before stays a stay task, which the insertion counts
	 * as buffer. Before, the stop began at the departure time: boarding ended after it, after the latest departure if that is the
	 * departure time (BVG loops), and the boarding check rejected every pickup there.
	 */
	@Test
	void earlyVehicleBeginsTheFirstStopTheBoardingTimeBeforeTheDeparture() {
		double boardingTime = 60;
		Link firstStopLink = link("0_1");
		double driveTime = VrpPaths.calcAndCreatePath(firstStopLink, link("1_2"), LINE_DEPARTURE, router, travelTime)
				.getTravelTime();
		DvrpVehicle vehicle = createVehicle(firstStopLink);
		Schedule schedule = vehicle.getSchedule();
		DrtStayTask stay = taskFactory.createStayTask(vehicle, 0, SERVICE_END, firstStopLink);
		schedule.addTask(stay);
		schedule.nextTask();
		VehicleEntry entry = new VehicleEntry(vehicle,
				new Waypoint.Start(stay, firstStopLink, NOW, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(), new double[] { 0, 0 }, List.of(), NOW);
		Fleet fleet = () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
		FlexibleTransitVehicleSelectionStrategy insertAtIndexZero = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));
		new LineServiceManager(createTransitSchedule(driveTime), insertAtIndexZero, network, travelTime, router, pool,
				(v, now) -> v == vehicle ? entry : null, fleet, mock(EventsManager.class), taskFactory,
				FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME, boardingTime, "drt").doSimStep(NOW);

		int firstStopIndex = schedule.getTasks().indexOf(schedule.getTasks().stream()
				.filter(FixedStopTask.class::isInstance).findFirst().orElseThrow());
		FixedStopTask firstStop = (FixedStopTask)schedule.getTasks().get(firstStopIndex);
		assertThat(schedule.getTasks().get(firstStopIndex - 1)).isInstanceOf(DrtStayTask.class);
		assertThat(firstStop.getBeginTime()).isEqualTo(LINE_DEPARTURE - boardingTime);
		assertThat(firstStop.getEndTime()).isEqualTo(LINE_DEPARTURE);

		// a prebooked passenger at the stop 120 s before the departure, boarding takes 60 s
		DrtRequest request = mock(DrtRequest.class);
		when(request.getEarliestStartTime()).thenReturn(LINE_DEPARTURE - 120);
		StopTimeCalculator.Pickup pickup = new PrebookingStopTimeCalculator(StaticPassengerStopDurationProvider.of(boardingTime, 0))
				.updateEndTimeForPickup(vehicle, firstStop, NOW, request);
		assertThat(pickup.endTime()).isEqualTo(LINE_DEPARTURE).isLessThanOrEqualTo(firstStop.calcLatestDepartureTime());
	}

	private DvrpVehicle createVehicle(Link depot) {
		FleetSpecificationImpl fleetSpecification = new FleetSpecificationImpl();
		fleetSpecification.addVehicleSpecification(ImmutableDvrpVehicleSpecification.newBuilder()
				.id(Id.create("v1", DvrpVehicle.class))
				.startLinkId(depot.getId())
				.capacity(8)
				.serviceBeginTime(0)
				.serviceEndTime(SERVICE_END)
				.build());
		return Fleets.createDefaultFleet(fleetSpecification, s -> depot).getVehicles().values().iterator().next();
	}

	/** Two stops; the offsets of the second stop equal the drive time from the first. */
	private TransitSchedule createTransitSchedule(double driveTime) {
		TransitScheduleFactory f = new TransitScheduleFactoryImpl();
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility s1 = f.createTransitStopFacility(Id.create("s1", TransitStopFacility.class),
				new Coord(500, 0), false);
		s1.setLinkId(link("0_1").getId());
		TransitStopFacility s2 = f.createTransitStopFacility(Id.create("s2", TransitStopFacility.class),
				new Coord(1500, 0), false);
		s2.setLinkId(link("1_2").getId());
		schedule.addStopFacility(s1);
		schedule.addStopFacility(s2);

		TransitRouteStop rs1 = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRouteStop rs2 = f.createTransitRouteStopBuilder(s2).arrivalOffset(driveTime).departureOffset(driveTime).latestDepartureOffset(driveTime).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(rs1, rs2), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), LINE_DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	/** Nodes 0..2 on a line, 1000 m apart, links in both directions, 10 m/s. */
	private static Network createNetwork() {
		Network network = NetworkUtils.createNetwork();
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= 2; i++) {
			nodes.add(NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 1000, 0)));
		}
		for (int i = 0; i < 2; i++) {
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

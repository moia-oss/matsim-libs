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
import org.matsim.contrib.drt.stops.PrebookingStopTimeCalculator;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.optimizer.StopWaypointFactoryImpl;
import org.matsim.contrib.drt.optimizer.VehicleDataEntryFactoryImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.schedule.DrtTaskFactoryImpl;
import org.matsim.contrib.drt.stops.PrebookingStopTimeCalculator;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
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
 * Slack the insertion sees before a mandatory stop where the vehicle waits for the timetable ({@code awaitDeparture}). The
 * vehicle arrives there about 500 s early and leaves at the departure time, so a detour of up to that wait before the stop
 * changes no departure.
 */
class AwaitDepartureSlackTest {

	private static final double LINE_DEPARTURE = 7200;
	private static final double NOW = LINE_DEPARTURE - FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME;
	private static final double SERVICE_END = 30 * 3600;
	private static final double AWAIT_OFFSET = 600;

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
	void waitAtAnAwaitedStopIsSlackBeforeIt() {
		DvrpVehicle vehicle = scheduleLineService();
		VehicleEntry entry = new VehicleDataEntryFactoryImpl(loadType,
				new FixedStopWaypointFactory(new StopWaypointFactoryImpl(loadType, false), loadType, false),
				new FlexibleTransitStayTaskEndTimeCalculator(new PrebookingStopTimeCalculator(new StaticPassengerStopDurationProvider(60, 60))))
				.create(vehicle, NOW);

		int awaited = -1;
		for (int i = 0; i < entry.stops.size(); i++) {
			if (entry.stops.get(i).getTask() instanceof FixedStopTask fixed && fixed.getStop().isAwaitDepartureTime()) {
				awaited = i;
			}
		}
		FixedStopTask awaitedStop = (FixedStopTask)entry.stops.get(awaited).getTask();
		double wait = awaitedStop.getEndTime() - awaitedStop.getBeginTime() - awaitedStop.getStop().getMinimumStopDuration();
		assertThat(wait).isGreaterThan(400); // the vehicle waits in the stop until the timetable time

		// arriving up to the wait later leaves the departure unchanged
		assertThat(entry.getSlackTime(awaited)).isGreaterThanOrEqualTo(wait);
	}

	private DvrpVehicle scheduleLineService() {
		Link firstStopLink = link("0_1");
		FleetSpecificationImpl fleetSpecification = new FleetSpecificationImpl();
		fleetSpecification.addVehicleSpecification(ImmutableDvrpVehicleSpecification.newBuilder()
				.id(Id.create("v1", DvrpVehicle.class)).startLinkId(firstStopLink.getId()).capacity(8)
				.serviceBeginTime(0).serviceEndTime(SERVICE_END).build());
		DvrpVehicle vehicle = Fleets.createDefaultFleet(fleetSpecification, s -> firstStopLink).getVehicles().values().iterator()
				.next();
		Schedule schedule = vehicle.getSchedule();
		DrtStayTask stay = taskFactory.createStayTask(vehicle, 0, SERVICE_END, firstStopLink);
		schedule.addTask(stay);
		schedule.nextTask();
		VehicleEntry entry = new VehicleEntry(vehicle, new Waypoint.Start(stay, firstStopLink, NOW, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.of(), new double[] { 0, 0 }, List.of(), NOW);
		Fleet fleet = () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
		FlexibleTransitVehicleSelectionStrategy insertAtIndexZero = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));
		new LineServiceManager(createTransitSchedule(), insertAtIndexZero, network, travelTime, router, pool,
				(v, now) -> v == vehicle ? entry : null, fleet, mock(EventsManager.class), taskFactory,
				FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME, 0, "drt").doSimStep(NOW);
		return vehicle;
	}

	/** s1 (0_1) -> s2 (1_2, awaits its departure at 600 s, drive about 100 s) -> s3 (2_1, latest arrival 800 s). */
	private TransitSchedule createTransitSchedule() {
		TransitScheduleFactory f = new TransitScheduleFactoryImpl();
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility s1 = facility(f, schedule, "s1", "0_1");
		TransitStopFacility s2 = facility(f, schedule, "s2", "1_2");
		TransitStopFacility s3 = facility(f, schedule, "s3", "2_1");
		TransitRouteStop rs1 = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRouteStop rs2 = f.createTransitRouteStopBuilder(s2).arrivalOffset(AWAIT_OFFSET).departureOffset(AWAIT_OFFSET)
				.awaitDepartureTime(true).latestDepartureOffset(AWAIT_OFFSET).build();
		TransitRouteStop rs3 = f.createTransitRouteStopBuilder(s3).arrivalOffset(800).departureOffset(800).latestDepartureOffset(800).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(rs1, rs2, rs3), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), LINE_DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private TransitStopFacility facility(TransitScheduleFactory f, TransitSchedule schedule, String id, String link) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(0, 0), false);
		facility.setLinkId(link(link).getId());
		schedule.addStopFacility(facility);
		return facility;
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

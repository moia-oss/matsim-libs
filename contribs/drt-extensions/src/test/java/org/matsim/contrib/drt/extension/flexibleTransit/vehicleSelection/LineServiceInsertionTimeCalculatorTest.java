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

package org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.extension.flexibleTransit.LineService;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.LineServiceInsertionTimeCalculator.LineServiceInsertionTimeInfo;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A line service starts at its first mandatory stop, not before its departure time and at the latest at the latest
 * departure there; it ends after the scheduled time from the first to the last mandatory stop.
 * <p>
 * Ring route s1 (link 0_1, offset 300 s) → s2 (link 1_2, 600 s) → s3 (link 0_1, 900 s), awaitDeparture=false: the first stop
 * may be left until departure + 300 s, the round takes 600 s.
 */
class LineServiceInsertionTimeCalculatorTest {

	private final TravelTime travelTime = new FreeSpeedTravelTime();
	private final Network network = createNetwork();
	private final LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
			new OnlyTimeDependentTravelDisutility(travelTime), travelTime);
	private final LineServiceInsertionTimeCalculator calculator = new LineServiceInsertionTimeCalculator(router, travelTime, network);
	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitRoute route = route();

	@Test
	void serviceDurationIsFirstToLastMandatoryStop() {
		assertThat(LineServiceInsertionTimeCalculator.getServiceDuration(service("d", 3600))).isEqualTo(600);
	}

	/** No arrival offset at the first stop, as usual in transit schedules: its departure offset is used. */
	@Test
	void serviceDurationWithoutArrivalOffsetAtTheFirstStop() {
		TransitRoute usual = f.createTransitRoute(Id.create("u", TransitRoute.class), null,
				List.of(f.createTransitRouteStopBuilder(facility("s1", "0_1")).departureOffset(300).latestDepartureOffset(300).build(),
						f.createTransitRouteStopBuilder(facility("s2", "1_2")).arrivalOffset(900).latestDepartureOffset(900).build()), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), 3600);
		LineService service = new LineService(f.createTransitLine(Id.create("line", TransitLine.class)), usual, departure);

		assertThat(LineServiceInsertionTimeCalculator.getServiceDuration(service)).isEqualTo(600);
	}

	/** Back-to-back chain as in Kelheim: the next departure starts when the round ends; formerly infeasible. */
	@Test
	void chainWithFirstStopOffset_isFeasible() {
		LineServiceInsertionTimeInfo info = calculator.calculateChainFromStart(start("0_1", 3600), null,
				List.of(service("d1", 3600), service("d2", 4200)));

		assertThat(info.isFeasible()).isTrue();
		assertThat(info.waitTime()).isZero();
		assertThat(info.serviceDuration()).isEqualTo(1200);
	}

	@Test
	void earlyVehicleWaitsUntilTheDepartureTime() {
		LineServiceInsertionTimeInfo info = calculator.calculateChainFromStart(start("0_1", 3000), null,
				List.of(service("d1", 3600)));

		assertThat(info.isFeasible()).isTrue();
		assertThat(info.waitTime()).isEqualTo(600);
	}

	@Test
	void lateVehicle_feasibleUntilTheLatestDepartureAtTheFirstStop() {
		double access = VrpPaths.calcAndCreatePath(link("3_4"), link("0_1"), 0, router, travelTime).getTravelTime();

		LineServiceInsertionTimeInfo late = calculator.calculateChainFromStart(start("3_4", 3600 + 100 - access), null,
				List.of(service("d1", 3600)));
		assertThat(late.isFeasible()).isTrue();
		assertThat(late.waitTime()).isZero();

		LineServiceInsertionTimeInfo tooLate = calculator.calculateChainFromStart(start("3_4", 3600 + 301 - access), null,
				List.of(service("d1", 3600)));
		assertThat(tooLate.isFeasible()).isFalse();
	}

	// ---------------------------------------------------------------------------------------------------------------

	private Waypoint.Start start(String linkId, double time) {
		return new Waypoint.Start(null, link(linkId), time, new IntegerLoadType("passengers").getEmptyLoad());
	}

	private LineService service(String departureId, double time) {
		Departure departure = f.createDeparture(Id.create(departureId, Departure.class), time);
		return new LineService(f.createTransitLine(Id.create("line", TransitLine.class)), route, departure);
	}

	private TransitRoute route() {
		TransitStopFacility a = facility("s1", "0_1");
		TransitStopFacility b = facility("s2", "1_2");
		TransitStopFacility c = facility("s3", "0_1");
		return f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(f.createTransitRouteStopBuilder(a).arrivalOffset(300).departureOffset(300).latestDepartureOffset(300).build(),
				f.createTransitRouteStopBuilder(b).arrivalOffset(600).departureOffset(600).latestDepartureOffset(600).build(), f.createTransitRouteStopBuilder(c).arrivalOffset(900).departureOffset(900).latestDepartureOffset(900).build()), "flex");
	}

	private TransitStopFacility facility(String id, String linkId) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(0, 0), false);
		facility.setLinkId(Id.createLinkId(linkId));
		return facility;
	}

	private static Network createNetwork() {
		Network network = NetworkUtils.createNetwork();
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= 4; i++) {
			nodes.add(NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 1000, 0)));
		}
		for (int i = 0; i < 4; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i + "_" + (i + 1)), nodes.get(i), nodes.get(i + 1), 1000, 10, 1000, 1);
			NetworkUtils.createAndAddLink(network, Id.createLinkId((i + 1) + "_" + i), nodes.get(i + 1), nodes.get(i), 1000, 10, 1000, 1);
		}
		return network;
	}

	private Link link(String id) {
		return network.getLinks().get(Id.createLinkId(id));
	}
}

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

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.prebooking.PrebookingParams;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Stops with passengers take at least the drt stop duration, as in drt: before, with prebooking, a stop at which
 * passengers only alighted took no time on a flexible line, but the drt stop duration in drt. Mandatory stops without
 * passengers follow the schedule.
 */
class FlexibleTransitStopTimeCalculatorTest {

	private static final double STOP_DURATION = 60;
	private static final double BEGIN = 1000;

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final DvrpVehicle vehicle = mock(DvrpVehicle.class);
	private final Link link = mock(Link.class);

	@Test
	void withPrebooking_dropoffOnlyStopTakesTheStopDuration() {
		FlexibleTransitStopTimeCalculator calculator = calculator(true);

		assertThat(calculator.initEndTimeForDropoff(vehicle, BEGIN, request()).endTime()).isEqualTo(BEGIN + STOP_DURATION);
		DrtStopTask onDemandStop = new DefaultDrtStopTask(BEGIN, BEGIN + STOP_DURATION, link);
		onDemandStop.addDropoffRequest(accepted("r1"));
		assertThat(calculator.shiftEndTime(vehicle, onDemandStop, BEGIN + 100)).isEqualTo(BEGIN + 100 + STOP_DURATION);
	}

	@Test
	void withPrebooking_mandatoryStopWithAlightingPassengerTakesTheStopDuration() {
		FixedStopTask stop = fixedStop();
		stop.addDropoffRequest(accepted("r1"));

		assertThat(calculator(true).shiftEndTime(vehicle, stop, BEGIN)).isEqualTo(BEGIN + STOP_DURATION);
	}

	@Test
	void mandatoryStopWithoutPassengersTakesNoTimeOfItsOwn() {
		assertThat(calculator(true).shiftEndTime(vehicle, fixedStop(), BEGIN)).isEqualTo(BEGIN);
		assertThat(calculator(false).shiftEndTime(vehicle, fixedStop(), BEGIN)).isEqualTo(BEGIN);
	}

	@Test
	void withoutPrebooking_asInDrt() {
		FlexibleTransitStopTimeCalculator calculator = calculator(false);

		assertThat(calculator.initEndTimeForDropoff(vehicle, BEGIN, request()).endTime()).isEqualTo(BEGIN + STOP_DURATION);
		DrtStopTask onDemandStop = new DefaultDrtStopTask(BEGIN, BEGIN + STOP_DURATION, link);
		assertThat(calculator.shiftEndTime(vehicle, onDemandStop, BEGIN + 100)).isEqualTo(BEGIN + 100 + STOP_DURATION);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private static FlexibleTransitStopTimeCalculator calculator(boolean prebooking) {
		DrtConfigGroup drtCfg = new DrtConfigGroup();
		drtCfg.setStopDuration(STOP_DURATION);
		if (prebooking) {
			drtCfg.addParameterSet(new PrebookingParams());
		}
		return FlexibleTransitStopTimeCalculator.of(drtCfg, StaticPassengerStopDurationProvider.of(STOP_DURATION, 0));
	}

	private FixedStopTask fixedStop() {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), new Coord(0, 0),
				false);
		facility.setLinkId(Id.createLinkId("l"));
		TransitRouteStop stop = f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(stop), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), BEGIN);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		return new FixedStopTask(BEGIN, BEGIN, link, stop, new LineService(line, route, departure));
	}

	private static DrtRequest request() {
		return mock(DrtRequest.class);
	}

	private static AcceptedDrtRequest accepted(String id) {
		AcceptedDrtRequest accepted = mock(AcceptedDrtRequest.class);
		DrtRequest request = request();
		when(accepted.getId()).thenReturn(Id.create(id, Request.class));
		when(accepted.getRequest()).thenReturn(request);
		when(accepted.getEarliestStartTime()).thenReturn(0.0);
		return accepted;
	}
}

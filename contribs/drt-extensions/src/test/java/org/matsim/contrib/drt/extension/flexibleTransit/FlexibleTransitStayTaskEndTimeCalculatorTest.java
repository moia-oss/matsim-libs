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
import org.matsim.contrib.drt.schedule.DrtStayTaskEndTimeCalculator;
import org.matsim.contrib.drt.stops.MinimumStopDurationAdapter;
import org.matsim.contrib.drt.stops.PrebookingStopTimeCalculator;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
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
 * Logic review finding 4: the schedule timing updater computes the end of a shifted stop before it sets the new begin time.
 * A mandatory stop planned to begin at {@link #PLANNED}; the vehicle arrives {@link #EARLY} or {@link #LATE}.
 */
class FlexibleTransitStayTaskEndTimeCalculatorTest {

	private static final double DEPARTURE = 3600;
	private static final double PLANNED = DEPARTURE + 300;
	private static final double EARLY = PLANNED - 120;
	private static final double LATE = PLANNED + 120;
	private static final double DEPARTURE_OFFSET = 600; // planned departure at DEPARTURE + 600

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final DvrpVehicle vehicle = mock(DvrpVehicle.class);
	private final StopTimeCalculator stopTimes = new FlexibleTransitStopTimeCalculator(
			new MinimumStopDurationAdapter(new PrebookingStopTimeCalculator(StaticPassengerStopDurationProvider.of(60, 0)), 60));

	/** Counter-check: before, the vehicle waited at the empty stop until its planned arrival (stale begin + 0 s). */
	@Test
	void earlyAtAnEmptyStop_mayLeaveAtOnce() {
		FixedStopTask stop = stop(false);

		assertThat(new DrtStayTaskEndTimeCalculator(stopTimes).calcNewEndTime(vehicle, stop, EARLY)).isEqualTo(PLANNED);
		assertThat(new FlexibleTransitStayTaskEndTimeCalculator(stopTimes).calcNewEndTime(vehicle, stop, EARLY)).isEqualTo(EARLY);
	}

	/** Counter-check: before, a passenger ready earlier boarded only from the planned arrival on. */
	@Test
	void earlyWithABoardingPassenger_boardsFromTheNewArrival() {
		FixedStopTask stop = stop(false);
		stop.addPickupRequest(passenger(EARLY - 300));

		assertThat(new DrtStayTaskEndTimeCalculator(stopTimes).calcNewEndTime(vehicle, stop, EARLY)).isEqualTo(PLANNED + 60);
		assertThat(new FlexibleTransitStayTaskEndTimeCalculator(stopTimes).calcNewEndTime(vehicle, stop, EARLY))
				.isEqualTo(EARLY + 60);
	}

	@Test
	void late_keepsTheMinimumStopDuration() {
		FixedStopTask stop = stop(false);
		stop.addPickupRequest(passenger(0));

		assertThat(new FlexibleTransitStayTaskEndTimeCalculator(stopTimes).calcNewEndTime(vehicle, stop, LATE)).isEqualTo(LATE + 60);
	}

	@Test
	void awaitDeparture_waitsForThePlannedDepartureEitherWay() {
		FixedStopTask stop = stop(true);
		FlexibleTransitStayTaskEndTimeCalculator calculator = new FlexibleTransitStayTaskEndTimeCalculator(stopTimes);

		assertThat(calculator.calcNewEndTime(vehicle, stop, EARLY)).isEqualTo(DEPARTURE + DEPARTURE_OFFSET);
		assertThat(calculator.calcNewEndTime(vehicle, stop, DEPARTURE + DEPARTURE_OFFSET + 30))
				.isEqualTo(DEPARTURE + DEPARTURE_OFFSET + 30);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private FixedStopTask stop(boolean awaitDeparture) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), new Coord(0, 0),
				false);
		facility.setLinkId(Id.createLinkId("l"));
		TransitRouteStop stop = f.createTransitRouteStopBuilder(facility).arrivalOffset(900).departureOffset(DEPARTURE_OFFSET)
				.awaitDepartureTime(awaitDeparture).latestDepartureOffset(DEPARTURE_OFFSET).build();
		TransitStopFacility endFacility = f.createTransitStopFacility(Id.create("e", TransitStopFacility.class), new Coord(0, 0),
				false);
		endFacility.setLinkId(Id.createLinkId("e"));
		TransitRouteStop end = f.createTransitRouteStopBuilder(endFacility).arrivalOffset(1800).departureOffset(1800).latestDepartureOffset(1800).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(stop, end), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		return new FixedStopTask(PLANNED, PLANNED, mock(Link.class), stop, new LineService(line, route, departure));
	}

	private static AcceptedDrtRequest passenger(double earliestStart) {
		AcceptedDrtRequest request = mock(AcceptedDrtRequest.class);
		when(request.getId()).thenReturn(Id.create("p", Request.class));
		when(request.getEarliestStartTime()).thenReturn(earliestStart);
		when(request.getLatestStartTime()).thenReturn(Double.MAX_VALUE);
		when(request.getPickupDuration()).thenReturn(60.0);
		return request;
	}
}

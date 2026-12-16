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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ForkJoinPool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;

/**
 * The lead time is when {@link LineServiceManager#doSimStep} offers a line service to the vehicle selection: once
 * {@code departure <= now + lead}, exactly once. Default 1800 s; a departure already closer at the first step is offered at
 * that step. The selection strategy here refuses every service, which the manager reports with a
 * {@link LineServiceCancelledEvent}, so "offered" is "a cancellation event is thrown".
 */
class LineServiceLeadTimeTest {

	private static final double EARLY_DEPARTURE = 480; // 00:08, earlier than the default lead of 1800 s

	private final ForkJoinPool pool = new ForkJoinPool(1);
	private final EventsManager events = mock(EventsManager.class);

	@AfterEach
	void tearDown() {
		pool.shutdown();
	}

	private LineServiceManager manager(double departure, Double leadTimeS) {
		TransitScheduleFactory f = new TransitScheduleFactoryImpl();
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility stop = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), null, false);
		stop.setLinkId(Id.createLinkId("s"));
		schedule.addStopFacility(stop);
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null,
				List.of(f.createTransitRouteStopBuilder(stop).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build()), "flex");
		route.addDeparture(f.createDeparture(Id.create("d", Departure.class), departure));
		TransitLine line = f.createTransitLine(Id.create("l", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);

		FlexibleTransitVehicleSelectionStrategy refuseAll = (now, entries, chain) -> Optional.empty();
		Fleet fleet = com.google.common.collect.ImmutableMap::<Id<DvrpVehicle>, DvrpVehicle>of;
		return new LineServiceManager(schedule, refuseAll, null, null, null, pool, (v, now) -> null, fleet, events, null,
				leadTimeS == null ? new FlexibleTransitParams().getLineServiceLeadTime() : leadTimeS, "drt");
	}

	@Test
	void theDefaultLeadIs1800Seconds() {
		assertThat(FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME).isEqualTo(1800);
		LineServiceManager manager = manager(3600, null);

		manager.doSimStep(1799); // 1801 s ahead: not yet
		verify(events, never()).processEvent(any());
		manager.doSimStep(1800);
		verify(events, times(1)).processEvent(any(LineServiceCancelledEvent.class));
	}

	@Test
	void aDepartureBeforeTheDefaultLeadIsOfferedAtTheFirstStep_once() {
		LineServiceManager manager = manager(EARLY_DEPARTURE, null);

		for (int now = 0; now <= 600; now++) {
			manager.doSimStep(now); // now + 1800 is already past the departure at 480 s
		}
		verify(events, times(1)).processEvent(any(LineServiceCancelledEvent.class));
	}

	@Test
	void aShorterLeadOffersTheEarlyDeparture() {
		LineServiceManager manager = manager(EARLY_DEPARTURE, 480.0);

		manager.doSimStep(-1);
		verify(events, never()).processEvent(any());
		manager.doSimStep(0);
		verify(events, times(1)).processEvent(any(LineServiceCancelledEvent.class));
	}

	@Test
	void aNegativeLeadIsRejected() {
		assertThatThrownBy(() -> manager(480, -1.0)).isInstanceOf(IllegalArgumentException.class);
	}
}

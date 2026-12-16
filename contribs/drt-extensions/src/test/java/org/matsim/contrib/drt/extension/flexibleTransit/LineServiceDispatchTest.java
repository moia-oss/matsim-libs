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

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceChain;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Chains, due times and decisions of the line service dispatch, without vehicle schedules. */
class LineServiceDispatchTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();

	@Test
	void chains_startAtUnchainedDepartures_sortedByDeparture() {
		TransitSchedule schedule = schedule(dep("late", 9000, null), dep("a", 3600, "b"), dep("b", 5400, null));

		List<LineServiceChain> chains = LineServiceChains.of(schedule);

		assertThat(chains).extracting(c -> c.allServices().stream().map(s -> s.getDeparture().getId().toString()).toList())
				.containsExactly(List.of("a", "b"), List.of("late"));
		// only a departure that continues another one is chained from a previous one (open segment, see SegmentFilter)
		assertThat(chains.getFirst().allServices()).extracting(LineService::isChainedFromPrevious).containsExactly(false, true);
		assertThat(chains.getLast().service().isChainedFromPrevious()).isFalse();
	}

	/** Two departures of one route at the same time are two chains (the former sorted set kept only one). */
	@Test
	void chains_sameRouteAndTime_bothKept() {
		List<LineServiceChain> chains = LineServiceChains.of(schedule(dep("x", 3600, null), dep("y", 3600, null)));
		assertThat(chains).extracting(c -> c.service().getDeparture().getId().toString()).containsExactly("x", "y");
	}

	@Test
	void due_onceAtLeadTime_andLateChainsAtTheFirstStep() {
		List<LineServiceChain> chains = LineServiceChains.of(schedule(dep("early", 600, null), dep("d", 3600, null),
				dep("e", 3600.5, null)));
		LineServiceDispatcher dispatcher = new LineServiceDispatcher(chains, 1800, refuseAll());

		assertThat(ids(dispatcher.due(0))).containsExactly("early"); // already closer than the lead at the first step
		assertThat(dispatcher.due(1799)).isEmpty();
		assertThat(ids(dispatcher.due(1800))).containsExactly("d");
		assertThat(dispatcher.due(1800)).isEmpty(); // only once
		assertThat(ids(dispatcher.due(1801))).containsExactly("e"); // not a whole second: an exact comparison never matched
	}

	@Test
	void negativeLeadTimeIsRejected() {
		assertThatThrownBy(() -> new LineServiceDispatcher(List.of(), -1, refuseAll()))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void decide_noVehicle_isCancelled_elseAssigned() {
		LineServiceChain chain = LineServiceChains.of(schedule(dep("d", 3600, null))).getFirst();
		LineServiceInsertion insertion = new LineServiceInsertion(mock(VehicleEntry.class), 0, 0);

		assertThat(new LineServiceDispatcher(List.of(chain), 1800, refuseAll()).decide(0, Map.of(), chain))
				.isEqualTo(new LineServiceDispatcher.Cancelled(chain));
		assertThat(new LineServiceDispatcher(List.of(chain), 1800, (now, entries, c) -> Optional.of(insertion))
				.decide(0, Map.of(), chain))
				.isEqualTo(new LineServiceDispatcher.Assigned(chain, insertion));
	}

	@Test
	void cancellationCounter_countsChainsAndDeparturesOfItsMode_resetsPerIteration() {
		LineServiceCancellationCounter counter = new LineServiceCancellationCounter("drt");
		Id<TransitLine> line = Id.create("l", TransitLine.class);
		Id<TransitRoute> route = Id.create("r", TransitRoute.class);
		counter.handleEvent(new LineServiceCancelledEvent(0, "drt", line, route, 3600, 31));
		counter.handleEvent(new LineServiceCancelledEvent(0, "otherMode", line, route, 3600, 5));
		counter.handleEvent(mock(Event.class));

		assertThat(counter.chains()).isEqualTo(1);
		assertThat(counter.services()).isEqualTo(31);
		counter.notifyIterationEnds(new IterationEndsEvent(null, 0, false)); // logs, no exception
		counter.reset(1);
		assertThat(counter.chains()).isZero();
	}

	// ---------------------------------------------------------------------------------------------------------------

	private record Dep(String id, double time, String chainedTo) {
	}

	private static Dep dep(String id, double time, String chainedTo) {
		return new Dep(id, time, chainedTo);
	}

	private static FlexibleTransitVehicleSelectionStrategy refuseAll() {
		return (now, entries, chain) -> Optional.empty();
	}

	private static List<String> ids(List<LineServiceChain> chains) {
		return chains.stream().map(c -> c.service().getDeparture().getId().toString()).toList();
	}

	private TransitSchedule schedule(Dep... departures) {
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility stop = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), null, false);
		stop.setLinkId(Id.createLinkId("s"));
		schedule.addStopFacility(stop);
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null,
				List.of(f.createTransitRouteStopBuilder(stop).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build()), "flex");
		TransitLine line = f.createTransitLine(Id.create("l", TransitLine.class));
		for (Dep d : departures) {
			Departure departure = f.createDeparture(Id.create(d.id(), Departure.class), d.time());
			if (d.chainedTo() != null) {
				departure.setChainedDepartures(List.of(f.createChainedDeparture(line.getId(), route.getId(),
						Id.create(d.chainedTo(), Departure.class))));
			}
			route.addDeparture(departure);
		}
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}
}

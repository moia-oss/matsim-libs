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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.extension.flexibleTransit.LineService;
import org.matsim.contrib.drt.extension.flexibleTransit.FixedStopTask;
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceChain;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.LineServiceInsertionTimeCalculator.LineServiceInsertionTimeInfo;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import com.google.common.collect.ImmutableList;

/**
 * A line service chain is only inserted where no passenger is on board: the stops after the insertion point are served after
 * the chain, so passengers on board would ride along the whole chain. Before, only the vehicle capacity was checked.
 */
class SelectVehicleWithLeastInsertionCostsTest {

	private final IntegerLoadType loadType = new IntegerLoadType("passengers");
	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();

	/** A candidate whose vehicle is free from {@code freeS}, adding {@code driveS} seconds of driving; its index names it. */
	private static SelectVehicleWithLeastInsertionCosts.Candidate candidate(int name, double freeS, double driveS) {
		return new SelectVehicleWithLeastInsertionCosts.Candidate(new LineServiceInsertion(null, driveS, name), freeS);
	}

	@Test
	void theVehicleFreeEarliestWinsEvenIfItDrivesFurther() {
		var idleFarAway = candidate(1, 0, 900);
		var busyNearby = candidate(2, 1500, 0);

		assertThat(SelectVehicleWithLeastInsertionCosts.best(List.of(busyNearby, idleFarAway)))
				.hasValueSatisfying(insertion -> assertThat(insertion.insertionIndex()).isEqualTo(1));
	}

	@Test
	void amongVehiclesFreeAtTheSameTimeTheShorterDriveWins() {
		var far = candidate(1, 100, 300);
		var near = candidate(2, 100, 60);

		assertThat(SelectVehicleWithLeastInsertionCosts.best(List.of(far, near)))
				.hasValueSatisfying(insertion -> assertThat(insertion.insertionIndex()).isEqualTo(2));
	}

	@Test
	void noCandidateNoInsertion() {
		assertThat(SelectVehicleWithLeastInsertionCosts.best(List.of())).isEmpty();
	}

	@Test
	void notInsertedWhilePassengersAreOnBoard() {
		StopWaypoint pickup = stop(1); // a passenger boards here and is on board until the next stop
		StopWaypoint dropoff = stop(0);
		VehicleEntry entry = entry(pickup, dropoff);

		LineServiceInsertionTimeCalculator times = mock(LineServiceInsertionTimeCalculator.class);
		LineServiceInsertionTimeInfo cheap = new LineServiceInsertionTimeInfo(0, 0, 0, 0, 0);
		LineServiceInsertionTimeInfo expensive = new LineServiceInsertionTimeInfo(100, 0, 0, 0, 0);
		when(times.calculateChainFromStart(any(), any(), any())).thenReturn(expensive);
		when(times.calculateChainAfterStop(eq(pickup), any(), any())).thenReturn(cheap); // between pickup and dropoff
		when(times.calculateChainAfterStop(eq(dropoff), any(), any())).thenReturn(expensive);

		Optional<LineServiceInsertion> selected = new SelectVehicleWithLeastInsertionCosts(times, null, loadType.fromInt(1))
				.selectVehicle(0, Map.of(entry.vehicle.getId(), entry), chain());

		assertThat(selected).isPresent();
		assertThat(selected.get().insertionIndex()).isIn(0, 2);
	}

	@Test
	void emptyAfter() {
		VehicleEntry entry = entry(stop(1), stop(0));

		assertThat(SelectVehicleWithLeastInsertionCosts.emptyAfter(entry, 0)).isTrue();
		assertThat(SelectVehicleWithLeastInsertionCosts.emptyAfter(entry, 1)).isFalse();
		assertThat(SelectVehicleWithLeastInsertionCosts.emptyAfter(entry, 2)).isTrue();
	}

	/**
	 * Counter-check, logic review finding 1: a departure at 7200 with stops a, b is planned. A chain inserted between a and b
	 * would interleave the lines and end before the departure it interrupts (the manager's queue check fails).
	 */
	@Test
	void chainOnlyBetweenDepartures_inDepartureOrder() {
		LineService planned = service("planned", 7200, "a", "b");
		VehicleEntry entry = entry(fixedStop(planned, 0), fixedStop(planned, 1));
		LineServiceChain earlier = new LineServiceChain(service("earlier", 3600, "x"), List.of());
		LineServiceChain later = new LineServiceChain(service("later", 9000, "x"), List.of());

		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 1, later)).isFalse(); // inside
		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 1, earlier)).isFalse();
		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 0, earlier)).isTrue();
		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 0, later)).isFalse(); // order
		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 2, later)).isTrue();
		assertThat(SelectVehicleWithLeastInsertionCosts.atDepartureBoundary(entry, 2, earlier)).isFalse(); // order
	}

	@Test
	void cheapestInsertionInsideADepartureIsNotSelected() {
		LineService planned = service("planned", 7200, "a", "b");
		StopWaypoint a = fixedStop(planned, 0), b = fixedStop(planned, 1);
		VehicleEntry entry = entry(a, b);

		LineServiceInsertionTimeCalculator times = mock(LineServiceInsertionTimeCalculator.class);
		when(times.calculateChainFromStart(any(), any(), any())).thenReturn(new LineServiceInsertionTimeInfo(100, 0, 0, 0, 0));
		when(times.calculateChainAfterStop(eq(a), any(), any())).thenReturn(new LineServiceInsertionTimeInfo(0, 0, 0, 0, 0));
		when(times.calculateChainAfterStop(eq(b), any(), any())).thenReturn(new LineServiceInsertionTimeInfo(50, 0, 0, 0, 0));

		Optional<LineServiceInsertion> selected = new SelectVehicleWithLeastInsertionCosts(times, null, loadType.fromInt(1))
				.selectVehicle(0, Map.of(entry.vehicle.getId(), entry),
						new LineServiceChain(service("later", 9000, "x"), List.of()));

		assertThat(selected).isPresent();
		assertThat(selected.get().insertionIndex()).isEqualTo(2);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private StopWaypoint stop(int outgoingOccupancy) {
		StopWaypoint stop = mock(StopWaypoint.class);
		when(stop.getOutgoingOccupancy()).thenReturn(loadType.fromInt(outgoingOccupancy));
		when(stop.getChangedCapacity()).thenReturn(Optional.empty());
		return stop;
	}

	private VehicleEntry entry(StopWaypoint... stops) {
		DvrpVehicle vehicle = mock(DvrpVehicle.class);
		when(vehicle.getId()).thenReturn(Id.create("v", DvrpVehicle.class));
		when(vehicle.getServiceBeginTime()).thenReturn(0.0);
		when(vehicle.getServiceEndTime()).thenReturn(100_000.0);
		when(vehicle.getCapacity()).thenReturn(loadType.fromInt(8));
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 100_000, null), null, 0, loadType.getEmptyLoad());
		double[] slack = new double[stops.length + 2];
		Arrays.fill(slack, Double.POSITIVE_INFINITY);
		return new VehicleEntry(vehicle, start, ImmutableList.copyOf(stops), slack, List.of(), 0);
	}

	private LineService service(String id, double departureTime, String... stopIds) {
		List<TransitRouteStop> stops = new java.util.ArrayList<>();
		for (String stopId : stopIds) {
			TransitStopFacility facility = f.createTransitStopFacility(Id.create(id + stopId, TransitStopFacility.class), null,
					false);
			facility.setLinkId(Id.createLinkId(id + stopId));
			stops.add(f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build());
		}
		TransitRoute route = f.createTransitRoute(Id.create(id, TransitRoute.class), null, stops, "flex");
		Departure departure = f.createDeparture(Id.create(id, Departure.class), departureTime);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create(id, TransitLine.class));
		line.addRoute(route);
		return new LineService(line, route, departure);
	}

	private StopWaypoint fixedStop(LineService service, int stopIndex) {
		FixedStopTask task = mock(FixedStopTask.class);
		when(task.getStop()).thenReturn(service.getMandatoryStops().get(stopIndex));
		when(task.getLineService()).thenReturn(service);
		StopWaypoint stop = stop(0);
		when(stop.getTask()).thenReturn(task);
		return stop;
	}

	private LineServiceChain chain() {
		TransitStopFacility stop = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), null, false);
		stop.setLinkId(Id.createLinkId("s"));
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null,
				List.of(f.createTransitRouteStopBuilder(stop).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build()), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), 3600);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("l", TransitLine.class));
		line.addRoute(route);
		return new LineServiceChain(new LineService(line, route, departure), List.of());
	}
}

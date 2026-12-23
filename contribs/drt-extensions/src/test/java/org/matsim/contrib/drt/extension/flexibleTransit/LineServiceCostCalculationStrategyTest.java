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
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.optimizer.insertion.RequestVariant;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.optimizer.Request;

import com.google.common.collect.ImmutableList;

/**
 * {@link LineServiceCostCalculationStrategy}: the new request counts with its door-to-door time (from its departure at the door,
 * the same for all its stop variants); the passengers planned behind the insertion count by their added delay, less the stays before.
 */
class LineServiceCostCalculationStrategyTest {

	private static final Link link = mock(Link.class);
	/** The passenger leaves the door at 1000 s. */
	private static final double DOOR = 1000;

	/**
	 * Counter-check: two stop variants of one request served at the same vehicle times (pickup 1500 s, dropoff 1800 s). Each
	 * variant's earliest start is the door departure plus its walk, so counting from it made the farther stop 600 s cheaper
	 * (twice the extra walk of 300 s), and walks did not count at all. From the door, the access walk lies within the wait, and
	 * the egress walk is added to the arrival: the farther stop costs its extra egress walk more (200 s).
	 */
	@Test
	void aFartherStopIsNotCheaperAndItsWalksCount() {
		DetourTimeInfo sameVehicleTimes = new DetourTimeInfo(new PickupDetourInfo(1500, 1500, 0),
				new DropoffDetourInfo(1800, 1800, 0));

		double near = cost(variant(60, 60), sameVehicleTimes);
		double far = cost(variant(360, 260), sameVehicleTimes);

		assertThat(near).isEqualTo(1800 + 60 - DOOR);
		assertThat(far).isEqualTo(1800 + 260 - DOOR);
		assertThat(far - near).isEqualTo(200);
	}

	/**
	 * Counter-check: two insertions bring the passenger to the same arrival (1800 s), one picks up at 1200 s, the other at
	 * 1500 s (shorter ride). Before, the wait counted a second time next to the arrival, so the later pickup cost 300 s more
	 * and pulled the vehicle towards early pickups. The new request now counts with its door-to-door time only.
	 */
	@Test
	void theWaitOfTheNewRequestCountsOnlyOnceInItsDoorToDoorTime() {
		DetourTimeInfo early = new DetourTimeInfo(new PickupDetourInfo(1200, 1200, 0), new DropoffDetourInfo(1800, 1800, 0));
		DetourTimeInfo late = new DetourTimeInfo(new PickupDetourInfo(1500, 1500, 0), new DropoffDetourInfo(1800, 1800, 0));

		assertThat(cost(variant(60, 0), late)).isEqualTo(cost(variant(60, 0), early));
		assertThat(cost(variant(60, 0), late)).isEqualTo(1800 - DOOR);
	}

	/**
	 * With passenger time weight 0 only the vehicle's added time counts, as in drt's default insertion cost; weight 2 counts
	 * the new request's door-to-door time and the delays of the others twice.
	 */
	@Test
	void thePassengerTimesCountWithTheirWeight() {
		DetourTimeInfo detour = detour(40, 20);
		RequestVariant variant = variant(0, 0);

		assertThat(cost(variant, detour, 1, 0)).isEqualTo(60); // vehicle time loss only
		assertThat(cost(variant, detour, 1, 2)).isEqualTo(2 * (1800 - DOOR) + 60);
		assertThat(cost(variant, detour, 1, 1)).isEqualTo(cost(variant, detour, 1)); // the four-argument constructor keeps weight 1
	}

	/** Without stop candidates (no walks), the cost is the same as before: from the request's earliest start. */
	@Test
	void withoutWalksTheCostCountsFromTheEarliestStart() {
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(1500, 1500, 0), new DropoffDetourInfo(1800, 1800, 0));

		assertThat(cost(variant(0, 0), detour)).isEqualTo(1800 - DOOR);
	}

	/**
	 * Counter-check: a passenger on board alights at the next stop. Inserting pickup and dropoff before it (pickup loss 100 s,
	 * dropoff loss 50 s) makes them arrive 150 s later. Before, only waiting pickups counted, so this delay was free.
	 */
	@Test
	void theLaterArrivalOfAPassengerOnBoardCounts() {
		DetourTimeInfo detour = detour(100, 50);
		double without = cost(List.of(stop(2000, false, false)), List.of(0.0), 0, 0, detour);
		double with = cost(List.of(stop(2000, false, true)), List.of(0.0), 0, 0, detour);

		assertThat(with - without).isEqualTo(150);
	}

	/** A stay of 120 s before that stop absorbs part of the delay: the passenger arrives 30 s later. */
	@Test
	void aStayBeforeTheStopAbsorbsTheDelay() {
		DetourTimeInfo detour = detour(100, 50);
		double without = cost(List.of(stop(2000, false, false)), List.of(120.0), 0, 0, detour);
		double with = cost(List.of(stop(2000, false, true)), List.of(120.0), 0, 0, detour);

		assertThat(with - without).isEqualTo(30);
	}

	/**
	 * Counter-check: a waiting pickup behind a stay. Before, it counted the full time loss (100 s), as if the stay did not
	 * absorb any of it; now 100 - 70 = 30 s.
	 */
	@Test
	void aWaitingPickupBehindAStayCountsOnlyTheRemainingDelay() {
		DetourTimeInfo detour = detour(100, 0);
		double without = cost(List.of(stop(2000, false, false)), List.of(70.0), 0, 0, detour);
		double with = cost(List.of(stop(2000, true, false)), List.of(70.0), 0, 0, detour);

		assertThat(with - without).isEqualTo(30);
	}

	/**
	 * The stay before the first stop absorbs the whole pickup loss, but the dropoff of the new request is inserted after it:
	 * its detour (50 s) still delays the passenger alighting at the second stop.
	 */
	@Test
	void aDropoffDetourAfterAnAbsorbedPickupLossStillCounts() {
		DetourTimeInfo detour = detour(100, 50);
		double without = cost(List.of(stop(2000, false, false), stop(2500, false, false)), List.of(100.0, 0.0), 0, 1, detour);
		double with = cost(List.of(stop(2000, false, false), stop(2500, false, true)), List.of(100.0, 0.0), 0, 1, detour);

		assertThat(with - without).isEqualTo(50);
	}

	/**
	 * Stop 0 waits 60 s (e.g. for its timetable departure) and is compressible by that: a 90 s later arrival there leaves only
	 * 30 s of delay for the passenger alighting at stop 1. Before, the whole 90 s counted.
	 */
	@Test
	void aWaitingStopAbsorbsTheDelayForThePassengersBehindIt() {
		DetourTimeInfo detour = detour(90, 0);
		double without = cost(List.of(stop(2000, false, false), stop(2500, false, false)), List.of(0.0, 0.0), List.of(60.0, 0.0), 0, 0, detour);
		double with = cost(List.of(stop(2000, false, false), stop(2500, false, true)), List.of(0.0, 0.0), List.of(60.0, 0.0), 0, 0, detour);

		assertThat(with - without).isEqualTo(30);
	}

	/** The compression of a stop shortens its wait, not its arrival: a passenger alighting there arrives the full 90 s later. */
	@Test
	void aWaitingStopDoesNotAbsorbTheDelayOfItsOwnArrival() {
		DetourTimeInfo detour = detour(90, 0);
		double without = cost(List.of(stop(2000, false, false)), List.of(0.0), List.of(60.0), 0, 0, detour);
		double with = cost(List.of(stop(2000, false, true)), List.of(0.0), List.of(60.0), 0, 0, detour);

		assertThat(with - without).isEqualTo(90);
	}

	/** The vehicle's added time counts with its weight: weight 3 adds twice the time loss more than the default weight 1. */
	@Test
	void theVehicleTimeLossCountsWithItsWeight() {
		DetourTimeInfo detour = detour(40, 20);
		RequestVariant variant = variant(0, 0);
		double byDefault = cost(variant, detour, 1);
		assertThat(cost(variant, detour, 3) - byDefault).isEqualTo(2 * 60);
		assertThat(cost(variant, detour, 0) - byDefault).isEqualTo(-60);
		assertThat(cost(variant, detour)).isEqualTo(byDefault); // the three-argument constructor keeps weight 1
	}

	private static DetourTimeInfo detour(double pickupTimeLoss, double dropoffTimeLoss) {
		return new DetourTimeInfo(new PickupDetourInfo(1500, 1500, pickupTimeLoss),
				new DropoffDetourInfo(1800, 1800, dropoffTimeLoss));
	}

	/**
	 * A planned stop arriving at {@code arrival}, optionally with a pickup waiting since its arrival plus the stop duration (on
	 * time) and a passenger alighting.
	 */
	private static StopWaypoint stop(double arrival, boolean withPickup, boolean withDropoff) {
		DefaultDrtStopTask task = new DefaultDrtStopTask(arrival, arrival + 60, link);
		if (withPickup) {
			task.addPickupRequest(accepted("waiting", arrival + 60));
		}
		if (withDropoff) {
			task.addDropoffRequest(accepted("onBoard", 0));
		}
		StopWaypoint stop = mock(StopWaypoint.class);
		when(stop.getTask()).thenReturn(task);
		when(stop.getArrivalTime()).thenReturn(arrival);
		when(stop.getLink()).thenReturn(link);
		return stop;
	}

	private static AcceptedDrtRequest accepted(String id, double earliestStart) {
		AcceptedDrtRequest accepted = mock(AcceptedDrtRequest.class);
		when(accepted.getId()).thenReturn(Id.create(id, Request.class));
		when(accepted.getEarliestStartTime()).thenReturn(earliestStart);
		return accepted;
	}

	private static double cost(List<StopWaypoint> stops, List<Double> stays, int pickupIdx, int dropoffIdx, DetourTimeInfo detour) {
		return cost(stops, stays, null, pickupIdx, dropoffIdx, detour);
	}

	/** @param compressible per stop, by how much it can end earlier relative to its begin; null: no stop is compressible */
	private static double cost(List<StopWaypoint> stops, List<Double> stays, List<Double> compressible, int pickupIdx,
			int dropoffIdx, DetourTimeInfo detour) {
		RequestVariant variant = variant(0, 0);
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.copyOf(stops),
				new double[stops.size() + 1], stays, compressible, 0);
		Waypoint before = pickupIdx == 0 ? start : stops.get(pickupIdx - 1);
		InsertionPoint pickup = new InsertionPoint(pickupIdx, before, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(dropoffIdx, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		Insertion insertion = new Insertion(variant, entry, pickup, dropoff, null);
		return new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), false, false)
				.calcCost(variant.request(), insertion, detour);
	}

	/** The variant of a request that leaves the door at {@link #DOOR}: its earliest start is the door plus the access walk. */
	private static RequestVariant variant(double accessWalk, double egressWalk) {
		DrtRequest request = mock(DrtRequest.class);
		when(request.getEarliestStartTime()).thenReturn(DOOR + accessWalk);
		when(request.getLatestStartTime()).thenReturn(Double.MAX_VALUE);
		when(request.getLatestArrivalTime()).thenReturn(Double.MAX_VALUE);
		when(request.getConstraints()).thenReturn(new DrtRouteConstraints(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
				Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0, true));
		return new RequestVariant(request, accessWalk, egressWalk, 0);
	}

	private static double cost(RequestVariant variant, DetourTimeInfo detour) {
		return cost(variant, detour, null);
	}

	private static double cost(RequestVariant variant, DetourTimeInfo detour, double vehicleWeight, double passengerWeight) {
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(), new double[2], List.of(), 0);
		InsertionPoint pickup = new InsertionPoint(0, start, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(0, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		Insertion insertion = new Insertion(variant, entry, pickup, dropoff, null);
		return new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), false, false, vehicleWeight,
				passengerWeight).calcCost(variant.request(), insertion, detour);
	}

	/** @param weight the vehicle time loss weight, null: the three-argument constructor */
	private static double cost(RequestVariant variant, DetourTimeInfo detour, Integer weight) {
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(), new double[2], List.of(), 0);
		InsertionPoint pickup = new InsertionPoint(0, start, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(0, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		Insertion insertion = new Insertion(variant, entry, pickup, dropoff, null);
		LineServiceCostCalculationStrategy strategy = weight == null
				? new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), false, false)
				: new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), false, false, weight);
		return strategy.calcCost(variant.request(), insertion, detour);
	}
}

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
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.optimizer.insertion.RequestVariant;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;

import com.google.common.collect.ImmutableList;

/**
 * {@link LineServiceCostCalculationStrategy}: the new request's wait and arrival count from its departure at the door, the same
 * for all its stop variants.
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

		assertThat(near).isEqualTo((1500 - DOOR) + (1800 + 60 - DOOR));
		assertThat(far).isEqualTo((1500 - DOOR) + (1800 + 260 - DOOR));
		assertThat(far - near).isEqualTo(200);
	}

	/** Without stop candidates (no walks), the cost is the same as before: from the request's earliest start. */
	@Test
	void withoutWalksTheCostCountsFromTheEarliestStart() {
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(1500, 1500, 0), new DropoffDetourInfo(1800, 1800, 0));

		assertThat(cost(variant(0, 0), detour)).isEqualTo((1500 - DOOR) + (1800 - DOOR));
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
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(), new double[2], List.of(), 0);
		InsertionPoint pickup = new InsertionPoint(0, start, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(0, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		Insertion insertion = new Insertion(variant, entry, pickup, dropoff, null);
		return new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), false, false)
				.calcCost(variant.request(), insertion, detour);
	}
}

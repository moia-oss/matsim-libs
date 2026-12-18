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
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointFactoryImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.optimizer.insertion.RequestVariant;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.stops.StaticPassengerStopDurationProvider;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import com.google.common.collect.ImmutableList;

/**
 * Characterises passenger times at mandatory stops.
 * <ul>
 * <li>With {@code awaitDeparture=false} the vehicle may leave a mandatory stop before its departure time, but waits for a
 * passenger who has booked; with {@code awaitDeparture=true} it waits for the departure time.</li>
 * <li>With {@link FlexibleTransitParams#isLimitTravelTime()}, the latest arrival of a passenger bounds mandatory stops as
 * on-demand stops, and new requests; without it (default), the insertion ignores it everywhere.</li>
 * </ul>
 */
class MandatoryStopPassengerTimesTest {

	private static final double DEPARTURE = 3600;
	private static final double DEPARTURE_OFFSET = 600;
	private static final double ARRIVAL_OFFSET = 540;
	private static final double ARRIVAL = DEPARTURE + 300;

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private static final Link link = mock(Link.class);

	// leaving before the departure time ------------------------------------------------------------------------------------------------------------

	@Test
	void awaitDepartureFalse_vehicleMayLeaveBeforeTheDepartureTime() {
		FixedStopTask stop = fixedStop(false);

		assertThat(stop.calcEarliestDepartureTime()).isEqualTo(ARRIVAL).isLessThan(DEPARTURE + DEPARTURE_OFFSET);
	}

	@Test
	void awaitDepartureTrue_vehicleWaitsForTheDepartureTime() {
		assertThat(fixedStop(true).calcEarliestDepartureTime()).isEqualTo(DEPARTURE + DEPARTURE_OFFSET);
	}

	@Test
	void awaitDepartureFalse_vehicleWaitsForABookedPassenger() {
		FixedStopTask stop = fixedStop(false);
		double passengerAtStop = DEPARTURE + DEPARTURE_OFFSET - 100;
		stop.addPickupRequest(accepted("booked", passengerAtStop, Double.MAX_VALUE, 60));

		assertThat(stop.calcEarliestDepartureTime()).isEqualTo(passengerAtStop + 60);
	}

	// travel time limit ------------------------------------------------------------------------------------------------------------

	@Test
	void latestArrivalOfAnAlightingPassengerBoundsAMandatoryStopAsAnOnDemandStop() {
		double passengerLatestArrival = DEPARTURE + ARRIVAL_OFFSET - 200; // before the schedule's latest arrival
		FixedStopTask stop = fixedStop(false);
		stop.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));
		DefaultDrtStopTask onDemand = new DefaultDrtStopTask(ARRIVAL, ARRIVAL, link);
		onDemand.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));

		assertThat(stop.calcLatestArrivalTime()).isEqualTo(passengerLatestArrival)
				.isEqualTo(onDemand.calcLatestArrivalTime());
	}

	@Test
	void scheduleBoundsAMandatoryStopIfThePassengerMayArriveLater() {
		FixedStopTask stop = fixedStop(false);
		stop.addDropoffRequest(accepted("loose", 0, Double.POSITIVE_INFINITY, 0));

		assertThat(stop.calcLatestArrivalTime()).isEqualTo(DEPARTURE + ARRIVAL_OFFSET);
	}

	@Test
	void insertionWithTheDropoffAfterTheLatestArrivalOfTheNewRequestIsInfeasible() {
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(1100, 1100, 0),
				new DropoffDetourInfo(1900, 1900, 0));

		assertThat(cost(true, detour)).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST); // 400 s too late
		assertThat(cost(false, detour)).isFinite(); // no maximum travel time
	}

	@Test
	void withoutTravelTimeLimitTheWaypointsIgnoreTheLatestArrivalOfThePassengers() {
		double passengerLatestArrival = DEPARTURE + ARRIVAL_OFFSET - 200;
		FixedStopTask mandatory = fixedStop(false);
		mandatory.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));
		DefaultDrtStopTask onDemand = new DefaultDrtStopTask(ARRIVAL, ARRIVAL, link);
		onDemand.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));

		assertThat(waypoints(true, mandatory).getLatestArrivalTime()).isEqualTo(passengerLatestArrival);
		assertThat(waypoints(true, onDemand).getLatestArrivalTime()).isEqualTo(passengerLatestArrival);
		assertThat(waypoints(false, mandatory).getLatestArrivalTime()).isEqualTo(DEPARTURE + ARRIVAL_OFFSET);
		assertThat(waypoints(false, onDemand).getLatestArrivalTime()).isEqualTo(Double.POSITIVE_INFINITY);
		assertThat(waypoints(false, onDemand).getLatestDepartureTime()).isEqualTo(onDemand.calcLatestDepartureTime());
	}

	private static StopWaypoint waypoints(boolean limitTravelTime, DrtStopTask task) {
		IntegerLoadType loadType = new IntegerLoadType("passengers");
		return new FixedStopWaypointFactory(new StopWaypointFactoryImpl(loadType, false), loadType, limitTravelTime)
				.createStopWaypoint(task, loadType.fromInt(0));
	}

	@Test
	void insertionLongerThanTheMaximumRideDurationIsInfeasible() {
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(1100, 1100, 0),
				new DropoffDetourInfo(1400, 1400, 0)); // ride 300 s, arrival before the latest arrival

		assertThat(cost(true, detour, 200)).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
		assertThat(cost(true, detour, 300)).isFinite();
		assertThat(cost(false, detour, 200)).isFinite();
	}

	/**
	 * Boarding at a mandatory stop must end by its latest departure. The vehicle waits until the passenger has boarded, so a
	 * passenger reaching the stop just before the latest departure would make it leave late (Kelheim, Schützenheim: 11 s).
	 */
	@Test
	void boardingAtAMandatoryStopMustEndByItsLatestDeparture() {
		FixedStopTask stop = fixedStop(false);
		double latestDeparture = DEPARTURE + DEPARTURE_OFFSET;

		assertThat(costOfBoardingAt(stop, latestDeparture + 1)).isEqualTo(InsertionCostCalculator.INFEASIBLE_SOLUTION_COST);
		assertThat(costOfBoardingAt(stop, latestDeparture)).isFinite();
	}

	/** The request is merged into the planned stop task; the vehicle leaves when boarding ends, at {@code vehicleDepartureTime}. */
	private static double costOfBoardingAt(FixedStopTask stop, double vehicleDepartureTime) {
		DrtRequest request = mock(DrtRequest.class);
		when(request.getEarliestStartTime()).thenReturn(vehicleDepartureTime - 60);
		when(request.getLatestStartTime()).thenReturn(Double.MAX_VALUE);
		StopWaypoint stopWaypoint = mock(StopWaypoint.class);
		when(stopWaypoint.getTask()).thenReturn(stop);
		when(stopWaypoint.getLink()).thenReturn(link);
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(stopWaypoint), new double[3],
				List.of(0.0), 0);
		Waypoint pickup = mock(Waypoint.class);
		when(pickup.getLink()).thenReturn(link);
		InsertionPoint pickupPoint = new InsertionPoint(1, stopWaypoint, pickup, mock(Waypoint.class));
		InsertionPoint dropoffPoint = new InsertionPoint(1, pickup, mock(Waypoint.class), mock(Waypoint.class));
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(vehicleDepartureTime, vehicleDepartureTime - 60, 0),
				new DropoffDetourInfo(vehicleDepartureTime + 300, vehicleDepartureTime + 300, 0));
		return new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), true, false)
				.calcCost(request, new Insertion(RequestVariant.of(request), entry, pickupPoint, dropoffPoint, null), detour);
	}

	private static double cost(boolean limitTravelTime, DetourTimeInfo detour) {
		return cost(limitTravelTime, detour, Double.POSITIVE_INFINITY);
	}

	private static double cost(boolean limitTravelTime, DetourTimeInfo detour, double maxRideDuration) {
		double latestArrival = 1500;
		DrtRequest request = mock(DrtRequest.class);
		when(request.getEarliestStartTime()).thenReturn(1000.0);
		when(request.getLatestStartTime()).thenReturn(2000.0);
		when(request.getLatestArrivalTime()).thenReturn(latestArrival);
		when(request.getConstraints()).thenReturn(
				new DrtRouteConstraints(Double.POSITIVE_INFINITY, maxRideDuration, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0, true));
		return new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), true, limitTravelTime)
				.calcCost(request, emptyInsertion(request), detour);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private FixedStopTask fixedStop(boolean awaitDeparture) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), new Coord(0, 0),
				false);
		facility.setLinkId(Id.createLinkId("l"));
		TransitRouteStop stop = f.createTransitRouteStopBuilder(facility).arrivalOffset(ARRIVAL_OFFSET)
				.departureOffset(DEPARTURE_OFFSET).awaitDepartureTime(awaitDeparture).latestDepartureOffset(DEPARTURE_OFFSET).build();
		TransitStopFacility endFacility = f.createTransitStopFacility(Id.create("end", TransitStopFacility.class),
				new Coord(0, 0), false);
		endFacility.setLinkId(Id.createLinkId("e"));
		TransitRouteStop end = f.createTransitRouteStopBuilder(endFacility).arrivalOffset(1200).departureOffset(1200).latestDepartureOffset(1200).build();
		// the stop lies between the first and the last mandatory stop, which have their own latest arrival (see ScheduleTimes)
		TransitRouteStop start = f.createTransitRouteStopBuilder(endFacility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(start, stop, end), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		return new FixedStopTask(ARRIVAL, ARRIVAL, link, stop, new LineService(line, route, departure));
	}

	private static AcceptedDrtRequest accepted(String id, double earliestStart, double latestArrival, double pickupDuration) {
		AcceptedDrtRequest accepted = mock(AcceptedDrtRequest.class);
		when(accepted.getId()).thenReturn(Id.create(id, Request.class));
		when(accepted.getEarliestStartTime()).thenReturn(earliestStart);
		when(accepted.getLatestStartTime()).thenReturn(Double.MAX_VALUE);
		when(accepted.getLatestArrivalTime()).thenReturn(latestArrival);
		when(accepted.getPickupDuration()).thenReturn(pickupDuration);
		when(accepted.getDropoffDuration()).thenReturn(0.0);
		return accepted;
	}

	private static Insertion emptyInsertion(DrtRequest request) {
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(), new double[2], List.of(), 0);
		InsertionPoint pickup = new InsertionPoint(0, start, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(0, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		return new Insertion(RequestVariant.of(request), entry, pickup, dropoff, null);
	}
}

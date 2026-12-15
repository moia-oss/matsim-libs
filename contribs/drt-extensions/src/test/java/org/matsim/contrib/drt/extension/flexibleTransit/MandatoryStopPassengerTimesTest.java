package org.matsim.contrib.drt.extension.flexibleTransit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.InsertionPoint;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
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

import com.google.common.collect.ImmutableList;

/**
 * Characterises passenger times at mandatory stops (F3, F8, 15.12.2026); the tests document today's behaviour.
 * <ul>
 * <li>F3: with {@code awaitDeparture=false} the vehicle may leave a mandatory stop before its departure time, but waits for a
 * passenger who has booked; with {@code awaitDeparture=true} it waits for the departure time.</li>
 * <li>F8: the latest arrival of an alighting passenger does not bound the latest arrival at a mandatory stop, and the cost
 * of an insertion does not check the latest arrival of the new request.</li>
 * </ul>
 */
class MandatoryStopPassengerTimesTest {

	private static final double DEPARTURE = 3600;
	private static final double DEPARTURE_OFFSET = 600;
	private static final double ARRIVAL_OFFSET = 540;
	private static final double ARRIVAL = DEPARTURE + 300;

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final Link link = mock(Link.class);

	// F3 ------------------------------------------------------------------------------------------------------------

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

	// F8 ------------------------------------------------------------------------------------------------------------

	@Test
	void latestArrivalOfAnAlightingPassengerIsIgnoredAtAMandatoryStop() {
		FixedStopTask stop = fixedStop(false);
		double passengerLatestArrival = DEPARTURE + ARRIVAL_OFFSET - 200; // before the schedule's latest arrival
		stop.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));

		assertThat(stop.calcLatestArrivalTime()).isEqualTo(DEPARTURE + ARRIVAL_OFFSET).isGreaterThan(passengerLatestArrival);

		// an on-demand stop (plain drt stop task) respects it
		DefaultDrtStopTask onDemand = new DefaultDrtStopTask(ARRIVAL, ARRIVAL, link);
		onDemand.addDropoffRequest(accepted("tight", 0, passengerLatestArrival, 0));
		assertThat(onDemand.calcLatestArrivalTime()).isEqualTo(passengerLatestArrival);
	}

	@Test
	void costOfAnInsertionDoesNotCheckTheLatestArrivalOfTheNewRequest() {
		DrtRequest request = mock(DrtRequest.class);
		when(request.getEarliestStartTime()).thenReturn(1000.0);
		when(request.getLatestStartTime()).thenReturn(2000.0);
		when(request.getLatestArrivalTime()).thenReturn(1500.0);
		DetourTimeInfo detour = new DetourTimeInfo(new PickupDetourInfo(1100, 1100, 0),
				new DropoffDetourInfo(1900, 1900, 0)); // dropoff 400 s after the latest arrival

		double cost = new LineServiceCostCalculationStrategy(StaticPassengerStopDurationProvider.of(60, 0), true)
				.calcCost(request, emptyInsertion(), detour);

		assertThat(cost).isFinite();
	}

	// ---------------------------------------------------------------------------------------------------------------

	private FixedStopTask fixedStop(boolean awaitDeparture) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), new Coord(0, 0),
				false);
		facility.setLinkId(Id.createLinkId("l"));
		TransitRouteStop stop = f.createTransitRouteStopBuilder(facility).arrivalOffset(ARRIVAL_OFFSET)
				.departureOffset(DEPARTURE_OFFSET).awaitDepartureTime(awaitDeparture).build();
		TransitStopFacility endFacility = f.createTransitStopFacility(Id.create("end", TransitStopFacility.class),
				new Coord(0, 0), false);
		endFacility.setLinkId(Id.createLinkId("e"));
		TransitRouteStop end = f.createTransitRouteStopBuilder(endFacility).arrivalOffset(1200).departureOffset(1200).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(stop, end), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), DEPARTURE);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		return new FixedStopTask(new DefaultDrtStopTask(ARRIVAL, ARRIVAL, link), stop, new LineService(line, route, departure));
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

	private Insertion emptyInsertion() {
		Waypoint.Start start = new Waypoint.Start(new DrtStayTask(0, 1000, link), link, 0, null);
		VehicleEntry entry = new VehicleEntry(mock(DvrpVehicle.class), start, ImmutableList.of(), new double[2], List.of(), 0);
		InsertionPoint pickup = new InsertionPoint(0, start, mock(Waypoint.class), mock(Waypoint.class));
		InsertionPoint dropoff = new InsertionPoint(0, mock(Waypoint.class), mock(Waypoint.class), mock(Waypoint.class));
		return new Insertion(entry, pickup, dropoff, null);
	}
}

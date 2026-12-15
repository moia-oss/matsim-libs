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
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceManager.LineServiceChain;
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

	private LineServiceChain chain() {
		TransitStopFacility stop = f.createTransitStopFacility(Id.create("s", TransitStopFacility.class), null, false);
		stop.setLinkId(Id.createLinkId("s"));
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null,
				List.of(f.createTransitRouteStopBuilder(stop).arrivalOffset(0).departureOffset(0).build()), "flex");
		Departure departure = f.createDeparture(Id.create("d", Departure.class), 3600);
		route.addDeparture(departure);
		TransitLine line = f.createTransitLine(Id.create("l", TransitLine.class));
		line.addRoute(route);
		return new LineServiceChain(new LineService(line, route, departure), List.of());
	}
}

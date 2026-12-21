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
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ForkJoinPool;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.matsim.api.core.v01.events.Event;
import org.matsim.contrib.dvrp.tracker.OnlineDriveTaskTracker;
import org.matsim.contrib.dvrp.util.LinkTimePair;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.schedule.DrtDriveTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.schedule.DrtTaskFactoryImpl;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.fleet.FleetSpecificationImpl;
import org.matsim.contrib.dvrp.fleet.Fleets;
import org.matsim.contrib.dvrp.fleet.ImmutableDvrpVehicleSpecification;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.DivertedVrpPath;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.contrib.dvrp.schedule.Schedule;
import org.matsim.contrib.dvrp.schedule.StayTask;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Characterisation of the vehicle assignment in {@link LineServiceManager}: how a chain of line services is placed on a
 * vehicle schedule, including the cases of a missing vehicle, a driving vehicle, an ongoing stop and a chain between two
 * services already on the vehicle.
 * <p>
 * Network: nodes 0..5 on a line, 1000 m apart, 10 m/s. Route with stops s1 (link 3_4, offset 0) and s2 (link 4_5, offset
 * 300 s). The vehicle selection is fixed per test (vehicle and insertion index); vehicle entries are built from the
 * vehicle's current schedule.
 */
class LineServiceManagerCharacterizationTest {

	private static final double SERVICE_END = 30 * 3600;
	private static final double LEAD = FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME;

	private final IntegerLoadType loadType = new IntegerLoadType("passengers");
	private final TravelTime travelTime = new FreeSpeedTravelTime();
	private final Network network = createNetwork();
	private final LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
			new OnlyTimeDependentTravelDisutility(travelTime), travelTime);
	private final DrtTaskFactory taskFactory = new DrtTaskFactoryImpl();
	private final ForkJoinPool pool = new ForkJoinPool(1);
	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();

	@AfterEach
	void shutdown() {
		pool.shutdown();
	}

	/** A chain of two departures on an idle vehicle: both services are planned back to back, then a final stay. */
	@Test
	void chainOnIdleVehicle() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		TransitSchedule schedule = schedule(List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 8400, null)));
		LineServiceManager manager = manager(schedule, vehicle, entry -> 0);

		manager.doSimStep(7200 - LEAD);

		List<FixedStopTask> stops = fixedStops(vehicle);
		assertThat(stops).extracting(t -> t.getStop().getStopFacility().getId().toString(),
				t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly(tuple("s1", "d1"), tuple("s2", "d1"),
						tuple("s1", "d2"), tuple("s2", "d2"));
		// first stop of each service at its departure time; the vehicle waits there if it is early
		assertThat(stops.get(0).getBeginTime()).isEqualTo(7200);
		assertThat(stops.get(2).getBeginTime()).isEqualTo(8400);
		assertThat(stops.get(1).getBeginTime()).isLessThanOrEqualTo(7200 + 300);
		assertThat(lastTask(vehicle)).isInstanceOf(StayTask.class);
		assertThat(lastTask(vehicle).getEndTime()).isEqualTo(SERVICE_END);
		assertThat(manager.getActiveLineServiceVehicles().get(vehicle.getId()))
				.extracting(s -> s.getDeparture().getId().toString()).containsExactly("d1", "d2");

		// running through the stops in schedule order empties the queue and deactivates the vehicle
		stops.forEach(t -> manager.arrival(vehicle, t));
		assertThat(manager.getActiveLineServiceVehicles()).doesNotContainKey(vehicle.getId());
	}

	/** Two chains on one vehicle, the second appended after the first: arrivals in schedule order work. */
	@Test
	void secondChainAppendedAfterTheFirst() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		TransitSchedule schedule = schedule(List.of(new Dep("d1", 7200, null), new Dep("d2", 9000, null)));
		LineServiceManager manager = manager(schedule, vehicle, entry -> entry.stops.size());

		manager.doSimStep(7200 - LEAD);
		manager.doSimStep(9000 - LEAD);

		List<FixedStopTask> stops = fixedStops(vehicle);
		assertThat(stops).extracting(t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly("d1", "d1", "d2", "d2");
		stops.forEach(t -> manager.arrival(vehicle, t));
		assertThat(manager.getActiveLineServiceVehicles()).doesNotContainKey(vehicle.getId());
	}

	/** A line service inserted after an existing on-demand stop: the stop stays where it is, the line follows. */
	@Test
	void lineServiceAfterExistingOnDemandStop() {
		DvrpVehicle vehicle = vehicle(link("0_1"));
		Schedule s = vehicle.getSchedule();
		double now = 7200 - LEAD;
		s.addTask(taskFactory.createStayTask(vehicle, 0, now, link("0_1")));
		DrtStopTask onDemand = appendDriveAndStop(vehicle, link("0_1"), now, link("1_2"));
		s.addTask(taskFactory.createStayTask(vehicle, onDemand.getEndTime(), SERVICE_END, onDemand.getLink()));
		s.nextTask(); // idle stay until now, then drive to the on-demand stop

		LineServiceManager manager = manager(schedule(List.of(new Dep("d1", 7200, null))), vehicle, entry -> 1);
		manager.doSimStep(now);

		List<? extends Task> tasks = s.getTasks();
		int onDemandIdx = tasks.indexOf(onDemand);
		assertThat(onDemandIdx).isPositive();
		assertThat(fixedStops(vehicle)).allSatisfy(t -> assertThat(t.getTaskIdx()).isGreaterThan(onDemandIdx));
		assertThat(fixedStops(vehicle).getFirst().getBeginTime()).isEqualTo(7200);
	}

	/** No vehicle for a chain: the chain is cancelled with an event, the simulation goes on */
	@Test
	void noVehicle_chainIsCancelledWithAnEvent() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		FlexibleTransitVehicleSelectionStrategy none = (now, entries, chain) -> Optional.empty();
		EventsManager events = mock(EventsManager.class);
		LineServiceManager manager = new LineServiceManager(schedule(List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 8400, null))),
				none, network, travelTime, router, pool, this::entryOf, fleetOf(vehicle), events, taskFactory, LEAD, "flexMode");

		manager.doSimStep(7200 - LEAD);

		ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
		verify(events).processEvent(captor.capture());
		assertThat(captor.getValue()).isInstanceOfSatisfying(LineServiceCancelledEvent.class, e -> {
			assertThat(e.getMode()).isEqualTo("flexMode");
			assertThat(e.getDepartureTime()).isEqualTo(7200);
			assertThat(e.getServices()).isEqualTo(2);
		});
		assertThat(fixedStops(vehicle)).isEmpty();
		assertThat(manager.getActiveLineServiceVehicles()).isEmpty();
		manager.doSimStep(7200 - LEAD + 1); // not offered again
		verify(events, times(1)).processEvent(any());
	}

	/** The events carry the mode of the line service, also in their attributes (written to the events file). */
	@Test
	void eventsCarryTheMode() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		FlexibleTransitVehicleSelectionStrategy select = (now, entries, chain) -> Optional.of(
				new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entries.get(vehicle.getId()), 0, 0));
		EventsManager events = mock(EventsManager.class);
		LineServiceManager manager = new LineServiceManager(schedule(List.of(new Dep("d1", 7200, null))), select, network,
				travelTime, router, pool, this::entryOf, fleetOf(vehicle), events, taskFactory, LEAD, "flexMode");

		manager.doSimStep(7200 - LEAD);

		ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
		verify(events).processEvent(captor.capture());
		assertThat(captor.getValue()).isInstanceOfSatisfying(LineServiceScheduledEvent.class, e -> {
			assertThat(e.getMode()).isEqualTo("flexMode");
			assertThat(e.getAttributes()).containsEntry(LineServiceScheduledEvent.ATTRIBUTE_MODE, "flexMode");
		});
		assertThat(new LineServiceCancelledEvent(0, "flexMode", null, null, 0, 1).getAttributes())
				.containsEntry(LineServiceCancelledEvent.ATTRIBUTE_MODE, "flexMode");
	}

	/** Vehicle without stops but driving (e.g. rebalancing): the drive is diverted to the line start */
	@Test
	void vehicleDrivingWithoutStops_driveIsDiverted() {
		DvrpVehicle vehicle = vehicle(link("0_1"));
		Schedule s = vehicle.getSchedule();
		double now = 7200 - LEAD;
		s.addTask(taskFactory.createStayTask(vehicle, 0, now, link("0_1")));
		VrpPathWithTravelData path = VrpPaths.calcAndCreatePath(link("0_1"), link("2_3"), now, router, travelTime);
		DrtDriveTask rebalancing = taskFactory.createDriveTask(vehicle, path, DrtDriveTask.TYPE);
		s.addTask(rebalancing);
		s.addTask(taskFactory.createStayTask(vehicle, rebalancing.getEndTime(), SERVICE_END, link("2_3")));
		s.nextTask();
		s.nextTask(); // rebalancing drive is the current task
		// diversion right at the start of the drive; applies the new path like OnlineDriveTaskTrackerImpl
		OnlineDriveTaskTracker tracker = mock(OnlineDriveTaskTracker.class);
		when(tracker.getDiversionPoint()).thenReturn(new LinkTimePair(link("0_1"), now));
		doAnswer(invocation -> {
			VrpPathWithTravelData newSubPath = invocation.getArgument(0);
			rebalancing.pathDiverted(new DivertedVrpPath(path, newSubPath, 0), newSubPath.getArrivalTime());
			return null;
		}).when(tracker).divertPath(any());
		rebalancing.initTaskTracker(tracker);

		LineServiceManager manager = manager(schedule(List.of(new Dep("d1", 7200, null))), vehicle, entry -> 0);
		manager.doSimStep(now);

		verify(tracker, times(1)).divertPath(any());
		// the stay after the rebalancing drive is gone, the line follows the (diverted) drive directly
		assertThat(s.getTasks().get(rebalancing.getTaskIdx() + 1)).isNotInstanceOf(DrtDriveTask.class);
		assertThat(fixedStops(vehicle)).extracting(t -> t.getStop().getStopFacility().getId().toString())
				.containsExactly("s1", "s2");
		assertThat(fixedStops(vehicle).getFirst().getBeginTime()).isEqualTo(7200);
	}

	/** Insertion at index 0 during an ongoing stop: the stop ends first, its later stops follow the line */
	@Test
	void insertionAtIndex0DuringOngoingStop_lineStartsAfterTheStop() {
		DvrpVehicle vehicle = vehicle(link("0_1"));
		Schedule s = vehicle.getSchedule();
		double now = 7200 - LEAD;
		s.addTask(taskFactory.createStayTask(vehicle, 0, now - 30, link("0_1")));
		DrtStopTask ongoing = taskFactory.createStopTask(vehicle, now - 30, now + 30, link("0_1"));
		s.addTask(ongoing);
		DrtStopTask next = appendDriveAndStop(vehicle, link("0_1"), ongoing.getEndTime(), link("1_2"));
		s.addTask(taskFactory.createStayTask(vehicle, next.getEndTime(), SERVICE_END, next.getLink()));
		s.nextTask();
		s.nextTask(); // the stop is ongoing

		LineServiceManager manager = manager(schedule(List.of(new Dep("d1", 7200, null))), vehicle, entry -> 0);
		manager.doSimStep(now);

		List<? extends Task> tasks = s.getTasks();
		assertThat(tasks.get(ongoing.getTaskIdx())).isSameAs(ongoing);
		assertThat(ongoing.getEndTime()).isEqualTo(now + 30);
		assertThat(tasks.get(ongoing.getTaskIdx() + 1)).isInstanceOf(DrtDriveTask.class);
		assertThat(((DrtDriveTask) tasks.get(ongoing.getTaskIdx() + 1)).getBeginTime()).isEqualTo(now + 30);
		List<FixedStopTask> fixed = fixedStops(vehicle);
		assertThat(fixed).hasSize(2);
		// the former next stop (link 1_2) is re-added after the line service
		DrtStopTask readded = tasks.stream().filter(DrtStopTask.class::isInstance).map(DrtStopTask.class::cast)
				.filter(t -> !(t instanceof FixedStopTask) && t != ongoing).findFirst().orElseThrow();
		assertThat(readded.getLink()).isEqualTo(link("1_2"));
		assertThat(readded.getTaskIdx()).isGreaterThan(fixed.getLast().getTaskIdx());
	}

	/**
	 * A chain inserted between two services already on the vehicle is queued in departure order.
	 * The vehicle runs d1, d3, d2, and so does the queue: all arrivals pass.
	 */
	@Test
	void chainInsertedBeforeQueuedServices_queueFollowsDepartureOrder() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		// d1 chained to d2 two hours later; d3 departs in between
		TransitSchedule schedule = schedule(List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 14400, null),
				new Dep("d3", 9000, null)));
		// first chain at index 0; d3 after the last stop of d1 (two fixed stops), before d2
		LineServiceManager manager = manager(schedule, vehicle, entry -> entry.stops.isEmpty() ? 0 : 2);

		manager.doSimStep(7200 - LEAD);
		manager.doSimStep(9000 - LEAD);

		List<FixedStopTask> stops = fixedStops(vehicle);
		assertThat(stops).extracting(t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly("d1", "d1", "d3", "d3", "d2", "d2");
		assertThat(manager.getActiveLineServiceVehicles().get(vehicle.getId()))
				.extracting(t -> t.getDeparture().getId().toString()).containsExactly("d1", "d3", "d2");

		stops.forEach(t -> manager.arrival(vehicle, t));
		assertThat(manager.getActiveLineServiceVehicles()).doesNotContainKey(vehicle.getId());
	}

	/**
	 * Rolling planning: with a horizon, the chain is planned service by service, the next one by its first stop (the marker).
	 * Stepping through the day gives the same schedule as planning the chain at once.
	 */
	@Test
	void rollingPlanning_endsWithTheScheduleOfTheWholeChain() {
		List<Dep> chain = List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 8400, "d3"), new Dep("d3", 9600, "d4"),
				new Dep("d4", 10800, null));
		DvrpVehicle whole = idleVehicle(link("0_1"));
		LineServiceManager wholeManager = manager(schedule(chain), whole, entry -> entry.stops.size());
		DvrpVehicle rolling = idleVehicle(link("0_1"));
		LineServiceManager rollingManager = manager(schedule(chain), rolling, entry -> entry.stops.size(), LEAD);

		wholeManager.doSimStep(7200 - LEAD);
		rollingManager.doSimStep(7200 - LEAD);

		// d1 in full, d2 by its first stop only
		assertThat(fixedStops(rolling)).extracting(t -> t.getStop().getStopFacility().getId().toString(),
				t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly(tuple("s1", "d1"), tuple("s2", "d1"), tuple("s1", "d2"));
		assertThat(lastTask(rolling)).isInstanceOf(StayTask.class);
		assertThat(rollingManager.hasPendingServices(rolling.getId())).isTrue();
		// the queue holds all services of the chain, as without the horizon
		assertThat(rollingManager.getActiveLineServiceVehicles().get(rolling.getId()))
				.extracting(t -> t.getDeparture().getId().toString()).containsExactly("d1", "d2", "d3", "d4");

		for (double now = 7200 - LEAD + 1; now <= 10800; now++) {
			wholeManager.doSimStep(now);
			rollingManager.doSimStep(now);
		}

		assertThat(rollingManager.hasPendingServices(rolling.getId())).isFalse();
		assertThat(describe(rolling)).isEqualTo(describe(whole));
		fixedStops(rolling).forEach(t -> rollingManager.arrival(rolling, t));
		assertThat(rollingManager.getActiveLineServiceVehicles()).doesNotContainKey(rolling.getId());
	}

	/** A service comes into the plan when its departure is within the horizon, not earlier. */
	@Test
	void rollingPlanning_aServiceIsPlannedWhenItComesWithinTheHorizon() {
		List<Dep> chain = List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 8400, "d3"), new Dep("d3", 9600, null));
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		LineServiceManager manager = manager(schedule(chain), vehicle, entry -> entry.stops.size(), LEAD);

		manager.doSimStep(7200 - LEAD);
		manager.doSimStep(8400 - LEAD - 1);
		assertThat(fixedStops(vehicle)).hasSize(3);
		manager.doSimStep(8400 - LEAD);
		assertThat(fixedStops(vehicle)).extracting(t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly("d1", "d1", "d2", "d2", "d3");
	}

	/** Behind its marker a vehicle is busy with its pending services: a further chain is not appended there. */
	@Test
	void rollingPlanning_noChainBehindTheMarker() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		TransitSchedule schedule = schedule(List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 9000, null),
				new Dep("x", 7300, null)));
		EventsManager events = mock(EventsManager.class);
		FlexibleTransitVehicleSelectionStrategy appendIfPresent = (now, entries, c) -> Optional.ofNullable(
						entries.get(vehicle.getId()))
				.map(entry -> new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entry, 0, entry.stops.size()));
		LineServiceManager manager = new LineServiceManager(schedule, appendIfPresent, network, travelTime, router, pool,
				this::entryOf, fleetOf(vehicle), events, taskFactory, LEAD, 0, LEAD, "drt");

		manager.doSimStep(7200 - LEAD);
		manager.doSimStep(7300 - LEAD);

		assertThat(fixedStops(vehicle)).extracting(t -> t.getLineService().getDeparture().getId().toString())
				.containsExactly("d1", "d1", "d2");
		ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
		verify(events, times(2)).processEvent(captor.capture());
		assertThat(captor.getAllValues().getLast()).isInstanceOfSatisfying(LineServiceCancelledEvent.class,
				e -> assertThat(e.getDepartureTime()).isEqualTo(7300));
	}

	/** Horizon 0 plans the whole chain; a horizon below the lead time is refused (a due chain would lie outside it). */
	@Test
	void rollingPlanning_horizonZeroOrAtLeastTheLeadTime() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		LineServiceManager manager = manager(schedule(List.of(new Dep("d1", 7200, "d2"), new Dep("d2", 9600, null))),
				vehicle, entry -> 0, 0);
		manager.doSimStep(7200 - LEAD);
		assertThat(fixedStops(vehicle)).hasSize(4);
		assertThat(manager.hasPendingServices(vehicle.getId())).isFalse();

		assertThatThrownBy(() -> manager(schedule(List.of()), vehicle, entry -> 0, LEAD - 1))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("horizon");
	}

	// ---------------------------------------------------------------------------------------------------------------

	/** The tasks of the vehicle, each as class, begin, end and link. */
	private static List<String> describe(DvrpVehicle vehicle) {
		return vehicle.getSchedule().getTasks().stream().map(t -> t.getClass().getSimpleName() + " " + t.getBeginTime() + "-"
				+ t.getEndTime() + " " + org.matsim.contrib.dvrp.schedule.Tasks.getEndLink(t).getId()).toList();
	}

	private record Dep(String id, double time, String chainedTo) {
	}

	private LineServiceManager manager(TransitSchedule schedule, DvrpVehicle vehicle, ToIntFunction<VehicleEntry> index) {
		return manager(schedule, vehicle, index, 0);
	}

	private LineServiceManager manager(TransitSchedule schedule, DvrpVehicle vehicle, ToIntFunction<VehicleEntry> index,
			double planningHorizon) {
		FlexibleTransitVehicleSelectionStrategy select = (now, entries, chain) -> {
			VehicleEntry entry = entries.get(vehicle.getId());
			return Optional.of(new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entry, 0,
					index.applyAsInt(entry)));
		};
		return new LineServiceManager(schedule, select, network, travelTime, router, pool, this::entryOf,
				fleetOf(vehicle), mock(EventsManager.class), taskFactory, LEAD, 0, planningHorizon, "drt");
	}

	/** Vehicle entry from the current schedule: start = current task, stops = the stop tasks after it. */
	private VehicleEntry entryOf(DvrpVehicle vehicle, double now) {
		Schedule s = vehicle.getSchedule();
		Task current = s.getCurrentTask();
		Link startLink = current instanceof StayTask stay ? stay.getLink()
				: current instanceof DrtDriveTask drive ? drive.getPath().getFromLink() : null;
		List<StopWaypoint> stops = new ArrayList<>();
		for (Task t : s.getTasks().subList(current.getTaskIdx() + 1, s.getTaskCount())) {
			if (t instanceof DrtStopTask stop) {
				stops.add(new StopWaypointImpl(stop, loadType.getEmptyLoad(), loadType, false));
			}
		}
		double[] slack = new double[stops.size() + 2];
		List<Double> stays = new ArrayList<>();
		stops.forEach(x -> stays.add(0.));
		double startTime = current instanceof DrtStopTask ? current.getEndTime() : now; // as VehicleDataEntryFactoryImpl
		return new VehicleEntry(vehicle, new Waypoint.Start(current, startLink, startTime, loadType.getEmptyLoad()),
				com.google.common.collect.ImmutableList.copyOf(stops), slack, stays, now);
	}

	private DrtStopTask appendDriveAndStop(DvrpVehicle vehicle, Link from, double time, Link to) {
		VrpPathWithTravelData path = VrpPaths.calcAndCreatePath(from, to, time, router, travelTime);
		DrtDriveTask drive = taskFactory.createDriveTask(vehicle, path, DrtDriveTask.TYPE);
		vehicle.getSchedule().addTask(drive);
		DrtStopTask stop = taskFactory.createStopTask(vehicle, drive.getEndTime(), drive.getEndTime() + 60, to);
		vehicle.getSchedule().addTask(stop);
		return stop;
	}

	private static List<FixedStopTask> fixedStops(DvrpVehicle vehicle) {
		return vehicle.getSchedule().getTasks().stream().filter(FixedStopTask.class::isInstance)
				.map(FixedStopTask.class::cast).toList();
	}

	private static Task lastTask(DvrpVehicle vehicle) {
		return vehicle.getSchedule().getTasks().getLast();
	}

	/** Idle vehicle: one stay task until the end of service, started. */
	private DvrpVehicle idleVehicle(Link depot) {
		DvrpVehicle vehicle = vehicle(depot);
		vehicle.getSchedule().addTask(taskFactory.createStayTask(vehicle, 0, SERVICE_END, depot));
		vehicle.getSchedule().nextTask();
		return vehicle;
	}

	private DvrpVehicle vehicle(Link depot) {
		FleetSpecificationImpl spec = new FleetSpecificationImpl();
		spec.addVehicleSpecification(ImmutableDvrpVehicleSpecification.newBuilder()
				.id(Id.create("v1", DvrpVehicle.class))
				.startLinkId(depot.getId())
				.capacity(8)
				.serviceBeginTime(0)
				.serviceEndTime(SERVICE_END)
				.build());
		return Fleets.createDefaultFleet(spec, x -> depot).getVehicles().values().iterator().next();
	}

	private static Fleet fleetOf(DvrpVehicle vehicle) {
		return () -> com.google.common.collect.ImmutableMap.of(vehicle.getId(), vehicle);
	}

	private TransitSchedule schedule(List<Dep> departures) {
		TransitSchedule schedule = f.createTransitSchedule();
		TransitStopFacility s1 = stopFacility("s1", "3_4", 3500);
		TransitStopFacility s2 = stopFacility("s2", "4_5", 4500);
		schedule.addStopFacility(s1);
		schedule.addStopFacility(s2);
		TransitRouteStop rs1 = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
		TransitRouteStop rs2 = f.createTransitRouteStopBuilder(s2).arrivalOffset(300).departureOffset(300).latestDepartureOffset(300).build();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(rs1, rs2), "flex");
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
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

	private TransitStopFacility stopFacility(String id, String linkId, double x) {
		TransitStopFacility s = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(x, 0),
				false);
		s.setLinkId(Id.createLinkId(linkId));
		return s;
	}

	private static Network createNetwork() {
		Network network = NetworkUtils.createNetwork();
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= 5; i++) {
			nodes.add(NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 1000, 0)));
		}
		for (int i = 0; i < 5; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i + "_" + (i + 1)), nodes.get(i), nodes.get(i + 1),
					1000, 10, 1000, 1);
			NetworkUtils.createAndAddLink(network, Id.createLinkId((i + 1) + "_" + i), nodes.get(i + 1), nodes.get(i),
					1000, 10, 1000, 1);
		}
		return network;
	}

	private Link link(String id) {
		return network.getLinks().get(Id.createLinkId(id));
	}
}

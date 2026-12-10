package org.matsim.contrib.drt.extension.flexibleTransit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ForkJoinPool;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
 * Characterisation of the vehicle assignment in {@link LineServiceManager} before the redesign (MOB-1747): how a chain of
 * line services is placed on a vehicle schedule, and the known failures. Tests named {@code knownBug...} assert today's
 * wrong behaviour; they must be inverted when the bug is fixed.
 * <p>
 * Network: nodes 0..5 on a line, 1000 m apart, 10 m/s. Route with stops s1 (link 3_4, offset 0) and s2 (link 4_5, offset
 * 300 s). The vehicle selection is fixed per test (vehicle and insertion index); vehicle entries are built from the
 * vehicle's current schedule.
 */
class LineServiceManagerCharacterizationTest {

	private static final double SERVICE_END = 30 * 3600;
	private static final double LEAD = LineServiceManager.DEFAULT_LEAD_TIME_S;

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

	/** No vehicle for a chain: the simulation stops with a RuntimeException (F6, to become an event). */
	@Test
	void knownBug_F6_noVehicleAbortsTheSimulation() {
		DvrpVehicle vehicle = idleVehicle(link("0_1"));
		FlexibleTransitVehicleSelectionStrategy none = (now, entries, chain) -> Optional.empty();
		LineServiceManager manager = new LineServiceManager(schedule(List.of(new Dep("d1", 7200, null))), none, network,
				travelTime, router, pool, this::entryOf, fleetOf(vehicle), mock(EventsManager.class), taskFactory);

		assertThatThrownBy(() -> manager.doSimStep(7200 - LEAD)).isInstanceOf(RuntimeException.class)
				.hasMessageContaining("could not find a vehicle to schedule line service chain with first departure d1");
	}

	/** Vehicle without stops but driving (e.g. rebalancing): the current task is cast to a stay task (F4). */
	@Test
	void knownBug_F4_vehicleDrivingWithoutStopsIsCastToStay() {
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

		LineServiceManager manager = manager(schedule(List.of(new Dep("d1", 7200, null))), vehicle, entry -> 0);

		assertThatThrownBy(() -> manager.doSimStep(now)).isInstanceOf(ClassCastException.class)
				.hasMessageContaining("DrtDriveTask").hasMessageContaining("DrtStayTask")
				.satisfies(e -> assertThat(e.getStackTrace()[0].getMethodName()).isEqualTo("scheduleLineServiceChain"));
	}

	/** Insertion at index 0 while the vehicle is in an ongoing stop with further stops ahead (F5). */
	@Test
	void knownBug_F5_insertionAtIndex0DuringOngoingStopThrows() {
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

		assertThatThrownBy(() -> manager.doSimStep(now)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Unexpected current task for insertion before first stop");
	}

	/**
	 * A chain inserted between two services already on the vehicle is appended at the tail of the vehicle's queue (F10).
	 * The vehicle then runs d1, d3, d2, but the queue says d1, d2, d3: the arrival at the end of d3 fails.
	 */
	@Test
	void knownBug_F10_chainInsertedBeforeQueuedServicesBreaksTheQueueOrder() {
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
				.extracting(t -> t.getDeparture().getId().toString()).containsExactly("d1", "d2", "d3");

		manager.arrival(vehicle, stops.get(0));
		manager.arrival(vehicle, stops.get(1));
		manager.arrival(vehicle, stops.get(2));
		// d3 ends next, but the head of the queue is d2: the check in arrival() fails, not the stop order of d3
		assertThat(manager.getActiveLineServiceVehicles().get(vehicle.getId()).peek().getDeparture().getId().toString())
				.isEqualTo("d2");
		assertThatThrownBy(() -> manager.arrival(vehicle, stops.get(3)))
				.isInstanceOf(com.google.common.base.VerifyException.class)
				.satisfies(e -> assertThat(java.util.Arrays.stream(e.getStackTrace())
						.filter(f -> f.getClassName().startsWith("org.matsim")).findFirst().orElseThrow().getMethodName())
						.isEqualTo("arrival"));
	}

	// ---------------------------------------------------------------------------------------------------------------

	private record Dep(String id, double time, String chainedTo) {
	}

	private LineServiceManager manager(TransitSchedule schedule, DvrpVehicle vehicle, ToIntFunction<VehicleEntry> index) {
		FlexibleTransitVehicleSelectionStrategy select = (now, entries, chain) -> {
			VehicleEntry entry = entries.get(vehicle.getId());
			return Optional.of(new FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion(entry, 0,
					index.applyAsInt(entry)));
		};
		return new LineServiceManager(schedule, select, network, travelTime, router, pool, this::entryOf,
				fleetOf(vehicle), mock(EventsManager.class), taskFactory);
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
		return new VehicleEntry(vehicle, new Waypoint.Start(current, startLink, now, loadType.getEmptyLoad()),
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
		TransitRouteStop rs1 = f.createTransitRouteStop(s1, 0, 0);
		TransitRouteStop rs2 = f.createTransitRouteStop(s2, 300, 300);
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

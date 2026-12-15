package org.matsim.contrib.drt.extension.flexibleTransit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import com.google.inject.Key;
import org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim.PassengersAndWavLoadType;
import org.matsim.contrib.dvrp.run.DvrpModes;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim.RunKelheim;
import org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim.RunKelheim.PrebookingLogicType;
import org.matsim.contrib.drt.passenger.events.DrtRequestSubmittedEvent;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.DrtControlerCreator;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.FleetSpecification;
import org.matsim.contrib.dvrp.fleet.FleetSpecificationImpl;
import org.matsim.contrib.dvrp.fleet.ImmutableDvrpVehicleSpecification;
import org.matsim.contrib.dvrp.passenger.PassengerRequestRejectedEvent;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeModule;
import org.matsim.core.config.Config;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.testcases.MatsimTestUtils;

/**
 * Smoke test for flex transit, wired like {@link RunKelheim}: one vehicle, one line (three mandatory stops, one
 * departure) plus an optional stop, and two passengers riding with the line service: one from the optional stop and
 * one between mandatory stops.
 * <p>
 * As in the Kelheim runs, {@code mixed = false}: requests are only inserted into vehicles with an active line service.
 * Departures are chosen so that the requests fit whether they are submitted at departure or prebooked 30 min ahead
 * (the line service is scheduled 30 min before its departure).
 * <p>
 * Checks that the line service is scheduled and served at its mandatory stops on time and that both passengers
 * arrive. It is a safety net for porting and refactoring, not a test of the dispatching quality.
 */
class FlexTransitSmokeTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private static final double LINE_DEPARTURE = 8 * 3600;
	private static final double OFFSET_S2 = 300;
	private static final double OFFSET_S3 = 600;
	private static final double OPTIONAL_STOP_DEPARTURE = LINE_DEPARTURE + 30;
	private static final double MANDATORY_STOPS_DEPARTURE = LINE_DEPARTURE + 120;

	private static final double PREBOOKING_SLACK = 1800;

	/** The default prebooking logic of {@link RunKelheim}. */
	@Test
	void passengersAreServedByTheLineService_adaptivePrebooking(@TempDir Path inputDir) {
		// No check of the submission time: on this MATSim version, AdaptivePrebookingLogic submits at departure
		// (fixed upstream in matsim-org/matsim-libs#5231).
		run(inputDir, PrebookingLogicType.ADAPTIVE);
	}

	/** The prebooking logic of the ABMTrans 2026 runs: every request 30 min before its planned departure. */
	@Test
	void passengersAreServedByTheLineService_probabilityBasedPrebooking(@TempDir Path inputDir) {
		List<Event> events = run(inputDir, PrebookingLogicType.PROBABILITY);

		Map<String, Double> submissionTimes = events.stream().filter(DrtRequestSubmittedEvent.class::isInstance)
				.map(DrtRequestSubmittedEvent.class::cast)
				.collect(Collectors.toMap(e -> e.getPersonIds().getFirst().toString(), Event::getTime));
		assertThat(submissionTimes).containsOnly(
				Map.entry("optionalStop", OPTIONAL_STOP_DEPARTURE - PREBOOKING_SLACK),
				Map.entry("mandatoryStops", MANDATORY_STOPS_DEPARTURE - PREBOOKING_SLACK));
	}

	private List<Event> run(Path inputDir, PrebookingLogicType prebookingLogic) {
		Config config = RunKelheim.createConfig(true, 1000, 0.3, 0.3, "EstimatedDemand", 1.0);
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.global().setNumberOfThreads(1);
		config.qsim().setNumberOfThreads(1);
		config.eventsManager().setNumberOfThreads(1);
		config.controller().setWriteEventsInterval(0);
		config.controller().setDumpDataAtEnd(false);

		DrtWithExtensionsConfigGroup drtConfig = (DrtWithExtensionsConfigGroup) DrtConfigGroup.getSingleModeDrtConfig(config);
		drtConfig.setNumberOfThreads(1);

		Scenario scenario = DrtControlerCreator.createScenarioWithDrtRouteFactory(config);
		createNetwork(scenario.getNetwork());

		TransitSchedule schedule = createTransitSchedule(scenario);
		// not in the output directory, which the controller clears on start
		String scheduleFile = inputDir.resolve("flex-schedule.xml").toString();
		new TransitScheduleWriter(schedule).writeFile(scheduleFile);
		drtConfig.setTransitStopFile(scheduleFile);
		RunKelheim.addKelheimFlexParams(drtConfig);

		createPopulation(scenario.getPopulation(), scenario.getNetwork());

		Controler controller = DrtControlerCreator.createControler(config, scenario, false);
		RunKelheim.configureFlexTransit(controller, drtConfig, prebookingLogic);
		controller.addOverridingModule(new AbstractDvrpModeModule(drtConfig.getMode()) {
			@Override
			public void install() {
				bindModal(FleetSpecification.class).toInstance(createFleet());
			}
		});

		List<Event> events = new ArrayList<>();
		controller.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance((BasicEventHandler) events::add);
			}
		});

		controller.run();

		// the line schedule is read once and bound for the mode, not per iteration
		Key<TransitSchedule> lineSchedule = Key.get(TransitSchedule.class, DvrpModes.mode(drtConfig.getMode()));
		assertThat(controller.getInjector().getInstance(lineSchedule))
				.isSameAs(controller.getInjector().getInstance(lineSchedule))
				.satisfies(s -> assertThat(s.getTransitLines()).hasSize(1));

		assertThat(events).filteredOn(PassengerRequestRejectedEvent.class::isInstance).isEmpty();
		assertThat(events).filteredOn(PersonStuckEvent.class::isInstance).isEmpty();

		assertThat(events).filteredOn(LineServiceScheduledEvent.class::isInstance).hasSize(1);

		List<FixedStopArrivalEvent> arrivals = events.stream().filter(FixedStopArrivalEvent.class::isInstance)
				.map(FixedStopArrivalEvent.class::cast).toList();
		assertThat(arrivals).extracting(e -> e.getAttributes().get(FixedStopArrivalEvent.ATTRIBUTE_STOP))
				.containsExactly("S1", "S2", "S3");
		// mandatory stops are reached no later than their scheduled departure
		assertThat(arrivals.get(0).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE);
		assertThat(arrivals.get(1).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE + OFFSET_S2);
		assertThat(arrivals.get(2).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE + OFFSET_S3);

		List<String> drtArrivals = events.stream().filter(PersonArrivalEvent.class::isInstance)
				.map(PersonArrivalEvent.class::cast).filter(e -> e.getLegMode().equals(TransportMode.drt))
				.map(e -> e.getPersonId().toString()).sorted().collect(Collectors.toList());
		assertThat(drtArrivals).containsExactly("mandatoryStops", "optionalStop");
		return events;
	}

	/** Nodes 0..11 on a line, 500 m apart, links in both directions, 10 m/s (50 s per link). */
	private static void createNetwork(Network network) {
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= 11; i++) {
			// coordinates in EPSG:25832 near Kelheim, as the zone systems of the Kelheim config are H3 based
			nodes.add(NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(710000 + i * 500, 5420000)));
		}
		for (int i = 0; i < 11; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i + "_" + (i + 1)), nodes.get(i), nodes.get(i + 1),
					500, 10, 1000, 1);
			NetworkUtils.createAndAddLink(network, Id.createLinkId((i + 1) + "_" + i), nodes.get(i + 1), nodes.get(i),
					500, 10, 1000, 1);
		}
	}

	private static TransitSchedule createTransitSchedule(Scenario scenario) {
		TransitSchedule schedule = scenario.getTransitSchedule();
		TransitScheduleFactory f = schedule.getFactory();

		TransitStopFacility s1 = stop(schedule, "S1", "1_2", scenario.getNetwork());
		stop(schedule, "O1", "4_5", scenario.getNetwork()); // optional stop, not on the route
		TransitStopFacility s2 = stop(schedule, "S2", "5_6", scenario.getNetwork());
		TransitStopFacility s3 = stop(schedule, "S3", "8_9", scenario.getNetwork());

		List<TransitRouteStop> routeStops = List.of(
				f.createTransitRouteStop(s1, 0, 0),
				f.createTransitRouteStop(s2, OFFSET_S2, OFFSET_S2),
				f.createTransitRouteStop(s3, OFFSET_S3, OFFSET_S3));
		// as in the Kelheim schedule of the ABMTrans 2026 runs. With awaitDepartureTime = true, the departure slack at a
		// mandatory stop is 0 (no slack compression in this version), so no optional stop could be inserted before it.
		routeStops.forEach(s -> s.setAwaitDepartureTime(false));

		List<Id<Link>> innerLinks = List.of("2_3", "3_4", "4_5", "5_6", "6_7", "7_8").stream()
				.map(Id::createLinkId).toList();
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class),
				RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("1_2"), innerLinks, Id.createLinkId("8_9")),
				routeStops, "flex");
		route.addDeparture(f.createDeparture(Id.create("d1", Departure.class), LINE_DEPARTURE));

		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private static TransitStopFacility stop(TransitSchedule schedule, String id, String linkId, Network network) {
		Link link = network.getLinks().get(Id.createLinkId(linkId));
		TransitStopFacility facility = schedule.getFactory()
				.createTransitStopFacility(Id.create(id, TransitStopFacility.class), link.getToNode().getCoord(), false);
		facility.setLinkId(link.getId());
		schedule.addStopFacility(facility);
		return facility;
	}

	private static void createPopulation(Population population, Network network) {
		// from the optional stop O1 to the last mandatory stop; the vehicle passes O1 about 2.5 min after departure
		addPerson(population, network, "optionalStop", "4_5", "8_9", OPTIONAL_STOP_DEPARTURE);
		// between mandatory stops S2 and S3
		addPerson(population, network, "mandatoryStops", "5_6", "8_9", MANDATORY_STOPS_DEPARTURE);
	}

	private static void addPerson(Population population, Network network, String id, String fromLink, String toLink,
			double departureTime) {
		PopulationFactory f = population.getFactory();
		Person person = f.createPerson(Id.createPersonId(id));
		Plan plan = f.createPlan();
		Activity origin = activityAtStop(f, network, "origin", fromLink);
		origin.setEndTime(departureTime);
		plan.addActivity(origin);
		plan.addLeg(f.createLeg(TransportMode.drt));
		plan.addActivity(activityAtStop(f, network, "destination", toLink));
		person.addPlan(plan);
		population.addPerson(person);
	}

	/** At the coordinate of the stop on the link, so that this stop is chosen for access/egress. */
	private static Activity activityAtStop(PopulationFactory f, Network network, String type, String linkId) {
		Link link = network.getLinks().get(Id.createLinkId(linkId));
		Activity activity = f.createActivityFromCoord(type, link.getToNode().getCoord());
		activity.setLinkId(link.getId());
		return activity;
	}

	private static FleetSpecification createFleet() {
		FleetSpecificationImpl fleet = new FleetSpecificationImpl();
		fleet.addVehicleSpecification(ImmutableDvrpVehicleSpecification.newBuilder()
				.id(Id.create("v1", DvrpVehicle.class))
				.startLinkId(Id.createLinkId("0_1"))
				.capacity(new PassengersAndWavLoadType().getLoad(10, 0))
				.serviceBeginTime(0)
				.serviceEndTime(30 * 3600)
				.build());
		return fleet;
	}
}

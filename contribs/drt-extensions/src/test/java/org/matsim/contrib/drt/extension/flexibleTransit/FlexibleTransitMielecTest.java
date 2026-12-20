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

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSetImpl;
import org.matsim.contrib.drt.prebooking.PrebookingParams;
import org.matsim.contrib.drt.prebooking.logic.ProbabilityBasedPrebookingLogic;
import org.matsim.contrib.dvrp.passenger.PassengerRequestSubmittedEvent;
import org.matsim.contrib.drt.prebooking.logic.AttributeBasedPrebookingLogic;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.DrtControlerCreator;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.passenger.PassengerRequestRejectedEvent;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.contrib.dvrp.run.DvrpModes;
import org.matsim.contrib.drt.routing.DrtRouteConstraintsCalculator;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vis.otfvis.OTFVisConfigGroup;

import com.google.inject.Key;

/**
 * Flexible transit on the Mielec example: one line with three mandatory stops and an on-demand stop in the segment between the
 * first two, run by the vehicles of the Mielec drt fleet; two prebooked passengers, one from the on-demand stop and one from the
 * second mandatory stop, both to the last one. Checks that the line service is scheduled, serves its mandatory stops in order
 * and no later than their latest departure, and that both passengers arrive. A short end-to-end check of the wiring, not of the
 * dispatching quality.
 */
class FlexibleTransitMielecTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private static final double LINE_DEPARTURE = 8 * 3600;
	private static final double OFFSET_S2 = 900;
	private static final double OFFSET_S3 = 1500;

	@Test
	void passengersAreServedByTheLineService(@TempDir Path inputDir) {
		MielecRun run = run(inputDir, Booking.PREBOOKED, LINE_DEPARTURE + 600);
		List<Event> events = run.events();
		Controler controller = run.controller();
		DrtWithExtensionsConfigGroup drtCfg = run.drtCfg();

		assertThat(events).filteredOn(PassengerRequestRejectedEvent.class::isInstance).isEmpty();
		assertThat(events).filteredOn(PersonStuckEvent.class::isInstance).isEmpty();
		assertThat(events).filteredOn(LineServiceScheduledEvent.class::isInstance).singleElement()
				.satisfies(e -> assertThat(((LineServiceScheduledEvent)e).getMode()).isEqualTo(drtCfg.getMode()));

		List<FixedStopArrivalEvent> arrivals = events.stream().filter(FixedStopArrivalEvent.class::isInstance)
				.map(FixedStopArrivalEvent.class::cast).toList();
		assertThat(arrivals).extracting(e -> e.getAttributes().get(FixedStopArrivalEvent.ATTRIBUTE_STOP))
				.containsExactly("S1", "S2", "S3");
		assertThat(arrivals.get(0).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE);
		assertThat(arrivals.get(1).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE + OFFSET_S2);
		assertThat(arrivals.get(2).getTime()).isLessThanOrEqualTo(LINE_DEPARTURE + OFFSET_S3);

		assertThat(events.stream().filter(PersonArrivalEvent.class::isInstance).map(PersonArrivalEvent.class::cast)
				.filter(e -> e.getLegMode().equals(TransportMode.drt)).map(e -> e.getPersonId().toString()))
				.containsExactlyInAnyOrder("fromOnDemandStop", "fromMandatoryStop");

		// outputs: one row per mandatory stop visit, with the schedule times and the passengers; one scheduled chain
		List<String> fixedStops = readLines(utils.getOutputDirectory() + "drt_fixed_stops.csv");
		assertThat(fixedStops.getFirst()).isEqualTo(FlexibleTransitOutputWriter.FIXED_STOPS_HEADER);
		assertThat(fixedStops.subList(1, fixedStops.size())).hasSize(3)
				.extracting(row -> row.split(";")[6] + ":" + row.split(";")[13] + "/" + row.split(";")[14])
				.containsExactly("S1:0/0", "S2:1/0", "S3:0/2");
		assertThat(fixedStops.get(3).split(";")[10]).isEqualTo(String.format(java.util.Locale.ROOT, "%.1f",
				LINE_DEPARTURE + OFFSET_S3));
		assertThat(readLines(utils.getOutputDirectory() + "drt_line_services.csv")).hasSize(2)
				.last().satisfies(row -> assertThat(row).contains(";scheduled;line;r;"));

		// the line schedule is read once and bound for the mode, not per iteration
		Key<TransitSchedule> lineSchedule = Key.get(TransitSchedule.class, DvrpModes.mode(drtCfg.getMode()));
		assertThat(controller.getInjector().getInstance(lineSchedule))
				.isSameAs(controller.getInjector().getInstance(lineSchedule));

		// no maximum ride duration by default
		assertThat(controller.getInjector().getInstance(
				Key.get(DrtRouteConstraintsCalculator.class, DvrpModes.mode(drtCfg.getMode()))))
				.isInstanceOf(UnlimitedRideDurationConstraintsCalculator.class);
	}

	private static List<String> readLines(String file) {
		try {
			return java.nio.file.Files.readAllLines(Path.of(file));
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** S1 (link 149) - on-demand O1 (279) - S2 (211) - S3 (193), westwards through Mielec. */
	/**
	 * Ad hoc booking: each passenger submits the request when leaving the activity, which is on the stop link (no walk, the
	 * request is submitted at the departure time). The line service is scheduled before, at its lead time.
	 */
	@Test
	void adHocRequestsAreServedByTheLineService(@TempDir Path inputDir) {
		assertBothServed(run(inputDir, Booking.AD_HOC, LINE_DEPARTURE + 60).events());
	}

	/** Prebooked and ad hoc requests in one run: the passenger at the on-demand stop prebooks, the other books ad hoc. */
	@Test
	void prebookedAndAdHocRequestsInOneRun(@TempDir Path inputDir) {
		List<Event> events = run(inputDir, Booking.MIXED, LINE_DEPARTURE + 60).events();
		assertBothServed(events);
		assertThat(events).filteredOn(PassengerRequestSubmittedEvent.class::isInstance)
				.extracting(e -> ((PassengerRequestSubmittedEvent)e).getPersonIds().getFirst().toString() + "@" + e.getTime())
				.containsExactlyInAnyOrder("fromOnDemandStop@" + (LINE_DEPARTURE + 120 - 1800),
						"fromMandatoryStop@" + (LINE_DEPARTURE + 60));
	}

	/**
	 * Without awaitDeparture the vehicle may leave a mandatory stop before its timetable time (passengers book, see
	 * {@link FlexibleTransitParams}). An ad hoc request made after the vehicle has passed finds no insertion into that departure;
	 * the line here has no later one, so it is rejected.
	 */
	@Test
	void adHocRequestAfterTheVehiclePassed_findsNoInsertion(@TempDir Path inputDir) {
		List<Event> events = run(inputDir, Booking.AD_HOC, LINE_DEPARTURE + 600).events();
		assertThat(events).filteredOn(PassengerRequestRejectedEvent.class::isInstance)
				.extracting(e -> ((PassengerRequestRejectedEvent)e).getPersonIds().getFirst().toString())
				.containsExactly("fromMandatoryStop");
		// as any rejected immediate drt request, the passenger is aborted; the other one arrives
		assertThat(events).filteredOn(PersonStuckEvent.class::isInstance)
				.extracting(e -> ((PersonStuckEvent)e).getPersonId().toString()).containsExactly("fromMandatoryStop");
		assertThat(events.stream().filter(PersonArrivalEvent.class::isInstance).map(PersonArrivalEvent.class::cast)
				.filter(e -> e.getLegMode().equals(TransportMode.drt)).map(e -> e.getPersonId().toString()))
				.containsExactly("fromOnDemandStop");
	}

	private static void assertBothServed(List<Event> events) {
		assertThat(events).filteredOn(PassengerRequestRejectedEvent.class::isInstance).isEmpty();
		assertThat(events).filteredOn(PersonStuckEvent.class::isInstance).isEmpty();
		assertThat(events.stream().filter(PersonArrivalEvent.class::isInstance).map(PersonArrivalEvent.class::cast)
				.filter(e -> e.getLegMode().equals(TransportMode.drt)).map(e -> e.getPersonId().toString()))
				.containsExactlyInAnyOrder("fromOnDemandStop", "fromMandatoryStop");
	}

	/** PREBOOKED: all 1800 s ahead; AD_HOC: no prebooking; MIXED: prebooking on, only the on-demand stop passenger prebooks. */
	private enum Booking {PREBOOKED, AD_HOC, MIXED}

	private record MielecRun(List<Event> events, Controler controller, DrtWithExtensionsConfigGroup drtCfg) {
	}

	/** One line on Mielec with two passengers to its last stop; the one at mandatory stop S2 departs at the given time. */
	private MielecRun run(Path inputDir, Booking booking, double mandatoryStopDeparture) {
		Id.resetCaches();
		URL configUrl = IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("mielec"), "mielec_stop_based_drt_config.xml");
		Config config = ConfigUtils.loadConfig(configUrl, new MultiModeDrtConfigGroup(DrtWithExtensionsConfigGroup::new),
				new DvrpConfigGroup(), new OTFVisConfigGroup());
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setLastIteration(0);
		config.controller().setWriteEventsInterval(0);
		config.controller().setDumpDataAtEnd(false);
		config.plans().setInputFile(null);

		DrtWithExtensionsConfigGroup drtCfg = (DrtWithExtensionsConfigGroup)DrtConfigGroup.getSingleModeDrtConfig(config);
		if (booking != Booking.AD_HOC) {
			drtCfg.addParameterSet(new PrebookingParams());
		}
		DrtOptimizationConstraintsSetImpl constraints = drtCfg.addOrGetDrtOptimizationConstraintsParams()
				.addOrGetDefaultDrtOptimizationConstraintsSet();
		constraints.setMaxWaitTime(1200);
		// no travel time limit from the direct ride: the line has detours by design
		constraints.setMaxTravelTimeAlpha(1000);
		constraints.setMaxTravelTimeBeta(100_000);

		Scenario scenario = DrtControlerCreator.createScenarioWithDrtRouteFactory(config);
		ScenarioUtils.loadScenario(scenario);
		String scheduleFile = inputDir.resolve("line-schedule.xml").toString();
		new TransitScheduleWriter(createLineSchedule(scenario)).writeFile(scheduleFile);
		drtCfg.setTransitStopFile(scheduleFile);
		drtCfg.addParameterSet(new FlexibleTransitParams()
				.setStopFlexibility(StopFlexibility.segments).setRequiredCapacity("1"));
		drtCfg.setStopCompression(true); // required by flexible transit
		addPerson(scenario, "fromOnDemandStop", "279", "193", LINE_DEPARTURE + 120);
		addPerson(scenario, "fromMandatoryStop", "211", "193", mandatoryStopDeparture);
		if (booking == Booking.MIXED) {
			Activity origin = (Activity)scenario.getPopulation().getPersons().get(Id.createPersonId("fromOnDemandStop"))
					.getSelectedPlan().getPlanElements().getFirst();
			AttributeBasedPrebookingLogic.setSubmissionTime(drtCfg.getMode(), origin, LINE_DEPARTURE + 120 - 1800);
		}

		Controler controller = DrtControlerCreator.createControler(config, scenario, false);
		switch (booking) {
			case PREBOOKED -> ProbabilityBasedPrebookingLogic.install(controller, drtCfg, 1, 1800);
			case MIXED -> controller.addOverridingQSimModule(AttributeBasedPrebookingLogic.createModule(drtCfg));
			case AD_HOC -> { }
		}
		FlexibleTransit.install(controller, drtCfg);

		List<Event> events = new ArrayList<>();
		controller.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance((BasicEventHandler)events::add);
			}
		});
		controller.run();
		return new MielecRun(events, controller, drtCfg);
	}

	private static TransitSchedule createLineSchedule(Scenario scenario) {
		TransitSchedule schedule = scenario.getTransitSchedule();
		TransitScheduleFactory f = schedule.getFactory();
		TransitStopFacility s1 = stop(scenario, "S1", "149");
		TransitStopFacility o1 = stop(scenario, "O1", "279");
		TransitStopFacility s2 = stop(scenario, "S2", "211");
		TransitStopFacility s3 = stop(scenario, "S3", "193");

		List<TransitRouteStop> stops = List.of(
				f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build(),
				f.createTransitRouteStopBuilder(o1).onDemand(true).build(),
				f.createTransitRouteStopBuilder(s2).arrivalOffset(OFFSET_S2).departureOffset(OFFSET_S2).latestDepartureOffset(OFFSET_S2).build(),
				f.createTransitRouteStopBuilder(s3).arrivalOffset(OFFSET_S3).departureOffset(OFFSET_S3).latestDepartureOffset(OFFSET_S3).build());
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, stops, "flex");
		route.addDeparture(f.createDeparture(Id.create("d1", Departure.class), LINE_DEPARTURE));
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private static TransitStopFacility stop(Scenario scenario, String id, String linkId) {
		Link link = scenario.getNetwork().getLinks().get(Id.createLinkId(linkId));
		TransitStopFacility facility = scenario.getTransitSchedule().getFactory()
				.createTransitStopFacility(Id.create(id, TransitStopFacility.class), link.getToNode().getCoord(), false);
		facility.setLinkId(link.getId());
		scenario.getTransitSchedule().addStopFacility(facility);
		return facility;
	}

	private static void addPerson(Scenario scenario, String id, String fromLink, String toLink, double departureTime) {
		PopulationFactory f = scenario.getPopulation().getFactory();
		Person person = f.createPerson(Id.createPersonId(id));
		Plan plan = f.createPlan();
		Activity origin = activityAt(scenario, f, "dummy", fromLink);
		origin.setEndTime(departureTime);
		plan.addActivity(origin);
		plan.addLeg(f.createLeg(TransportMode.drt));
		plan.addActivity(activityAt(scenario, f, "dummy", toLink));
		person.addPlan(plan);
		scenario.getPopulation().addPerson(person);
	}

	private static Activity activityAt(Scenario scenario, PopulationFactory f, String type, String linkId) {
		Link link = scenario.getNetwork().getLinks().get(Id.createLinkId(linkId));
		Activity activity = f.createActivityFromCoord(type, link.getToNode().getCoord());
		activity.setLinkId(link.getId());
		return activity;
	}
}

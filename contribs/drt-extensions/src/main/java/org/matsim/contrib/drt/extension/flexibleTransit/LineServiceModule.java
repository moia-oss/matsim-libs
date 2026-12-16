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

import com.google.inject.Singleton;
import org.matsim.api.core.v01.Scenario;
import org.matsim.contrib.drt.optimizer.StopWaypointFactory;
import org.matsim.contrib.drt.optimizer.StopWaypointFactoryImpl;
import org.matsim.contrib.drt.prebooking.PrebookingParams;
import org.matsim.contrib.drt.optimizer.constraints.ConstraintSetChooser;
import org.matsim.contrib.drt.routing.DefaultDrtRouteConstraintsCalculator;
import org.matsim.contrib.drt.routing.DrtRouteConstraintsCalculator;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.stops.PassengerStopDurationProvider;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeModule;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;

import java.net.URL;

/**
 * Controller-level bindings of a flexible transit mode: reads the lines from the transitStopFile once (the stop network of
 * stopbased drt comes from the same file), builds the waypoint factory for mandatory stops, and writes the flexible transit
 * outputs.
 */
class LineServiceModule extends AbstractDvrpModeModule {
	private final DrtConfigGroup drtCfg;
	private final FlexibleTransitParams flexParams;

	public LineServiceModule(DrtConfigGroup drtCfg, FlexibleTransitParams flexParams) {
		super(drtCfg.getMode());
		this.drtCfg = drtCfg;
		this.flexParams = flexParams;
	}

	/** Reads a transit schedule file; the line schedule is read once per run and bound for the mode (as {@link TransitSchedule}). */
	static TransitSchedule readSchedule(Config config, String scheduleFile) {
		URL url = ConfigGroup.getInputFileURL(config.getContext(), scheduleFile);
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new TransitScheduleReader(scenario).readURL(url);
		return scenario.getTransitSchedule();
	}

	@Override
	public void install() {
		bindModal(TransitSchedule.class).toProvider(modalProvider(
				getter -> readSchedule(getConfig(), drtCfg.getTransitStopFile()))).asEagerSingleton();

		boolean scheduleWaitBeforeDrive = drtCfg.getPrebookingParams().map(PrebookingParams::isScheduleWaitBeforeDrive).orElse(false);
		bindModal(StopWaypointFactory.class).toProvider(modalProvider(getter ->
		{
			StopWaypointFactoryImpl stopWaypointFactory = new StopWaypointFactoryImpl(getter.getModal(DvrpLoadType.class), scheduleWaitBeforeDrive);
			return new FixedStopWaypointFactory(stopWaypointFactory, getter.getModal(DvrpLoadType.class),
					flexParams.isLimitTravelTime());
		}));

		// the stop network is the one of stopbased drt: the stops of the same transitStopFile

		bindModal(FlexibleTransitOutputWriter.class).toProvider(modalProvider(getter -> new FlexibleTransitOutputWriter(getMode(),
				getter.getModal(TransitSchedule.class), getter.get(OutputDirectoryHierarchy.class)))).asEagerSingleton();
		addEventHandlerBinding().to(modalKey(FlexibleTransitOutputWriter.class));
		addControlerListenerBinding().to(modalKey(FlexibleTransitOutputWriter.class));

		LineServiceCancellationCounter cancellations = new LineServiceCancellationCounter(getMode());
		addEventHandlerBinding().toInstance(cancellations);
		addControlerListenerBinding().toInstance(cancellations);

		// as for drt (incl. minimum stop duration), but mandatory stops without passengers follow the schedule
		bindModal(StopTimeCalculator.class).toProvider(modalProvider(getter -> FlexibleTransitStopTimeCalculator.of(drtCfg,
				getter.getModal(PassengerStopDurationProvider.class)))).in(Singleton.class);

		// without travel time limits also no maximum ride duration (the insertion ignores the maximum travel time itself, see
		// FixedStopWaypointFactory; drt keeps that one as the travel time of the route)
		if (!flexParams.isLimitTravelTime()) {
			bindModal(DrtRouteConstraintsCalculator.class).toProvider(modalProvider(getter -> new UnlimitedRideDurationConstraintsCalculator(
					new DefaultDrtRouteConstraintsCalculator(drtCfg, getter.getModal(ConstraintSetChooser.class))))).in(Singleton.class);
		}
	}
}

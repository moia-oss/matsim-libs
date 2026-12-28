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

import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.LineServiceInsertionTimeCalculator;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.SelectVehicleWithLeastInsertionCosts;
import org.matsim.contrib.drt.optimizer.*;
import org.matsim.contrib.drt.optimizer.insertion.CostCalculationStrategy;
import org.matsim.contrib.drt.optimizer.insertion.DefaultInsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.RequestFleetFilter;
import org.matsim.contrib.drt.prebooking.PrebookingActionCreator;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.stops.PassengerStopDurationProvider;
import org.matsim.contrib.drt.vrpagent.DrtActionCreator;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.router.TimeAsTravelDisutility;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeQSimModule;
import org.matsim.contrib.dvrp.schedule.ScheduleTimingUpdater;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.dvrp.schedule.DriveTaskUpdater;
import org.matsim.contrib.dvrp.schedule.ScheduleTimingUpdaterImpl;
import org.matsim.contrib.drt.schedule.DrtScheduleTimingUpdater;
import org.matsim.contrib.dvrp.vrpagent.VrpAgentLogic;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.framework.MobsimTimer;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.pt.transitSchedule.api.TransitSchedule;


/**
 * QSim bindings of a flexible transit mode: the {@link LineServiceManager} that places line services on vehicles, the optimizer
 * that triggers it, and the replacements of drt components (insertion cost, segment and fleet filters, stop times, schedule
 * timing) that keep requests within the line's timetable.
 */
class LineServiceQSimModule extends AbstractDvrpModeQSimModule {

	private final DrtConfigGroup drtCfg;
	private final FlexibleTransitParams flexParams;
	/** @param flexParams the flexible transit parameters of the mode */
	LineServiceQSimModule(DrtConfigGroup drtCfg, FlexibleTransitParams flexParams) {
		super(drtCfg.getMode());
		this.drtCfg = drtCfg;
		this.flexParams = flexParams;
	}

	@Override
	protected void configureQSim() {

		// which vehicle runs a line service chain; bind another strategy for the mode to replace it
		bindModal(FlexibleTransitVehicleSelectionStrategy.class).toProvider(modalProvider(getter -> {
			TravelTime travelTime = getter.getModal(TravelTime.class);
			Network network = getter.getModal(Network.class);
			LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
					new TimeAsTravelDisutility(travelTime), travelTime);
			return new SelectVehicleWithLeastInsertionCosts(new LineServiceInsertionTimeCalculator(router, travelTime, network),
					network, flexParams.getRequiredCapacity(getter.getModal(DvrpLoadType.class)));
		})).asEagerSingleton();

		bindModal(LineServiceManager.class).toProvider(modalProvider(getter -> {

			TravelTime travelTime = getter.getModal(TravelTime.class);
			Network network = getter.getModal(Network.class);

			LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
					new TimeAsTravelDisutility(travelTime), travelTime);

			return new LineServiceManager(getter.getModal(TransitSchedule.class),
					getter.getModal(FlexibleTransitVehicleSelectionStrategy.class),
					getter.getModal(Network.class),
					getter.getModal(TravelTime.class),
					router,
					getter.getModal(QsimScopeForkJoinPool.class).getPool(),
					getter.getModal(VehicleEntry.EntryFactory.class),
					getter.getModal(Fleet.class),
					getter.get(EventsManager.class),
					getter.getModal(DrtTaskFactory.class),
					flexParams.getLineServiceLeadTime(),
					drtCfg.getStopDuration(),
					flexParams.getChainPlanningHorizon(),
					getMode()
					);
				})
		).asEagerSingleton();

		// the drt optimizer as bound by drt, extended by the line service dispatch
		addModalComponent(DrtOptimizer.class, modalProvider(
				getter -> new LineServiceDrtOptimizer(getter.getModal(DefaultDrtOptimizer.class),
						getter.getModal(LineServiceManager.class))));

		bindModal(SegmentFilter.class).toProvider(modalProvider(
				getter -> new SegmentFilter(flexParams.getStopFlexibility(), getter.getModal(TransitSchedule.class))))
				.asEagerSingleton();

		bindModal(InsertionCostCalculator.class).toProvider(modalProvider(
				getter -> new LineServiceInsertionCostCalculator(getter.getModal(LineServiceManager.class),
						new DefaultInsertionCostCalculator(getter.getModal(CostCalculationStrategy.class),
								drtCfg.addOrGetDrtOptimizationConstraintsParams().addOrGetDefaultDrtOptimizationConstraintsSet()),
						getter.getModal(SegmentFilter.class))
						// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
						.withShortfallLimits(flexParams.isEnforceMaxWait(), flexParams.isLimitTravelTime())));

		// only vehicles with an active line service (and, with stopFlexibility=segments, a line serving the request)
		bindModal(RequestFleetFilter.class).toProvider(modalProvider(
				getter -> new LineServiceFleetFilter(getter.getModal(LineServiceManager.class),
						getter.getModal(SegmentFilter.class))));


		bindModal(VrpAgentLogic.DynActionCreator.class).toProvider(modalProvider(getter -> {
			// the action creator drt binds for the mode (with prebooking: the prebooking one)
			VrpAgentLogic.DynActionCreator delegate = drtCfg.getPrebookingParams().isPresent() ?
					getter.getModal(PrebookingActionCreator.class) : getter.getModal(DrtActionCreator.class);

			return new FixedStopActivityCreator(delegate, getter.get(EventsManager.class), getMode(),
					getter.getModal(LineServiceManager.class));

		}));

		bindModal(CostCalculationStrategy.class).toProvider(modalProvider(
				getter -> new LineServiceCostCalculationStrategy(getter.getModal(PassengerStopDurationProvider.class), flexParams.isEnforceMaxWait(),
						flexParams.isLimitTravelTime(), flexParams.getVehicleTimeLossWeight(),
						flexParams.getPassengerTimeWeight())));

		// as in drt, but mandatory stops take their earliest departure from the new begin time when shifted; the vehicle
		// entries use the same rule to tell how much of a waiting stop is slack
		bindModal(ScheduleTimingUpdater.StayTaskEndTimeCalculator.class).toProvider(modalProvider(
				getter -> new FlexibleTransitStayTaskEndTimeCalculator(getter.getModal(StopTimeCalculator.class)))).in(Singleton.class);

		bindModal(ScheduleTimingUpdater.class).toProvider(modalProvider(
				getter -> new DrtScheduleTimingUpdater(new ScheduleTimingUpdaterImpl(getter.get(MobsimTimer.class),
						getter.getModal(ScheduleTimingUpdater.StayTaskEndTimeCalculator.class),
						getter.getModal(DriveTaskUpdater.class)), getter.getModal(PassengerStopDurationProvider.class))))
				.asEagerSingleton();
	}
}

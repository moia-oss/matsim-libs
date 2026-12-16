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

import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.LineServiceInsertionTimeCalculator;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.SelectVehicleWithLeastInsertionCosts;
import org.matsim.contrib.drt.optimizer.*;
import org.matsim.contrib.drt.optimizer.depot.DepotFinder;
import org.matsim.contrib.drt.optimizer.insertion.CostCalculationStrategy;
import org.matsim.contrib.drt.optimizer.insertion.DefaultInsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.RequestFleetFilter;
import org.matsim.contrib.drt.optimizer.insertion.UnplannedRequestInserter;
import org.matsim.contrib.drt.optimizer.rebalancing.RebalancingStrategy;
import org.matsim.contrib.drt.prebooking.PrebookingActionCreator;
import org.matsim.contrib.drt.prebooking.PrebookingManager;
import org.matsim.contrib.drt.prebooking.abandon.AbandonVoter;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.drt.scheduler.EmptyVehicleRelocator;
import org.matsim.contrib.drt.stops.PassengerStopDurationProvider;
import org.matsim.contrib.drt.vrpagent.DrtActionCreator;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.passenger.PassengerEngine;
import org.matsim.contrib.dvrp.passenger.PassengerHandler;
import org.matsim.contrib.dvrp.router.TimeAsTravelDisutility;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeQSimModule;
import org.matsim.contrib.dvrp.schedule.ScheduleInquiry;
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
	private final DvrpLoad requiredCapacity;

	/**
	 * @param flexParams       the flexible transit parameters of the mode
	 * @param requiredCapacity vehicle capacity needed to run a line service; a line service is only inserted into a vehicle
	 *                         schedule where no passenger is on board. Vehicle capacities can change over time.
	 */
	public LineServiceQSimModule(DrtConfigGroup drtCfg, FlexibleTransitParams flexParams, DvrpLoad requiredCapacity) {
		super(drtCfg.getMode());
		this.drtCfg = drtCfg;
		this.flexParams = flexParams;
		this.requiredCapacity = requiredCapacity;
	}

	@Override
	protected void configureQSim() {

		bindModal(LineServiceManager.class).toProvider(modalProvider(getter -> {

			TravelTime travelTime = getter.getModal(TravelTime.class);
			Network network = getter.getModal(Network.class);

			LeastCostPathCalculator router = new SpeedyALTFactory().createPathCalculator(network,
					new TimeAsTravelDisutility(travelTime), travelTime);

			FlexibleTransitVehicleSelectionStrategy insertionStrategy =
					new SelectVehicleWithLeastInsertionCosts(new LineServiceInsertionTimeCalculator(router, travelTime, network),
							network,
							this.requiredCapacity);

			return new LineServiceManager(getter.getModal(TransitSchedule.class),
					insertionStrategy,
					getter.getModal(Network.class),
					getter.getModal(TravelTime.class),
					router,
					getter.getModal(QsimScopeForkJoinPool.class).getPool(),
					getter.getModal(VehicleEntry.EntryFactory.class),
					getter.getModal(Fleet.class),
					getter.get(EventsManager.class),
					getter.getModal(DrtTaskFactory.class),
					flexParams.getLineServiceLeadTime(),
					getMode()
					);
				})
		).asEagerSingleton();

		addModalComponent(DrtOptimizer.class, modalProvider(
				getter -> {
					return new LineServiceDrtOptimizer(
							new DefaultDrtOptimizer(
									getter.getModal(QsimScopeForkJoinPool.class),
									drtCfg,
									getter.getModal(Fleet.class),
									getter.get(MobsimTimer.class),
									getter.getModal(DepotFinder.class),
									getter.getModal(RebalancingStrategy.class),
									getter.getModal(ScheduleInquiry.class),
									getter.getModal(ScheduleTimingUpdater.class),
									getter.getModal(EmptyVehicleRelocator.class),
									getter.getModal(UnplannedRequestInserter.class),
									getter.getModal(DrtRequestInsertionRetryQueue.class)),
							getter.getModal(LineServiceManager.class));
				}));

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
			VrpAgentLogic.DynActionCreator delegate = getter.getModal(DrtActionCreator.class);

			if (drtCfg.getPrebookingParams().isPresent()) {
				DvrpLoadType loadType = getter.getModal(DvrpLoadType.class);
				PassengerStopDurationProvider stopDurationProvider = getter.getModal(PassengerStopDurationProvider.class);
				PassengerHandler passengerHandler = (PassengerEngine) getter.getModal(PassengerHandler.class);
				AbandonVoter abandonVoter = getter.getModal(AbandonVoter.class);
				PrebookingManager prebookingManager = getter.getModal(PrebookingManager.class);
				delegate = new PrebookingActionCreator(passengerHandler, delegate, stopDurationProvider, prebookingManager,
						abandonVoter, loadType);
			}

			return new FixedStopActivityCreator(delegate, getter.get(EventsManager.class), getMode(),
					getter.getModal(LineServiceManager.class));

		}));

		bindModal(CostCalculationStrategy.class).toProvider(modalProvider(
				getter -> new LineServiceCostCalculationStrategy(getter.getModal(PassengerStopDurationProvider.class), flexParams.isEnforceMaxWait(),
						flexParams.isLimitTravelTime())));

		// as in drt, but mandatory stops take their earliest departure from the new begin time when shifted
		bindModal(ScheduleTimingUpdater.class).toProvider(modalProvider(
				getter -> new DrtScheduleTimingUpdater(new ScheduleTimingUpdaterImpl(getter.get(MobsimTimer.class),
						new FlexibleTransitStayTaskEndTimeCalculator(getter.getModal(StopTimeCalculator.class)),
						getter.getModal(DriveTaskUpdater.class)), getter.getModal(PassengerStopDurationProvider.class))))
				.asEagerSingleton();




	}
}

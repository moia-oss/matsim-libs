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

import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.stops.DefaultStopTimeCalculator;
import org.matsim.contrib.drt.stops.MinimumStopDurationAdapter;
import org.matsim.contrib.drt.stops.PassengerStopDurationProvider;
import org.matsim.contrib.drt.stops.PrebookingStopTimeCalculator;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;

/**
 * Stop times of a flexible line. A stop at which passengers board or alight takes as long as a drt stop, including the
 * drt stop duration as minimum. A mandatory stop without passengers takes no time of its own: how long the vehicle stays
 * there follows from the schedule ({@link FixedStopTask#calcEarliestDepartureTime()}, i.e. minimum stop duration and
 * departure time of the route stop).
 */
final class FlexibleTransitStopTimeCalculator implements StopTimeCalculator {

	private final StopTimeCalculator delegate;

	FlexibleTransitStopTimeCalculator(StopTimeCalculator delegate) {
		this.delegate = delegate;
	}

	/** The stop times of a drt mode with the given config, as {@code DrtModeModule} binds them. */
	static FlexibleTransitStopTimeCalculator of(DrtConfigGroup drtCfg, PassengerStopDurationProvider provider) {
		StopTimeCalculator drt = drtCfg.getPrebookingParams().isPresent() ?
				new MinimumStopDurationAdapter(new PrebookingStopTimeCalculator(provider), drtCfg.getStopDuration()) :
				new DefaultStopTimeCalculator(drtCfg.getStopDuration());
		return new FlexibleTransitStopTimeCalculator(drt);
	}

	@Override
	public Pickup initEndTimeForPickup(DvrpVehicle vehicle, double beginTime, DrtRequest request) {
		return delegate.initEndTimeForPickup(vehicle, beginTime, request);
	}

	@Override
	public Pickup updateEndTimeForPickup(DvrpVehicle vehicle, DrtStopTask stop, double insertionTime, DrtRequest request) {
		return delegate.updateEndTimeForPickup(vehicle, stop, insertionTime, request);
	}

	@Override
	public Dropoff initEndTimeForDropoff(DvrpVehicle vehicle, double beginTime, DrtRequest request) {
		return delegate.initEndTimeForDropoff(vehicle, beginTime, request);
	}

	@Override
	public Dropoff updateEndTimeForDropoff(DvrpVehicle vehicle, DrtStopTask stop, double insertionTime, DrtRequest request) {
		return delegate.updateEndTimeForDropoff(vehicle, stop, insertionTime, request);
	}

	@Override
	public double shiftEndTime(DvrpVehicle vehicle, DrtStopTask stop, double beginTime) {
		if (stop instanceof FixedStopTask && stop.getPickupRequests().isEmpty() && stop.getDropoffRequests().isEmpty()) {
			return beginTime;
		}
		return delegate.shiftEndTime(vehicle, stop, beginTime);
	}
}

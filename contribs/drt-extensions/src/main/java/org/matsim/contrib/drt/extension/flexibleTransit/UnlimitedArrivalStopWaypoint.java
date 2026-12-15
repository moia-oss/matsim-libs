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

import java.util.Optional;

import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.load.DvrpLoad;

/**
 * A stop waypoint without a latest arrival, for stops off the schedule if passengers have no maximum travel time
 * ({@link FlexibleTransitParams#isLimitTravelTime()}). The next mandatory stop still bounds the arrival.
 */
final class UnlimitedArrivalStopWaypoint implements StopWaypoint {

	private final StopWaypoint delegate;

	UnlimitedArrivalStopWaypoint(StopWaypoint delegate) {
		this.delegate = delegate;
	}

	@Override
	public double getLatestArrivalTime() {
		return Double.POSITIVE_INFINITY;
	}

	@Override
	public double getLatestDepartureTime() {
		return delegate.getLatestDepartureTime();
	}

	@Override
	public double getEarliestArrivalTime() {
		return delegate.getEarliestArrivalTime();
	}

	@Override
	public DrtStopTask getTask() {
		return delegate.getTask();
	}

	@Override
	public DvrpLoad getOccupancyChange() {
		return delegate.getOccupancyChange();
	}

	@Override
	public Optional<DvrpLoad> getChangedCapacity() {
		return delegate.getChangedCapacity();
	}

	@Override
	public boolean scheduleWaitBeforeDrive() {
		return delegate.scheduleWaitBeforeDrive();
	}

	@Override
	public Link getLink() {
		return delegate.getLink();
	}

	@Override
	public double getArrivalTime() {
		return delegate.getArrivalTime();
	}

	@Override
	public double getDepartureTime() {
		return delegate.getDepartureTime();
	}

	@Override
	public DvrpLoad getOutgoingOccupancy() {
		return delegate.getOutgoingOccupancy();
	}
}

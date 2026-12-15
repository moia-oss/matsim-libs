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

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.drt.routing.DrtRouteConstraintsCalculator;
import org.matsim.utils.objectattributes.attributable.Attributes;

/**
 * The route constraints of the delegate without a maximum ride duration (in-vehicle time), used unless
 * {@link FlexibleTransitParams#isLimitTravelTime()} is set. Unlike the maximum travel time, which drt also takes as the travel
 * time of the route in the plan, the ride duration only bounds the insertion, so it can be removed here.
 */
final class UnlimitedRideDurationConstraintsCalculator implements DrtRouteConstraintsCalculator {

	private final DrtRouteConstraintsCalculator delegate;

	UnlimitedRideDurationConstraintsCalculator(DrtRouteConstraintsCalculator delegate) {
		this.delegate = delegate;
	}

	@Override
	public DrtRouteConstraints calculateRouteConstraints(double departureTime, Link accessActLink, Link egressActLink,
			Person person, Attributes tripAttributes, double unsharedRideTime, double unsharedDistance) {
		DrtRouteConstraints c = delegate.calculateRouteConstraints(departureTime, accessActLink, egressActLink, person,
				tripAttributes, unsharedRideTime, unsharedDistance);
		return new DrtRouteConstraints(c.maxTravelDuration(), Double.POSITIVE_INFINITY, c.maxWaitDuration(), c.maxPickupDelay(),
				c.lateDiversionThreshold(), c.allowRejection());
	}
}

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

import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.pt.transitSchedule.api.TransitSchedule;

import java.util.Queue;

/**
 * Insertion costs of a flexible transit mode: infeasible for vehicles without an active line service (no mixed operation with
 * ordinary drt) and for insertions the {@link SegmentFilter} refuses; otherwise the costs of the delegate.
 */
public class LineServiceInsertionCostCalculator implements InsertionCostCalculator {

	private final LineServiceManager lineServiceManager;
	private final InsertionCostCalculator delegate;
	private final SegmentFilter segmentFilter;

	public LineServiceInsertionCostCalculator(LineServiceManager lineServiceManager, InsertionCostCalculator delegate,
											  FlexibleTransitParams.StopFlexibility stopFlexibility, TransitSchedule lineSchedule) {
		this(lineServiceManager, delegate, new SegmentFilter(stopFlexibility, lineSchedule));
	}

	LineServiceInsertionCostCalculator(LineServiceManager lineServiceManager, InsertionCostCalculator delegate,
									   SegmentFilter segmentFilter) {
		this.lineServiceManager = lineServiceManager;
		this.delegate = delegate;
		this.segmentFilter = segmentFilter;
	}

	@Override
	public double calculate(DrtRequest drtRequest, InsertionGenerator.Insertion insertion,
							InsertionDetourTimeCalculator.DetourTimeInfo detourTimeInfo) {
		Queue<LineService> services = lineServiceManager.getActiveLineServiceVehicles().get(insertion.vehicleEntry.vehicle.getId());
		if (services == null) {
			// a flexible transit mode serves line requests only, no mixed operation with ordinary drt
			return INFEASIBLE_SOLUTION_COST;
		}
		if (!segmentFilter.allows(drtRequest, insertion, services.peek())) {
			return INFEASIBLE_SOLUTION_COST;
		}
		return delegate.calculate(drtRequest, insertion, detourTimeInfo);
	}
}

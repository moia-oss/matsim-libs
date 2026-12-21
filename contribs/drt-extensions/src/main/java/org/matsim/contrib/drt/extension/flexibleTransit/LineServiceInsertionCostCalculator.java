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

import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.pt.transitSchedule.api.TransitSchedule;

import java.util.Queue;

/**
 * Insertion costs of a flexible transit mode: infeasible for vehicles without an active line service (no mixed operation with
 * ordinary drt), for dropoffs behind the last planned stop of a chain planned in part, and for insertions the
 * {@link SegmentFilter} refuses; otherwise the costs of the delegate.
 */
class LineServiceInsertionCostCalculator implements InsertionCostCalculator {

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
			InsertionDiagnostics.record(drtRequest, InsertionDiagnostics.Reason.VEHICLE_NOT_ACTIVE); // TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
			return INFEASIBLE_SOLUTION_COST;
		}
		if (afterPlannedStops(drtRequest, insertion)) {
			return INFEASIBLE_SOLUTION_COST;
		}
		// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
		// (was: if (!segmentFilter.allows(...)) return INFEASIBLE_SOLUTION_COST; return delegate.calculate(...);)
		InsertionDiagnostics.dump(drtRequest, insertion.vehicleEntry, services.peek());
		InsertionDiagnostics.Reason refusal = segmentFilter.refusal(drtRequest, insertion, services.peek());
		if (refusal != null) {
			InsertionDiagnostics.record(drtRequest, refusal);
			return INFEASIBLE_SOLUTION_COST;
		}
		return delegateCost(drtRequest, insertion, detourTimeInfo);
	}

	// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
	private Boolean shortfallEnforceMaxWait;
	private Boolean shortfallLimitTravelTime;

	// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
	/** The passenger limits that {@link LineServiceCostCalculationStrategy} checks, for {@link InsertionShortfall}. */
	LineServiceInsertionCostCalculator withShortfallLimits(boolean enforceMaxWait, boolean limitTravelTime) {
		this.shortfallEnforceMaxWait = enforceMaxWait;
		this.shortfallLimitTravelTime = limitTravelTime;
		return this;
	}

	// TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood
	/** The delegate's insertion cost; when it is infeasible, also by how much the insertion misses its time checks. */
	private double delegateCost(DrtRequest drtRequest, InsertionGenerator.Insertion insertion,
								InsertionDetourTimeCalculator.DetourTimeInfo detourTimeInfo) {
		double cost = delegate.calculate(drtRequest, insertion, detourTimeInfo);
		if (cost == INFEASIBLE_SOLUTION_COST && InsertionDiagnostics.shortfallEnabled()) {
			if (shortfallEnforceMaxWait == null) {
				throw new IllegalStateException("Property " + InsertionDiagnostics.SHORTFALL_PROPERTY
					+ " is set, but the passenger limits are not (withShortfallLimits)");
			}
			InsertionDiagnostics.recordShortfall(drtRequest, InsertionShortfall.of(drtRequest, insertion, detourTimeInfo,
				shortfallEnforceMaxWait, shortfallLimitTravelTime));
		}
		InsertionDiagnostics.record(drtRequest, cost == INFEASIBLE_SOLUTION_COST
			? InsertionDiagnostics.Reason.DELEGATE_INFEASIBLE : InsertionDiagnostics.Reason.FEASIBLE);
		return cost;
	}

	/**
	 * A vehicle whose chain is planned in part ends its plan at a marker, the first stop of a service not yet planned. A dropoff
	 * behind it would lie where the rest of that service is built later, so it is refused; a dropoff at the marker itself is
	 * fine.
	 */
	private boolean afterPlannedStops(DrtRequest drtRequest, InsertionGenerator.Insertion insertion) {
		VehicleEntry entry = insertion.vehicleEntry;
		if (insertion.dropoff.index < entry.stops.size()
				|| !lineServiceManager.hasPendingServices(entry.vehicle.getId())) {
			return false;
		}
		return entry.stops.isEmpty() || entry.stops.getLast().getTask().getLink() != drtRequest.getToLink();
	}
}

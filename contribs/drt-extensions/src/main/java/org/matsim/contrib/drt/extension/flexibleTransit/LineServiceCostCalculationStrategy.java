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

import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.CostCalculationStrategy;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator;
import org.matsim.contrib.drt.optimizer.insertion.RequestVariant;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.stops.PassengerStopDurationProvider;

/**
 * Insertion cost of a request for a flexible transit mode: waiting and arrival of the new request, counted from its departure at
 * the door (so that walks to and from its stops count for all its stop variants alike), plus the added delay of the
 * already accepted pickups behind the insertion point. Rejects insertions where boarding at a mandatory stop would end after
 * its latest departure (the vehicle waits for the passenger), where the pickup is later than the latest start time (only with
 * {@code enforceMaxWait}) or where the arrival or the ride duration exceeds the request's limits (only with
 * {@link FlexibleTransitParams#isLimitTravelTime()}).
 */
class LineServiceCostCalculationStrategy implements CostCalculationStrategy {

	private final PassengerStopDurationProvider stopDurationProvider;
	private final boolean enforceMaxWait;
	private final boolean limitTravelTime;

	public LineServiceCostCalculationStrategy(PassengerStopDurationProvider stopDurationProvider, boolean enforceMaxWait,
											  boolean limitTravelTime) {
		this.stopDurationProvider = stopDurationProvider;
		this.enforceMaxWait = enforceMaxWait;
		this.limitTravelTime = limitTravelTime;
	}

	@Override
	public double calcCost(DrtRequest request, InsertionGenerator.Insertion insertion,
						   InsertionDetourTimeCalculator.DetourTimeInfo detourTimeInfo) {

		// boarding into a planned mandatory stop must end by its latest departure: the vehicle leaves only once the passenger
		// is on board, so a later end would make the line leave late (the stop's own latest departure is not part of the slack)
		FixedStopTask boardingStop = mandatoryStopOfPickup(insertion);
		if (boardingStop != null && detourTimeInfo.pickupDetourInfo.vehicleDepartureTime > boardingStop.getRouteDepartureTime()
				+ ScheduleTimes.latestDepartureOffset(boardingStop.getStop())) {
			return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
		}

		double cost = 0;

		// wait and arrival of the new request, both counted from its departure at the door, the same for all its stop
		// variants (the variant's earliest start is that departure plus the walk to its pickup stop): a farther stop must
		// not look cheaper because the passenger reaches it later; the walks are part of the trip
		RequestVariant variant = insertion.getVariant();
		double departureAtDoor = request.getEarliestStartTime() - variant.accessWalkDuration();
		cost += detourTimeInfo.pickupDetourInfo.requestPickupTime - departureAtDoor;
		cost += detourTimeInfo.dropoffDetourInfo.requestDropoffTime + variant.egressWalkDuration() - departureAtDoor;


		if (detourTimeInfo.pickupDetourInfo.requestPickupTime > request.getLatestStartTime() && enforceMaxWait) {
			//no extra time is lost => do not check if the current slack time is long enough (can be even negative)
			return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
		}

		// as in drt, see FlexibleTransitParams#isLimitTravelTime()
		if (limitTravelTime && (detourTimeInfo.dropoffDetourInfo.requestDropoffTime > request.getLatestArrivalTime()
				|| detourTimeInfo.dropoffDetourInfo.requestDropoffTime - detourTimeInfo.pickupDetourInfo.requestPickupTime
				> request.getConstraints().maxRideDuration())) {
			return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
		}

		cost += detourTimeInfo.getTotalTimeLoss();


		int pickupIdx = insertion.pickup.index;
		int dropoffIdx = insertion.dropoff.index;

		VehicleEntry vehicleEntry = insertion.vehicleEntry;

		// relative cost change of existing requests
		for (int s = pickupIdx; s < vehicleEntry.stops.size(); s++) {
			StopWaypoint stop = vehicleEntry.stops.get(s);
			for (AcceptedDrtRequest pus : stop.getTask().getPickupRequests().values()) {
				double stopDuration = stopDurationProvider.calcPickupDuration(vehicleEntry.vehicle, pus.getRequest());
				double currentLateness = (stop.getArrivalTime() + stopDuration) - pus.getEarliestStartTime();
				double currentTardiness = Math.max(0, currentLateness);
				double timeLoss = s < dropoffIdx ? detourTimeInfo.pickupDetourInfo.pickupTimeLoss : detourTimeInfo.getTotalTimeLoss();
				double afterInsertionTardiness = Math.max(0, currentLateness + timeLoss);
				cost += (afterInsertionTardiness - currentTardiness);
			}
		}

		return cost;
	}

	/** The mandatory stop task the pickup is merged into (same link, the waypoint before it), or null. */
	private static FixedStopTask mandatoryStopOfPickup(InsertionGenerator.Insertion insertion) {
		VehicleEntry entry = insertion.vehicleEntry;
		int index = insertion.pickup.index;
		Object task = index == 0 ? entry.start.task.orElse(null) : entry.stops.get(index - 1).getTask();
		return task instanceof FixedStopTask fixed && fixed.getLink() == insertion.pickup.newWaypoint.getLink() ? fixed : null;
	}
}

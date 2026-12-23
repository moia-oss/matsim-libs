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
 * Insertion cost of a request for a flexible transit mode: the door-to-door time of the new request, counted from its departure
 * at the door (so that walks to and from its stops count for all its stop variants alike), plus the added delay of the
 * passengers planned behind the insertion point (both weighted, {@link FlexibleTransitParams#getPassengerTimeWeight()}), plus
 * the vehicle's added operation time (weighted, {@link FlexibleTransitParams#getVehicleTimeLossWeight()}). The added delay is
 * the later boarding of waiting pickups and the later arrival of alighting passengers,
 * also of those on board, less what the stays and the compressible waits of the stops before absorb. Rejects insertions where boarding at a mandatory stop would end after
 * its latest departure (the vehicle waits for the passenger), where the pickup is later than the latest start time (only with
 * {@code enforceMaxWait}) or where the arrival or the ride duration exceeds the request's limits (only with
 * {@link FlexibleTransitParams#isLimitTravelTime()}).
 */
class LineServiceCostCalculationStrategy implements CostCalculationStrategy {

	private final PassengerStopDurationProvider stopDurationProvider;
	private final boolean enforceMaxWait;
	private final boolean limitTravelTime;
	private final double vehicleTimeLossWeight;
	private final double passengerTimeWeight;

	public LineServiceCostCalculationStrategy(PassengerStopDurationProvider stopDurationProvider, boolean enforceMaxWait,
											  boolean limitTravelTime) {
		this(stopDurationProvider, enforceMaxWait, limitTravelTime, 1);
	}

	/** @param vehicleTimeLossWeight see {@link FlexibleTransitParams#getVehicleTimeLossWeight()} */
	public LineServiceCostCalculationStrategy(PassengerStopDurationProvider stopDurationProvider, boolean enforceMaxWait,
											  boolean limitTravelTime, double vehicleTimeLossWeight) {
		this(stopDurationProvider, enforceMaxWait, limitTravelTime, vehicleTimeLossWeight, 1);
	}

	/**
	 * @param vehicleTimeLossWeight see {@link FlexibleTransitParams#getVehicleTimeLossWeight()}
	 * @param passengerTimeWeight see {@link FlexibleTransitParams#getPassengerTimeWeight()}
	 */
	public LineServiceCostCalculationStrategy(PassengerStopDurationProvider stopDurationProvider, boolean enforceMaxWait,
											  boolean limitTravelTime, double vehicleTimeLossWeight, double passengerTimeWeight) {
		this.stopDurationProvider = stopDurationProvider;
		this.enforceMaxWait = enforceMaxWait;
		this.limitTravelTime = limitTravelTime;
		this.vehicleTimeLossWeight = vehicleTimeLossWeight;
		this.passengerTimeWeight = passengerTimeWeight;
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

		double passengerCost = 0;

		// door-to-door time of the new request, counted from its departure at the door, the same for all its stop variants
		// (the variant's earliest start is that departure plus the walk to its pickup stop): a farther stop must not look
		// cheaper because the passenger reaches it later; the walks are part of the trip. The wait lies within it and counts
		// once (it was counted a second time on its own before, which pulled the vehicle towards early pickups)
		RequestVariant variant = insertion.getVariant();
		double departureAtDoor = request.getEarliestStartTime() - variant.accessWalkDuration();
		passengerCost += detourTimeInfo.dropoffDetourInfo.requestDropoffTime + variant.egressWalkDuration() - departureAtDoor;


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

		// the vehicle's added operation time, a stand-in for its added km (FlexibleTransitParams#getVehicleTimeLossWeight)
		double vehicleCost = vehicleTimeLossWeight * detourTimeInfo.getTotalTimeLoss();


		int pickupIdx = insertion.pickup.index;
		int dropoffIdx = insertion.dropoff.index;

		VehicleEntry vehicleEntry = insertion.vehicleEntry;

		// added delay of the passengers planned behind the pickup insertion point: the vehicle reaches each later stop late by
		// the time loss of the insertion less the stays before that stop and the compressible waits of the stops before it
		// (drt's rule, see InsertionDetourTimeCalculator#calculateRemainingPickupTimeLossAtDropoff; a stop's own compression
		// shortens its wait, not its arrival). Waiting pickups count by how much later than their earliest start they board,
		// alighting passengers (also those already on board) by their later arrival
		double delay = detourTimeInfo.pickupDetourInfo.pickupTimeLoss;
		for (int s = pickupIdx; s < vehicleEntry.stops.size(); s++) {
			if (s == dropoffIdx) {
				delay += detourTimeInfo.dropoffDetourInfo.dropoffTimeLoss;
			}
			delay = Math.max(delay - vehicleEntry.getPrecedingStayTime(s), 0);
			if (delay == 0 && s >= dropoffIdx) {
				break; // stays and compressible waits are not negative: no later stop is delayed (before the dropoff, its detour may still add)
			}
			StopWaypoint stop = vehicleEntry.stops.get(s);
			for (AcceptedDrtRequest pus : stop.getTask().getPickupRequests().values()) {
				double stopDuration = stopDurationProvider.calcPickupDuration(vehicleEntry.vehicle, pus.getRequest());
				double currentLateness = (stop.getArrivalTime() + stopDuration) - pus.getEarliestStartTime();
				double currentTardiness = Math.max(0, currentLateness);
				double afterInsertionTardiness = Math.max(0, currentLateness + delay);
				passengerCost += (afterInsertionTardiness - currentTardiness);
			}
			passengerCost += delay * stop.getTask().getDropoffRequests().size();
			// a stop that waits (e.g. for its timetable departure) departs on time if it begins up to that much later
			delay = Math.max(delay - vehicleEntry.getCompressibleStopDuration(s), 0);
		}

		return vehicleCost + passengerTimeWeight * passengerCost;
	}

	/** The mandatory stop task the pickup is merged into (same link, the waypoint before it), or null. */
	private static FixedStopTask mandatoryStopOfPickup(InsertionGenerator.Insertion insertion) {
		VehicleEntry entry = insertion.vehicleEntry;
		int index = insertion.pickup.index;
		Object task = index == 0 ? entry.start.task.orElse(null) : entry.stops.get(index - 1).getTask();
		return task instanceof FixedStopTask fixed && fixed.getLink() == insertion.pickup.newWaypoint.getLink() ? fixed : null;
	}
}

package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.passenger.DrtRequest;

/**
 * TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood.
 * <p>
 * By how many seconds an insertion misses the time checks of the standard DRT insertion cost: the vehicle's schedule slack
 * ({@code DefaultInsertionCostCalculator}: slack at the pickup and dropoff index against the time each detour costs) and the
 * passenger's own limits ({@link LineServiceCostCalculationStrategy}: latest start with {@code enforceMaxWait}, latest arrival
 * and maximum ride with {@code limitTravelTime}). Zero means the check holds. The vehicle shortfall is the extra schedule slack
 * that insertion would have needed.
 *
 * @param vehicleS   max(0, pickup time loss - slack at the pickup index, dropoff time loss - slack at the dropoff index)
 * @param passengerS max(0, pickup - latest start, dropoff - latest arrival, ride - maximum ride), each term only where checked
 */
record InsertionShortfall(double vehicleS, double passengerS) {

	static InsertionShortfall of(DrtRequest request, Insertion insertion, DetourTimeInfo detour, boolean enforceMaxWait,
								 boolean limitTravelTime) {
		// the same effective dropoff time loss as DefaultInsertionCostCalculator (a stay after the pickup absorbs part of it)
		double dropoffTimeLoss = InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(insertion,
				detour.pickupDetourInfo) + detour.dropoffDetourInfo.dropoffTimeLoss;
		return of(insertion.vehicleEntry.getSlackTime(insertion.pickup.index),
				insertion.vehicleEntry.getSlackTime(insertion.dropoff.index), detour.pickupDetourInfo.pickupTimeLoss,
				dropoffTimeLoss, detour.pickupDetourInfo.requestPickupTime, detour.dropoffDetourInfo.requestDropoffTime,
				request.getLatestStartTime(), request.getLatestArrivalTime(), request.getConstraints().maxRideDuration(),
				enforceMaxWait, limitTravelTime);
	}

	static InsertionShortfall of(double slackAtPickupS, double slackAtDropoffS, double pickupTimeLossS,
								 double dropoffTimeLossS, double pickupS, double dropoffS, double latestStartS,
								 double latestArrivalS, double maxRideS, boolean enforceMaxWait, boolean limitTravelTime) {
		double vehicle = Math.max(0, Math.max(pickupTimeLossS - slackAtPickupS, dropoffTimeLossS - slackAtDropoffS));
		// the passenger's limits only reject where LineServiceCostCalculationStrategy checks them
		double start = enforceMaxWait ? pickupS - latestStartS : 0;
		double travel = limitTravelTime ? Math.max(dropoffS - latestArrivalS, dropoffS - pickupS - maxRideS) : 0;
		return new InsertionShortfall(vehicle, Math.max(0, Math.max(start, travel)));
	}
}

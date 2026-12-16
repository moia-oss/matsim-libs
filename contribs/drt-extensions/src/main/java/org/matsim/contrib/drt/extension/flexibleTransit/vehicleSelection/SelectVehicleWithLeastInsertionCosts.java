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

package org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection;

import org.matsim.contrib.drt.extension.flexibleTransit.ScheduleTimes;
import com.google.common.base.Verify;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.LineService;
import org.matsim.contrib.drt.extension.flexibleTransit.FixedStopTask;
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceChain;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.schedule.CapacityChangeTask;

import java.util.*;

/**
 * Picks the vehicle and position for a line service chain: the vehicle free earliest, then the least additional drive
 * time ({@link #ORDER}). A position qualifies if the
 * vehicle is in service for the whole chain, has the required capacity, carries no passengers there, lies between two departures
 * (not inside one), and has enough slack for the added time.
 */
public class SelectVehicleWithLeastInsertionCosts implements FlexibleTransitVehicleSelectionStrategy {

	private final LineServiceInsertionTimeCalculator lineServiceInsertionTimeCalculator;
	private final Network network;

	private final DvrpLoad requiredLoad;

	public SelectVehicleWithLeastInsertionCosts(LineServiceInsertionTimeCalculator lineServiceInsertionTimeCalculator, Network network, DvrpLoad requiredLoad) {
		this.lineServiceInsertionTimeCalculator = lineServiceInsertionTimeCalculator;
		this.network = network;
		this.requiredLoad = requiredLoad;
	}

	/** A feasible insertion and the time from which its vehicle is free for it (the end of what it does before). */
	record Candidate(LineServiceInsertion insertion, double freeS) {
	}

	/**
	 * The vehicle free earliest wins; among vehicles free at the same time, the least additional driving. The wait before
	 * the line service is not a cost: it is counted from now for an idle vehicle but from the end of its last stop for a
	 * busy one, which made a vehicle still on a run look cheaper than one standing idle.
	 */
	static final Comparator<Candidate> ORDER = Comparator.comparingDouble(Candidate::freeS)
			.thenComparingDouble(c -> c.insertion().cost());

	private static void validateInsertionInfoAndMemorize(VehicleEntry vehicleEntry,
														 LineServiceInsertionTimeCalculator.LineServiceInsertionTimeInfo info,
														 int i,
														 double freeS,
														 List<Candidate> candidates) {
		if (!info.isFeasible()) {
			return;
		}

		if (vehicleEntry.getSlackTime(i) < info.getAdditionalTime()) {
			return;
		}

		// cost: additional drive time; waiting before the start of the line service is not counted
		candidates.add(new Candidate(new LineServiceInsertion(vehicleEntry, info.getAdditionalDriveTime(), i), freeS));
	}

	static Optional<LineServiceInsertion> best(List<Candidate> candidates) {
		return candidates.stream().min(ORDER).map(Candidate::insertion);
	}

	@Override
	public Optional<LineServiceInsertion> selectVehicle(double now, Map<Id<DvrpVehicle>, VehicleEntry> vehicleEntries, LineServiceChain serviceChain) {
		List<LineService> allChainedServices = serviceChain.allServices();
		Verify.verify(!allChainedServices.isEmpty());

		double lastArrivalTimeProxy =  allChainedServices.getLast().getDeparture().getDepartureTime() +
				ScheduleTimes.latestArrivalOffset(allChainedServices.getLast().getRoute(),
						allChainedServices.getLast().getMandatoryStops().getLast());

		List<Candidate> candidates = new ArrayList<>();

		for (VehicleEntry vehicleEntry : vehicleEntries.values()) {

			//check vehicle service times
			if (vehicleEntry.vehicle.getServiceBeginTime() > now ||
					lastArrivalTimeProxy > vehicleEntry.vehicle.getServiceEndTime()) {
				continue;
			}

			DvrpLoad capacity = vehicleEntry.vehicle.getCapacity();

			if (vehicleEntry.start.task.isPresent()
					&& vehicleEntry.start.task.get() instanceof CapacityChangeTask capacityChangeTask) {
				capacity = capacityChangeTask.getChangedCapacity();
			}

			if (vehicleEntry.stops.isEmpty()) {

				if (requiredLoad.fitsIn(capacity) && emptyAfter(vehicleEntry, 0)
						&& atDepartureBoundary(vehicleEntry, 0, serviceChain)) {

					var info =
							lineServiceInsertionTimeCalculator.calculateChainFromStart(
									vehicleEntry.start,
									null,
									allChainedServices);

					validateInsertionInfoAndMemorize(
							vehicleEntry,
							info,
							0,
							vehicleEntry.start.time,
							candidates);
				}

			} else {

				if (requiredLoad.fitsIn(capacity) && emptyAfter(vehicleEntry, 0)
						&& atDepartureBoundary(vehicleEntry, 0, serviceChain)) {
					// check insertion before first stop
					var info =
							lineServiceInsertionTimeCalculator.calculateChainFromStart(
									vehicleEntry.start,
									vehicleEntry.stops.getFirst(),
									allChainedServices);

					validateInsertionInfoAndMemorize(vehicleEntry, info, 0, vehicleEntry.start.time, candidates);
				}


				// after existing stops
				for (int i = 1; i <= vehicleEntry.stops.size(); i++) {

					Optional<DvrpLoad> changedCapacity =
							vehicleEntry.stops.get(i -1).getChangedCapacity();

					if (changedCapacity.isPresent()) {
						capacity = changedCapacity.get();
					}

					if (requiredLoad.fitsIn(capacity) && emptyAfter(vehicleEntry, i)
						&& atDepartureBoundary(vehicleEntry, i, serviceChain)) {
						StopWaypoint previousStop =
								vehicleEntry.stops.get(i - 1);

						StopWaypoint nextStop =
								i < vehicleEntry.stops.size()
										? vehicleEntry.stops.get(i)
										: null;

						var info =
								lineServiceInsertionTimeCalculator.calculateChainAfterStop(
										previousStop,
										nextStop,
										allChainedServices);

						validateInsertionInfoAndMemorize(vehicleEntry, info, i, previousStop.getDepartureTime(), candidates);
					}

				}
			}
		}

		return best(candidates);
	}

	/**
	 * Whether a chain inserted at {@code index} (0 = before the first stop, i = after stop i - 1) lies between two departures in
	 * the plan, not inside one, and in departure order. The line service manager expects the departures of a vehicle to
	 * end in departure order; a chain inside a departure would also interleave two lines.
	 */
	static boolean atDepartureBoundary(VehicleEntry vehicleEntry, int index, LineServiceChain chain) {
		FixedStopTask before = null;
		for (int i = 0; i < index; i++) {
			if (vehicleEntry.stops.get(i).getTask() instanceof FixedStopTask fixed) {
				before = fixed;
			}
		}
		FixedStopTask after = null;
		for (int i = index; i < vehicleEntry.stops.size() && after == null; i++) {
			if (vehicleEntry.stops.get(i).getTask() instanceof FixedStopTask fixed) {
				after = fixed;
			}
		}
		if (after != null && after.getStop() != after.getLineService().getMandatoryStops().getFirst()) {
			return false; // the next mandatory stop continues a departure
		}
		return chain.runsBetween(before == null ? null : before.getLineService(), after == null ? null : after.getLineService());
	}

	/**
	 * Whether no passenger is on board after waypoint {@code index} (0 = vehicle start, i = stop i - 1). A line service chain
	 * inserted there runs before the stops that follow, so passengers on board would ride along the whole chain.
	 */
	static boolean emptyAfter(VehicleEntry vehicleEntry, int index) {
		return vehicleEntry.getWaypoint(index).getOutgoingOccupancy().isEmpty();
	}

}

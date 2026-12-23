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

import org.matsim.contrib.common.util.ReflectiveConfigGroupWithConfigurableParameterSets;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.core.config.Config;

/**
 * Turns a drt mode into a flexible transit service: its vehicles run the lines of the mode's {@code transitStopFile} and serve
 * requests along them. That file holds both the stops (as for any stopbased drt mode) and the lines with their routes and
 * departures. The presence of this parameter set in a drt mode enables flexible transit for that mode; such a mode serves
 * line requests only (no mixed operation with ordinary drt) and must be {@code stopbased}.
 */
public class FlexibleTransitParams extends ReflectiveConfigGroupWithConfigurableParameterSets {

	public static final String SET_NAME = "flexibleTransit";

	/**
	 * Seconds before its departure at which a line service (chain) is scheduled on a vehicle. A chain whose departure is already
	 * closer at the first simulation step is scheduled at that step. Requests can only be made to line services that are already
	 * scheduled.
	 */
	public static final double DEFAULT_LINE_SERVICE_LEAD_TIME = 1800;

	/** Where passengers may board and alight, from a fixed line to a flexible one. */
	public enum StopFlexibility {
		/** Only at the mandatory stops of the line; a request joins an existing stop task there. */
		none,
		/**
		 * At any stop of the line schedule; at a mandatory stop only without detour. A stop on no segment may be used anywhere
		 * along the line.
		 */
		stopNetwork,
		/** At the mandatory stops and at the on-demand stops of a segment, within that segment; other stops are refused. */
		segments
	}

	@Parameter
	@Comment("Where passengers may board and alight. Required. none: only at the mandatory stops of the line."
		+ " stopNetwork: at any stop of the line schedule, at a mandatory stop only without detour; stops on no segment anywhere"
		+ " along the line. segments: only at mandatory stops and at the on-demand stops of a segment, within that segment.")
	private StopFlexibility stopFlexibility;

	@Parameter
	@Comment("Seconds before its departure at which a line service is scheduled onto a vehicle.")
	private double lineServiceLeadTime = DEFAULT_LINE_SERVICE_LEAD_TIME;

	@Parameter
	@Comment("Seconds ahead up to which the services of an assigned chain are planned in full. 0 (default): the whole chain at"
		+ " once. Otherwise at least lineServiceLeadTime; the next service is planned by its first stop only and the rest"
		+ " follows as it comes within the horizon, which keeps long chains cheap to insert into. Requests can only use planned"
		+ " stops: the horizon should exceed the longest prebooking lead time plus the maximum wait and a long ride.")
	private double chainPlanningHorizon = 0;

	@Parameter
	@Comment("If true, an insertion whose pickup is later than the latest start time of the request is infeasible."
		+ " Transitional: to be replaced by the drt optimization constraints.")
	private boolean enforceMaxWait = true;

	@Parameter
	@Comment("If true, the maximum travel time (maxTravelTimeAlpha, maxTravelTimeBeta) and the maximum ride duration (maxDetour...)"
		+ " of the drt optimization constraints bound the insertion as in drt, at mandatory and on-demand stops alike and for new"
		+ " requests. If false (default), both are ignored: they refer to the direct car route, while a line takes detours by"
		+ " design; the schedule bounds the ride instead. The drt route keeps the maximum travel time as its travel time"
		+ " estimate either way, so it should stay a plausible value.")
	private boolean limitTravelTime = false;

	@Parameter
	@Comment("Weight of the vehicle's added operation time (detour drive and stop time of an insertion) in the insertion cost,"
		+ " next to the passengers' times. 1 (default) counts a second of vehicle time like a second of passenger time; higher"
		+ " values prefer insertions with less detour, so fewer vehicle-km, at the cost of passenger time. Must not be negative.")
	private double vehicleTimeLossWeight = 1;

	@Parameter
	@Comment("Weight of the passengers' times in the insertion cost: the new request's door-to-door time and the added delay of"
		+ " the passengers planned behind the insertion. 1 (default) counts them like the vehicle's added time; 0 counts only the"
		+ " vehicle's added time, as drt's default insertion cost does. Feasibility (mandatory stops, maximum wait) is checked"
		+ " either way. Must not be negative.")
	private double passengerTimeWeight = 1;

	@Parameter
	@Comment("Capacity a vehicle needs to run a line service, in the load format of the mode (e.g. \"1\" or \"passengers=1\")."
		+ " Optional; without it, any vehicle may run a line service.")
	private String requiredCapacity;

	public FlexibleTransitParams() {
		super(SET_NAME);
	}

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
		if (stopFlexibility == null) {
			throw new IllegalArgumentException(SET_NAME + ": stopFlexibility is required");
		}
		if (lineServiceLeadTime < 0) {
			throw new IllegalArgumentException(SET_NAME + ": lineServiceLeadTime must not be negative, is " + lineServiceLeadTime);
		}
		if (vehicleTimeLossWeight < 0) {
			throw new IllegalArgumentException(SET_NAME + ": vehicleTimeLossWeight must not be negative, is " + vehicleTimeLossWeight);
		}
		if (passengerTimeWeight < 0) {
			throw new IllegalArgumentException(SET_NAME + ": passengerTimeWeight must not be negative, is " + passengerTimeWeight);
		}
		if (chainPlanningHorizon != 0 && chainPlanningHorizon < lineServiceLeadTime) {
			throw new IllegalArgumentException(SET_NAME + ": chainPlanningHorizon must be 0 or at least lineServiceLeadTime ("
				+ lineServiceLeadTime + "), is " + chainPlanningHorizon);
		}
	}

	public StopFlexibility getStopFlexibility() {
		return stopFlexibility;
	}

	public FlexibleTransitParams setStopFlexibility(StopFlexibility stopFlexibility) {
		this.stopFlexibility = stopFlexibility;
		return this;
	}

	public double getLineServiceLeadTime() {
		return lineServiceLeadTime;
	}

	public FlexibleTransitParams setLineServiceLeadTime(double lineServiceLeadTime) {
		this.lineServiceLeadTime = lineServiceLeadTime;
		return this;
	}

	public double getChainPlanningHorizon() {
		return chainPlanningHorizon;
	}

	public FlexibleTransitParams setChainPlanningHorizon(double chainPlanningHorizon) {
		this.chainPlanningHorizon = chainPlanningHorizon;
		return this;
	}

	public boolean isEnforceMaxWait() {
		return enforceMaxWait;
	}

	public FlexibleTransitParams setEnforceMaxWait(boolean enforceMaxWait) {
		this.enforceMaxWait = enforceMaxWait;
		return this;
	}

	public boolean isLimitTravelTime() {
		return limitTravelTime;
	}

	public FlexibleTransitParams setLimitTravelTime(boolean limitTravelTime) {
		this.limitTravelTime = limitTravelTime;
		return this;
	}

	public double getVehicleTimeLossWeight() {
		return vehicleTimeLossWeight;
	}

	public FlexibleTransitParams setVehicleTimeLossWeight(double vehicleTimeLossWeight) {
		this.vehicleTimeLossWeight = vehicleTimeLossWeight;
		return this;
	}

	public double getPassengerTimeWeight() {
		return passengerTimeWeight;
	}

	public FlexibleTransitParams setPassengerTimeWeight(double passengerTimeWeight) {
		this.passengerTimeWeight = passengerTimeWeight;
		return this;
	}

	public String getRequiredCapacity() {
		return requiredCapacity;
	}

	/** The required capacity read with the load type of the mode; the empty load if none is set. */
	public DvrpLoad getRequiredCapacity(DvrpLoadType loadType) {
		if (requiredCapacity == null || requiredCapacity.isBlank()) {
			return loadType.getEmptyLoad();
		}
		try {
			return loadType.deserialize(requiredCapacity);
		} catch (RuntimeException e) {
			throw new IllegalArgumentException(SET_NAME + ": requiredCapacity \"" + requiredCapacity
				+ "\" cannot be read in the load format of the mode (" + loadType.getClass().getSimpleName() + ")", e);
		}
	}

	public FlexibleTransitParams setRequiredCapacity(String requiredCapacity) {
		this.requiredCapacity = requiredCapacity;
		return this;
	}
}

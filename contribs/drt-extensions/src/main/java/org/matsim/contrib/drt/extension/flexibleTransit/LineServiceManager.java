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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.pt.transitSchedule.api.TransitSchedule;

import com.google.common.base.Preconditions;
import com.google.common.base.Verify;

/**
 * Runs the line services of a flexible transit mode during the simulation. In every step it dispatches the chains that became
 * due ({@link LineServiceDispatcher}), builds each assigned chain into the vehicle schedule ({@link LineServiceScheduler}) and
 * keeps, per vehicle, the queue of its line services in departure order. A service leaves the queue when the vehicle arrives at
 * its last mandatory stop ({@link #arrival}).
 */
class LineServiceManager {

	private static final Logger log = LogManager.getLogger(LineServiceManager.class);

	private final LineServiceDispatcher dispatcher;
	private final LineServiceScheduler scheduler;
	private final String mode;
	private final VehicleEntry.EntryFactory vehicleEntryFactory;
	private final ForkJoinPool forkJoinPool;
	private final Fleet fleet;
	private final EventsManager eventsManager;
	private final Map<Id<DvrpVehicle>, LinkedList<LineService>> activeLineServiceVehicles = new IdMap<>(DvrpVehicle.class);
	private final double planningHorizonS;
	// per vehicle, the services of an assigned chain not yet planned in full; the first one has its marker in the schedule
	private final Map<Id<DvrpVehicle>, ArrayDeque<LineService>> pendingServices = new IdMap<>(DvrpVehicle.class);

	/**
	 * @param leadTimeS seconds before its departure at which a line service is scheduled on a vehicle
	 * @param mode      drt mode written to the line service events
	 */
	public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy,
			Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool,
			VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory,
			double leadTimeS, String mode) {
		this(transitSchedule, insertionStrategy, network, travelTime, router, forkJoinPool, vehicleEntryFactory, fleet,
				eventsManager, taskFactory, leadTimeS, 0, mode);
	}

	/**
	 * @param firstStopBoardingTime how long before the departure the first stop of a service begins if the vehicle is early,
	 *                              so that boarding ends at the departure time (the drt stop duration)
	 */
	public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy,
			Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool,
			VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory,
			double leadTimeS, double firstStopBoardingTime, String mode) {
		this(transitSchedule, insertionStrategy, network, travelTime, router, forkJoinPool, vehicleEntryFactory, fleet,
				eventsManager, taskFactory, leadTimeS, firstStopBoardingTime, 0, mode);
	}

	/**
	 * @param planningHorizonS 0: a chain is planned as a whole when it is assigned. Otherwise only its services departing at most
	 *                         this far ahead are planned, the next one by its first stop (the marker), and the rest is planned
	 *                         as it comes within the horizon (see {@link FlexibleTransitParams#getChainPlanningHorizon()})
	 */
	public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy,
			Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool,
			VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory,
			double leadTimeS, double firstStopBoardingTime, double planningHorizonS, String mode) {
		Preconditions.checkArgument(planningHorizonS == 0 || planningHorizonS >= leadTimeS,
				"The chain planning horizon must be 0 (whole chain) or at least the lead time %s s, is %s s", leadTimeS,
				planningHorizonS);
		this.planningHorizonS = planningHorizonS;
		this.dispatcher = new LineServiceDispatcher(LineServiceChains.of(transitSchedule), leadTimeS, insertionStrategy);
		this.scheduler = new LineServiceScheduler(network, travelTime, router, taskFactory, firstStopBoardingTime);
		this.mode = mode;
		this.forkJoinPool = forkJoinPool;
		this.vehicleEntryFactory = vehicleEntryFactory;
		this.fleet = fleet;
		this.eventsManager = eventsManager;
	}

	public void doSimStep(double now) {
		planPendingServices(now);
		List<LineServiceChain> due = dispatcher.due(now);
		if (due.isEmpty()) {
			return;
		}
		var vehicleEntries = forkJoinPool.submit(() -> fleet.getVehicles()
				.values()
				.parallelStream()
				.map(v -> vehicleEntryFactory.create(v, now))
				.filter(Objects::nonNull)
				.collect(Collectors.toMap(e -> e.vehicle.getId(), e -> e))).join();

		for (LineServiceChain chain : due) {
			switch (decide(now, vehicleEntries, chain)) {
				case LineServiceDispatcher.Assigned assigned -> {
					DvrpVehicle vehicle = assigned.insertion().vehicleEntry().vehicle;
					schedule(chain, assigned, now);
					vehicleEntries.remove(vehicle.getId());
					VehicleEntry updated = vehicleEntryFactory.create(vehicle, now);
					if (updated != null) {
						vehicleEntries.put(vehicle.getId(), updated);
					}
				}
				case LineServiceDispatcher.Cancelled cancelled -> cancel(cancelled.chain(), now);
			}
		}
	}

	/**
	 * The dispatcher's decision, but a vehicle with pending services takes no chain after its last planned stop (its marker):
	 * it is busy with those services there. Such a vehicle is left out and the decision repeated.
	 */
	private LineServiceDispatcher.Decision decide(double now, Map<Id<DvrpVehicle>, VehicleEntry> vehicleEntries,
			LineServiceChain chain) {
		LineServiceDispatcher.Decision decision = dispatcher.decide(now, vehicleEntries, chain);
		if (pendingServices.isEmpty()) {
			return decision;
		}
		Map<Id<DvrpVehicle>, VehicleEntry> entries = new IdMap<>(DvrpVehicle.class);
		entries.putAll(vehicleEntries);
		while (decision instanceof LineServiceDispatcher.Assigned assigned && afterMarker(assigned.insertion())) {
			entries.remove(assigned.insertion().vehicleEntry().vehicle.getId());
			decision = dispatcher.decide(now, entries, chain);
		}
		return decision;
	}

	private boolean afterMarker(LineServiceInsertion insertion) {
		VehicleEntry entry = insertion.vehicleEntry();
		return pendingServices.containsKey(entry.vehicle.getId()) && insertion.insertionIndex() == entry.stops.size();
	}

	/** True if the vehicle has services not yet planned in full: nothing may be inserted after its last planned stop. */
	public boolean hasPendingServices(Id<DvrpVehicle> vehicleId) {
		return pendingServices.containsKey(vehicleId);
	}

	/** Plans the pending services that came within the horizon, behind their markers. */
	private void planPendingServices(double now) {
		List<Id<DvrpVehicle>> done = new ArrayList<>();
		for (Map.Entry<Id<DvrpVehicle>, ArrayDeque<LineService>> pending : pendingServices.entrySet()) {
			ArrayDeque<LineService> queue = pending.getValue();
			if (!withinHorizon(queue.peekFirst(), now)) {
				continue;
			}
			List<LineService> services = new ArrayList<>();
			services.add(queue.pollFirst());
			while (!queue.isEmpty() && withinHorizon(queue.peekFirst(), now)) {
				services.add(queue.pollFirst());
			}
			scheduler.extend(fleet.getVehicles().get(pending.getKey()), services, queue.peekFirst());
			if (queue.isEmpty()) {
				done.add(pending.getKey());
			}
		}
		done.forEach(pendingServices::remove);
	}

	private boolean withinHorizon(LineService service, double now) {
		return service.getDeparture().getDepartureTime() <= now + planningHorizonS;
	}

	private void schedule(LineServiceChain chain, LineServiceDispatcher.Assigned assigned, double now) {
		DvrpVehicle vehicle = assigned.insertion().vehicleEntry().vehicle;
		List<LineService> services = chain.allServices();
		int planned = services.size();
		VehicleEntry entry = assigned.insertion().vehicleEntry();
		// a chain inserted before planned stops is planned as a whole: its later services lie before those stops
		if (planningHorizonS > 0 && assigned.insertion().insertionIndex() == entry.stops.size()) {
			planned = 1;
			while (planned < services.size() && withinHorizon(services.get(planned), now)) {
				planned++;
			}
		}
		scheduler.insert(chain, assigned.insertion(), now, planned);
		if (planned < services.size()) {
			pendingServices.put(vehicle.getId(), new ArrayDeque<>(services.subList(planned, services.size())));
		}
		LineService first = chain.service();
		eventsManager.processEvent(new LineServiceScheduledEvent(now, mode, vehicle.getId(), first.getLine().getId(),
				first.getRoute().getId(), first.getDeparture().getDepartureTime()));
		addInDepartureOrder(activeLineServiceVehicles.computeIfAbsent(vehicle.getId(), k -> new LinkedList<>()),
				chain.allServices());
	}

	/** No vehicle for the chain: none of its departures is served, requests for them are rejected. */
	private void cancel(LineServiceChain chain, double now) {
		LineService first = chain.service();
		int services = chain.allServices().size();
		log.warn("No vehicle found for the line service chain of line {}, route {}, first departure {} at {}: {} departures cancelled",
				first.getLine().getId(), first.getRoute().getId(), first.getDeparture().getId(),
				first.getDeparture().getDepartureTime(), services);
		eventsManager.processEvent(new LineServiceCancelledEvent(now, mode, first.getLine().getId(), first.getRoute().getId(),
				first.getDeparture().getDepartureTime(), services));
	}

	/** Keeps the vehicle's line services in departure order, also if a chain is inserted before services already queued. */
	static void addInDepartureOrder(LinkedList<LineService> queue, List<LineService> services) {
		for (LineService service : services) {
			ListIterator<LineService> it = queue.listIterator();
			while (it.hasNext()) {
				if (LineServiceChains.DEPARTURE_ORDER.compare(it.next(), service) > 0) {
					it.previous();
					break;
				}
			}
			it.add(service);
		}
	}

	/** The queue of line services per vehicle with at least one service that has not ended yet. */
	public Map<Id<DvrpVehicle>, Queue<LineService>> getActiveLineServiceVehicles() {
		return Collections.unmodifiableMap(activeLineServiceVehicles);
	}

	/** Advances the line service of the fixed stop; at its last mandatory stop the service ends and leaves the queue. */
	public void arrival(DvrpVehicle vehicle, FixedStopTask fixedStopTask) {
		boolean finished = fixedStopTask.getLineService().advance(fixedStopTask.getStop());
		if (finished) {
			LineService poll = activeLineServiceVehicles.get(vehicle.getId()).poll();
			Verify.verify(poll != null);
			Verify.verify(poll.equals(fixedStopTask.getLineService()));

			if (activeLineServiceVehicles.get(vehicle.getId()).isEmpty()) {
				activeLineServiceVehicles.remove(vehicle.getId());
			}
		}
	}
}

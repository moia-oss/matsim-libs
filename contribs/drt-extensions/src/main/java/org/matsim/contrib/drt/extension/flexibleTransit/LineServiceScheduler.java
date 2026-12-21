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

import java.util.List;

import jakarta.annotation.Nullable;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtCapacityChangeTask;
import org.matsim.contrib.drt.schedule.DrtDriveTask;
import org.matsim.contrib.drt.schedule.DrtStayTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.drt.schedule.DrtTaskFactory;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.contrib.dvrp.schedule.CapacityChangeTask;
import org.matsim.contrib.dvrp.schedule.DriveTask;
import org.matsim.contrib.dvrp.schedule.Schedule;
import org.matsim.contrib.dvrp.schedule.Schedules;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.contrib.dvrp.tracker.OnlineDriveTaskTracker;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;

import com.google.common.base.Preconditions;
import com.google.common.base.Verify;

/**
 * Builds a line service chain into the schedule of a vehicle at the selected insertion point. The services of the chain follow
 * each other, each one with a drive to its first stop, a wait for its departure if the vehicle is early and a
 * {@link FixedStopTask} per mandatory stop. The stops that were planned after the insertion point are served after the chain,
 * with their requests; the schedule ends with a stay until the end of the vehicle's service.
 */
final class LineServiceScheduler {

	private final Network network;
	private final TravelTime travelTime;
	private final LeastCostPathCalculator router;
	private final DrtTaskFactory taskFactory;
	private final double firstStopBoardingTime;

	/**
	 * @param firstStopBoardingTime how long before the departure the first stop of a service begins if the vehicle is early, so
	 *                              that boarding ends at the departure time (the drt stop duration)
	 */
	LineServiceScheduler(Network network, TravelTime travelTime, LeastCostPathCalculator router, DrtTaskFactory taskFactory,
			double firstStopBoardingTime) {
		this.network = network;
		this.travelTime = travelTime;
		this.router = router;
		this.taskFactory = taskFactory;
		this.firstStopBoardingTime = firstStopBoardingTime;
	}

	void insert(LineServiceChain chain, LineServiceInsertion insertion, double now) {
		insert(chain, insertion, now, chain.allServices().size());
	}

	/**
	 * Builds the first {@code plannedServices} services of the chain into the schedule. If services remain, the next one is
	 * added with its first mandatory stop only: that stop (the marker) keeps the vehicle in time for it, and {@link #extend}
	 * later builds the rest behind it. A chain that is not planned as a whole must be appended after the last stop.
	 */
	void insert(LineServiceChain chain, LineServiceInsertion insertion, double now, int plannedServices) {
		List<LineService> services = chain.allServices();
		Preconditions.checkArgument(plannedServices >= 1 && plannedServices <= services.size(),
				"plannedServices must be between 1 and %s, is %s", services.size(), plannedServices);
		Preconditions.checkArgument(plannedServices == services.size()
						|| insertion.insertionIndex() == insertion.vehicleEntry().stops.size(),
				"A chain planned in part must be appended after the last stop of the vehicle");
		VehicleEntry vehicleEntry = insertion.vehicleEntry();
		DvrpVehicle vehicle = vehicleEntry.vehicle;
		Schedule schedule = vehicle.getSchedule();
		int insertionIndex = insertion.insertionIndex();

		// the stops after the insertion point, served after the chain
		List<DrtStopTask> remainingStops = vehicleEntry.stops.subList(insertionIndex, vehicleEntry.stops.size()).stream()
				.map(stop -> stop.getTask())
				.toList();

		Link link;
		double time;
		if (insertionIndex == 0) {
			// From the vehicle's start: everything after the current task is rebuilt. An ongoing stay ends now, an ongoing drive is
			// diverted (also without further stops), an ongoing stop is finished first.
			Task currentTask = schedule.getCurrentTask();
			while (Schedules.getLastTask(schedule) != currentTask) {
				schedule.removeLastTask();
			}
			if (currentTask instanceof DrtStayTask stayTask) {
				stayTask.setEndTime(now);
			} else if (!(currentTask instanceof DriveTask) && !(currentTask instanceof DrtStopTask)) {
				throw new IllegalStateException("Unexpected current task for a line service insertion at index 0: " + currentTask);
			}
			link = vehicleEntry.start.getLink();
			time = vehicleEntry.start.getDepartureTime();
		} else {
			// after an existing stop: everything after it is rebuilt, including the stay that led to the next stop
			DrtStopTask previousStop = vehicleEntry.stops.get(insertionIndex - 1).getTask();
			link = previousStop.getLink();
			time = previousStop.getEndTime();
			while (schedule.getTasks().size() > previousStop.getTaskIdx() + 1) {
				schedule.removeLastTask();
			}
		}

		DrtStopTask lastStop = null;
		for (LineService service : services.subList(0, plannedServices)) {
			lastStop = addLineService(vehicle, schedule, service, link, time, service.getMandatoryStops().size());
			link = lastStop.getLink();
			time = lastStop.getEndTime();
		}
		if (plannedServices < services.size()) {
			lastStop = addLineService(vehicle, schedule, services.get(plannedServices), link, time, 1);
		}

		for (DrtStopTask oldStop : remainingStops) {
			double beginTime = addDriveAndWaitIfNecessary(vehicle, lastStop.getLink(), lastStop.getEndTime(), oldStop);
			DrtStopTask recreated = recreateStopTask(vehicle, oldStop, beginTime,
					beginTime + oldStop.getEndTime() - oldStop.getBeginTime());
			schedule.addTask(recreated);
			lastStop = recreated;
		}

		// as in drt: a schedule running past the service end ends with a stay of zero length
		schedule.addTask(taskFactory.createStayTask(vehicle, lastStop.getEndTime(),
				Math.max(lastStop.getEndTime(), vehicle.getServiceEndTime()), lastStop.getLink()));
	}

	/**
	 * Builds services of a chain planned in part behind its marker. The marker is the first mandatory stop of
	 * {@code services.getFirst()}, already in the schedule and not yet left; only the closing stay may follow it. The rest of
	 * that service and the further {@code services} are added in full, then the first stop of {@code nextMarker} (if any) as
	 * the new marker, then the closing stay.
	 */
	void extend(DvrpVehicle vehicle, List<LineService> services, @Nullable LineService nextMarker) {
		Preconditions.checkArgument(!services.isEmpty(), "Nothing to extend for vehicle %s", vehicle.getId());
		Schedule schedule = vehicle.getSchedule();
		LineService markerService = services.getFirst();
		FixedStopTask marker = findMarker(schedule, markerService);
		Verify.verify(marker.getStatus() != Task.TaskStatus.PERFORMED,
				"Vehicle %s has already left the marker of departure %s", vehicle.getId(), markerService.getDeparture().getId());
		while (schedule.getTaskCount() > marker.getTaskIdx() + 1) {
			Verify.verify(Schedules.getLastTask(schedule) instanceof DrtStayTask,
					"Only the closing stay may follow the marker of vehicle %s, found %s", vehicle.getId(),
					Schedules.getLastTask(schedule));
			schedule.removeLastTask();
		}

		DrtStopTask lastStop = addFollowingStops(vehicle, schedule, markerService, marker, 1,
				markerService.getMandatoryStops().size());
		for (LineService service : services.subList(1, services.size())) {
			lastStop = addLineService(vehicle, schedule, service, lastStop.getLink(), lastStop.getEndTime(),
					service.getMandatoryStops().size());
		}
		if (nextMarker != null) {
			lastStop = addLineService(vehicle, schedule, nextMarker, lastStop.getLink(), lastStop.getEndTime(), 1);
		}
		schedule.addTask(taskFactory.createStayTask(vehicle, lastStop.getEndTime(),
				Math.max(lastStop.getEndTime(), vehicle.getServiceEndTime()), lastStop.getLink()));
	}

	/** The first mandatory stop of the service in the schedule (searched from the end, where the marker is). */
	private static FixedStopTask findMarker(Schedule schedule, LineService service) {
		TransitRouteStop first = service.getMandatoryStops().getFirst();
		List<? extends Task> tasks = schedule.getTasks();
		for (int i = tasks.size() - 1; i >= 0; i--) {
			if (tasks.get(i) instanceof FixedStopTask fixed && fixed.getLineService() == service && fixed.getStop() == first) {
				return fixed;
			}
		}
		throw new IllegalStateException("No marker of departure " + service.getDeparture().getId() + " in the schedule");
	}

	/**
	 * Adds the drive to the first stop, a wait for the departure if early and the first {@code stopCount} fixed stops; returns
	 * the last fixed stop added.
	 */
	private DrtStopTask addLineService(DvrpVehicle vehicle, Schedule schedule, LineService lineService, Link fromLink,
			double fromTime, int stopCount) {
		List<TransitRouteStop> stops = lineService.getMandatoryStops();
		Preconditions.checkArgument(!stops.isEmpty(), "Route %s has no mandatory stop", lineService.getRoute().getId());

		Link startLink = linkOf(stops.getFirst());
		VrpPathWithTravelData pathToService = VrpPaths.calcAndCreatePath(fromLink, startLink, fromTime, router, travelTime);
		// an ongoing drive is diverted instead of adding a drive task; on its last link it cannot be diverted, then it is driven to
		// its end (where the vehicle entry starts, as in drt) and the drive to the line follows
		if (schedule.getTasks().getLast() instanceof DriveTask && schedule.getCurrentTask() instanceof DriveTask
				&& ((OnlineDriveTaskTracker)schedule.getCurrentTask().getTaskTracker()).getDiversionPoint() != null) {
			((OnlineDriveTaskTracker)schedule.getCurrentTask().getTaskTracker()).divertPath(pathToService);
		} else {
			schedule.addTask(taskFactory.createDriveTask(vehicle, pathToService, DrtDriveTask.TYPE));
		}

		// an early vehicle waits before the first stop (a stay, which the insertion counts as buffer) and begins the stop the
		// boarding time before the departure, so that boarding ends at the departure time; it leaves not before it
		double serviceStartTime = lineService.getDeparture().getDepartureTime();
		double stopBeginTime = Math.max(serviceStartTime - firstStopBoardingTime, pathToService.getArrivalTime());
		if (pathToService.getArrivalTime() < stopBeginTime) {
			schedule.addTask(taskFactory.createStayTask(vehicle, pathToService.getArrivalTime(), stopBeginTime, startLink));
		}
		Verify.verify(stopBeginTime <= serviceStartTime + ScheduleTimes.latestDepartureOffset(stops.getFirst()),
				"Vehicle %s reaches the first stop of route %s at %s, after its latest departure",
				vehicle.getId(), lineService.getRoute().getId(), stopBeginTime);

		DrtStopTask first = addFixedStop(schedule, lineService, stops.getFirst(), startLink, stopBeginTime);
		return addFollowingStops(vehicle, schedule, lineService, first, 1, stopCount);
	}

	/** Adds the drives and fixed stops {@code from} (inclusive) to {@code to} (exclusive) behind {@code previous}. */
	private DrtStopTask addFollowingStops(DvrpVehicle vehicle, Schedule schedule, LineService lineService, DrtStopTask previous,
			int from, int to) {
		List<TransitRouteStop> stops = lineService.getMandatoryStops();
		double serviceStartTime = lineService.getDeparture().getDepartureTime();
		for (TransitRouteStop stop : stops.subList(from, to)) {
			Link link = linkOf(stop);
			VrpPathWithTravelData path = VrpPaths.calcAndCreatePath(previous.getLink(), link, previous.getEndTime(), router,
					travelTime);
			DrtDriveTask drive = taskFactory.createDriveTask(vehicle, path, DrtDriveTask.TYPE);
			schedule.addTask(drive);
			double stopBeginTime = drive.getEndTime();

			double latestDeparture = serviceStartTime + ScheduleTimes.latestDepartureOffset(stop);
			// arriving exactly at the latest departure is feasible
			Verify.verify(latestDeparture >= stopBeginTime,
					"It's not possible for vehicle %s to arrive at stop %s (link %s) in time.\n"
							+ " According to schedule, the latest departure is at %s, but vehicle would only arrive at %s.\n"
							+ " Previous stop task link is %s; route is %s",
					vehicle.getId(), stop.getStopFacility().getId(), stop.getStopFacility().getLinkId(), latestDeparture,
					stopBeginTime, previous.getLink().getId(), lineService.getRoute().getId());

			previous = addFixedStop(schedule, lineService, stop, link, stopBeginTime);
		}
		return previous;
	}

	/** Adds the fixed stop beginning at {@code stopBeginTime}; it ends after its minimum duration, not before its departure. */
	private static DrtStopTask addFixedStop(Schedule schedule, LineService lineService, TransitRouteStop stop, Link link,
			double stopBeginTime) {
		double serviceStartTime = lineService.getDeparture().getDepartureTime();
		double minimumStopDurationEndTime = stopBeginTime + stop.getMinimumStopDuration();
		OptionalTime earliestDepartureOffset = ScheduleTimes.earliestDepartureOffset(lineService.getRoute(), stop);
		double stopEndTime = earliestDepartureOffset.isDefined() ?
				Math.max(serviceStartTime + earliestDepartureOffset.seconds(), minimumStopDurationEndTime) :
				minimumStopDurationEndTime;

		DrtStopTask stopTask = new FixedStopTask(stopBeginTime, stopEndTime, link, stop, lineService);
		schedule.addTask(stopTask);
		return stopTask;
	}

	/** A new stop task with the requests of the old one; a fixed stop stays a fixed stop. */
	private DrtStopTask recreateStopTask(DvrpVehicle vehicle, DrtStopTask oldStop, double beginTime, double endTime) {
		if (oldStop instanceof CapacityChangeTask capacityChangeTask) {
			return new DefaultDrtCapacityChangeTask(beginTime, endTime, oldStop.getLink(), capacityChangeTask.getChangedCapacity());
		}

		DrtStopTask newStop = oldStop instanceof FixedStopTask fixedStop ?
				new FixedStopTask(beginTime, endTime, oldStop.getLink(), fixedStop.getStop(), fixedStop.getLineService()) :
				taskFactory.createStopTask(vehicle, beginTime, endTime, oldStop.getLink());
		for (AcceptedDrtRequest request : oldStop.getPickupRequests().values()) {
			newStop.addPickupRequest(request);
		}
		for (AcceptedDrtRequest request : oldStop.getDropoffRequests().values()) {
			newStop.addDropoffRequest(request);
		}
		return newStop;
	}

	/** Adds the drive to the stop and a wait until its earliest arrival if early; returns the begin time of the stop. */
	private double addDriveAndWaitIfNecessary(DvrpVehicle vehicle, Link fromLink, double fromTime, DrtStopTask targetStop) {
		Schedule schedule = vehicle.getSchedule();
		VrpPathWithTravelData path = VrpPaths.calcAndCreatePath(fromLink, targetStop.getLink(), fromTime, router, travelTime);
		schedule.addTask(taskFactory.createDriveTask(vehicle, path, DrtDriveTask.TYPE));

		double arrivalTime = path.getArrivalTime();
		double earliestArrivalTime = targetStop.calcEarliestArrivalTime();
		if (arrivalTime < earliestArrivalTime) {
			schedule.addTask(taskFactory.createStayTask(vehicle, arrivalTime, earliestArrivalTime, targetStop.getLink()));
			return earliestArrivalTime;
		}
		return arrivalTime;
	}

	private Link linkOf(TransitRouteStop stop) {
		return network.getLinks().get(stop.getStopFacility().getLinkId());
	}
}

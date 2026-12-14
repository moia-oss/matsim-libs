package org.matsim.contrib.drt.extension.flexibleTransit;

import com.google.common.base.Verify;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.schedule.*;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.Fleet;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.path.VrpPaths;
import org.matsim.contrib.dvrp.schedule.*;
import org.matsim.contrib.dvrp.tracker.OnlineDriveTaskTracker;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelTime;
import org.matsim.pt.transitSchedule.api.*;

import java.util.*;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.Collectors;

public class LineServiceManager {

    /**
     * Seconds before its departure at which a line service (chain) is scheduled on a vehicle. A chain whose departure is
     * already closer at the first simulation step is scheduled at that step. Requests can only be made to line services that
     * are already scheduled. See {@link LineServiceDispatcher}.
     */
    public static final double DEFAULT_LEAD_TIME_S = 1800;

    private static final Logger log = LogManager.getLogger(LineServiceManager.class);

    private final LineServiceDispatcher dispatcher;
    private final String mode;
    private final DrtTaskFactory taskFactory;

    private final Network network;
    private final TravelTime travelTime;
    private final LeastCostPathCalculator router;

    private final VehicleEntry.EntryFactory vehicleEntryFactory;
    private final ForkJoinPool forkJoinPool;
    private final Fleet fleet;
    private final EventsManager eventsManager;
    private final Map<Id<DvrpVehicle>, LinkedList<LineService>> activeLineServiceVehicles = new IdMap<>(DvrpVehicle.class);

    /** Line services are scheduled {@link #DEFAULT_LEAD_TIME_S} before their departure. */
    public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy, Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool, VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory) {
        this(transitSchedule, insertionStrategy, network, travelTime, router, forkJoinPool, vehicleEntryFactory, fleet, eventsManager, taskFactory, DEFAULT_LEAD_TIME_S);
    }

    /** @param leadTimeS seconds before its departure at which a line service is scheduled on a vehicle */
    public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy, Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool, VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory, double leadTimeS) {
        this(transitSchedule, insertionStrategy, network, travelTime, router, forkJoinPool, vehicleEntryFactory, fleet, eventsManager, taskFactory, leadTimeS, "drt");
    }

    /**
     * @param leadTimeS seconds before its departure at which a line service is scheduled on a vehicle
     * @param mode      DRT mode written to the line service events
     */
    public LineServiceManager(TransitSchedule transitSchedule, FlexibleTransitVehicleSelectionStrategy insertionStrategy, Network network, TravelTime travelTime, LeastCostPathCalculator router, ForkJoinPool forkJoinPool, VehicleEntry.EntryFactory vehicleEntryFactory, Fleet fleet, EventsManager eventsManager, DrtTaskFactory taskFactory, double leadTimeS, String mode) {
        this.dispatcher = new LineServiceDispatcher(LineServiceChains.of(transitSchedule), leadTimeS, insertionStrategy);
        this.mode = mode;
        this.taskFactory = taskFactory;
        this.network = network;
        this.travelTime = travelTime;
        this.router = router;
        this.forkJoinPool = forkJoinPool;
        this.vehicleEntryFactory = vehicleEntryFactory;
        this.fleet = fleet;
        this.eventsManager = eventsManager;
    }

    public void doSimStep(double now) {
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
            switch (dispatcher.decide(now, vehicleEntries, chain)) {
                case LineServiceDispatcher.Assigned assigned -> {
                    DvrpVehicle vehicle = assigned.insertion().vehicleEntry().vehicle;
                    scheduleLineServiceChain(chain, assigned.insertion(), now);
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

    /** No vehicle for the chain: none of its departures is served, requests for them are rejected (F6). */
    private void cancel(LineServiceChain chain, double now) {
        LineService first = chain.service();
        int services = chain.allServices().size();
        log.warn("No vehicle found for the line service chain of line {}, route {}, first departure {} at {}: {} departures cancelled",
                first.getLine().getId(), first.getRoute().getId(), first.getDeparture().getId(),
                first.getDeparture().getDepartureTime(), services);
        eventsManager.processEvent(new LineServiceCancelledEvent(now, mode, first.getLine().getId(), first.getRoute().getId(),
                first.getDeparture().getDepartureTime(), services));
    }

    private void scheduleLineServiceChain(
            LineServiceChain chain,
            FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion selection,
            double now) {


        VehicleEntry vehicleEntry = selection.vehicleEntry();
        int insertionIndex = selection.insertionIndex();

        Schedule schedule = vehicleEntry.vehicle.getSchedule();

        /*
         * Remember the existing stops after the insertion point.
         * These stops will be re-added after the LineService.
         */
        List<DrtStopTask> remainingStops = new ArrayList<>();

        for (int i = insertionIndex; i < vehicleEntry.stops.size(); i++) {
            DrtStopTask task = vehicleEntry.stops.get(i).getTask();

            remainingStops.add(task);
        }

        /*
         * ================================================================
         * Remove the part of the schedule from the insertion point onward
         * and determine the link/time from which we start.
         * ================================================================
         */

        final Link fromLink;
        final double fromTime;

        if (insertionIndex == 0) {
            /*
             * The line services start from the vehicle's start waypoint: everything after the current task is rebuilt, the
             * existing stops are re-added after the line services. An ongoing stay ends now; an ongoing drive is diverted in
             * addLineService (F4: also without further stops); an ongoing stop is finished first (F5).
             */
            Task currentTask = schedule.getCurrentTask();
            while (Schedules.getLastTask(schedule) != currentTask) {
                schedule.removeLastTask();
            }
            if (currentTask instanceof DrtStayTask stayTask) {
                stayTask.setEndTime(now);
            } else if (!(currentTask instanceof DriveTask) && !(currentTask instanceof DrtStopTask)) {
                throw new IllegalStateException("Unexpected current task for a line service insertion at index 0: " + currentTask);
            }
            fromLink = vehicleEntry.start.getLink();
            fromTime = vehicleEntry.start.getDepartureTime();

        } else {

            /*
             * The LineService is inserted after an existing stop.
             */
            DrtStopTask previousStop =
                    vehicleEntry.stops.get(insertionIndex - 1).getTask();

            fromLink = previousStop.getLink();
            fromTime = previousStop.getEndTime();

            /*
             * Remove everything after the previous stop.
             *
             * This also removes the StayTask that used to lead to the
             * next stop.
             */
            while (schedule.getTasks().size()
                    > previousStop.getTaskIdx() + 1) {

                schedule.removeLastTask();
            }
        }


        Link currentLink = fromLink;
        double currentTime = fromTime;

        DrtStopTask lastStopTask = null;

        for (LineService service : chain.allServices()) {

            lastStopTask = addLineService(
                    vehicleEntry.vehicle,
                    schedule,
                    service,
                    currentLink,
                    currentTime);

            currentLink = lastStopTask.getLink();
            currentTime = lastStopTask.getEndTime();
        }

        // EIN finaler Return Drive
        // EIN finaler StayTask

        /*
         * ================================================================
         * Drive from last LineService to the next existing stop
         * ================================================================
         */

        if (!remainingStops.isEmpty()) {

            DrtStopTask oldStop = remainingStops.getFirst();

            double newBeginTime = addDriveAndWaitIfNecessary( vehicleEntry.vehicle,
                    currentLink,
                    currentTime,
                    oldStop);

            double stopDuration =
                    oldStop.getEndTime() - oldStop.getBeginTime();

            /*
             * Recreate the delegate so that the old requests are retained.
             */
            DrtStopTask recreated = recreateStopTask(
                    vehicleEntry.vehicle,
                    oldStop,
                    newBeginTime,
                    newBeginTime+stopDuration);

            schedule.addTask(recreated);

            lastStopTask = recreated;

            /*
             * ============================================================
             * Rebuild the remaining existing stops
             * ============================================================
             */

            for (int i = 1; i < remainingStops.size(); i++) {

                DrtStopTask oldNextStop = remainingStops.get(i);

                double beginTime = addDriveAndWaitIfNecessary( vehicleEntry.vehicle,
                        lastStopTask.getLink(),
                        lastStopTask.getEndTime(),
                        oldNextStop);

                double oldStopDuration = oldNextStop.getEndTime() - oldNextStop.getBeginTime();

                /*
                 * Recreate the delegate so that the old requests are retained.
                 */
                DrtStopTask recreatedNextStop = recreateStopTask(
                        vehicleEntry.vehicle,
                        oldNextStop,
                        beginTime,
                        beginTime + oldStopDuration);

                schedule.addTask(recreatedNextStop);

                lastStopTask = recreatedNextStop;

            }
        }

        /*
         * ================================================================
         * Final stay
         * ================================================================
         */

        schedule.addTask(
                taskFactory.createStayTask(
                        vehicleEntry.vehicle,
                        lastStopTask.getEndTime(),
                        vehicleEntry.vehicle.getServiceEndTime(),
                        lastStopTask.getLink()));

        /*
         * ================================================================
         * Event
         * ================================================================
         */
//		//TODO mode is hardcoded
        eventsManager.processEvent(
                new LineServiceScheduledEvent(
                        now,
                        "drt",
                        vehicleEntry.vehicle.getId(),
                        chain.service().getLine().getId(),
                        chain.service().getRoute().getId(),
                        chain.service().getDeparture().getDepartureTime()));

        addInDepartureOrder(
                activeLineServiceVehicles.computeIfAbsent(vehicleEntry.vehicle.getId(), k -> new LinkedList<>()),
                chain.allServices());

    }

    private DrtStopTask addLineService(DvrpVehicle vehicle,
                                       Schedule schedule,
                                       LineService lineService,
                                       Link fromLink,
                                       double fromTime) {

        /*
         * ================================================================
         * Drive to LineService start
         * ================================================================
         */

        Link lineServiceStartLink =
                network.getLinks().get(
                        lineService.getMandatoryStops()
                                .getFirst()
                                .getStopFacility()
                                .getLinkId());

        VrpPathWithTravelData pathToService =
                VrpPaths.calcAndCreatePath(
                        fromLink,
                        lineServiceStartLink,
                        fromTime,
                        router,
                        travelTime);

        // if the current task is a drive we need to divert the path instead of _adding_ a drive task
        if (schedule.getTasks().getLast() instanceof DriveTask && schedule.getCurrentTask() instanceof DriveTask){
            ((OnlineDriveTaskTracker)schedule.getCurrentTask().getTaskTracker()).divertPath(pathToService);
        } else {
            schedule.addTask(
                    taskFactory.createDriveTask(
                            vehicle,
                            pathToService,
                            DrtDriveTask.TYPE));
        }

        /*
         * Wait until the scheduled LineService departure if necessary.
         */
        double serviceStartTime = lineService.getDeparture().getDepartureTime();

        if (pathToService.getArrivalTime() < serviceStartTime) {
            schedule.addTask(
                    taskFactory.createStayTask(
                            vehicle,
                            pathToService.getArrivalTime(),
                            serviceStartTime,
                            lineServiceStartLink));
        }

        /*
         * ================================================================
         * Create LineService stops
         * ================================================================
         */

        DrtStopTask previous = null;
        // the service starts at its first stop when the vehicle is there, not before the departure time (F1)
        double stopTaskBeginTime = Math.max(serviceStartTime, pathToService.getArrivalTime());
        Verify.verify(stopTaskBeginTime <= serviceStartTime
                        + ScheduleTimes.latestDepartureOffset(lineService.getMandatoryStops().getFirst()),
                "Vehicle %s reaches the first stop of route %s at %s, after its latest departure",
                vehicle.getId(), lineService.getRoute().getId(), stopTaskBeginTime);

        Gbl.assertIf(
                !lineService.getMandatoryStops().isEmpty());

        for (TransitRouteStop stop :
                lineService.getMandatoryStops()) {

            Link link =
                    network.getLinks().get(
                            stop.getStopFacility().getLinkId());

            if (previous != null) {

                VrpPathWithTravelData toNextStopPath =
                        VrpPaths.calcAndCreatePath(
                                previous.getLink(),
                                link,
                                previous.getEndTime(),
                                router,
                                travelTime);

                DrtDriveTask driveToStopTask =
                        taskFactory.createDriveTask(
                                vehicle,
                                toNextStopPath,
                                DrtDriveTask.TYPE);

                schedule.addTask(driveToStopTask);

                stopTaskBeginTime =
                        driveToStopTask.getEndTime();

                Verify.verify(
                        serviceStartTime
                                + ScheduleTimes.latestDepartureOffset(stop)
                                >= stopTaskBeginTime, // arriving exactly at the latest departure is feasible
                        "It's not possible for vehicle %s to arrive at stop %s (link %s) in time.\n" +
                                " According to schedule, the latest departure is at %s, but vehicle would only arrive at %s.\n" +
                                " Previous stop task link is %s; route is %s",
                        vehicle.getId(),
                        stop.getStopFacility().getId(),
                        stop.getStopFacility().getLinkId(),
                        serviceStartTime
                                + ScheduleTimes.latestDepartureOffset(stop),
                        stopTaskBeginTime,
                        previous.getLink().getId(),
                        lineService.getRoute().getId());
            }

            double minimumStopDurationEndTime =
                    stopTaskBeginTime + stop.getMinimumStopDuration();

            double stopTaskEndTime =
                    ScheduleTimes.earliestDepartureOffset(stop).isDefined() ?
                            Math.max(serviceStartTime + ScheduleTimes.earliestDepartureOffset(stop).seconds(), minimumStopDurationEndTime) :
                            minimumStopDurationEndTime;

            DrtStopTask stopTask =
                    new FixedStopTask(
                            taskFactory.createStopTask(
                                    vehicle,
                                    stopTaskBeginTime,
                                    stopTaskEndTime,
                                    link),
                            stop,
                            lineService);

            schedule.addTask(stopTask);

            previous = stopTask;
            stopTaskBeginTime = stopTask.getEndTime();
        }

        //return last FixedStopTask
        return previous;

    }

    /** Keeps the vehicle's line services in departure order, also if a chain is inserted before services already queued (F10). */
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

    public Map<Id<DvrpVehicle>, Queue<LineService>> getActiveLineServiceVehicles() {
        return Collections.unmodifiableMap(activeLineServiceVehicles);
    }

	/**
	 * ends the LineService corresponding to the FixedStopTask, if the FixedStopTask was the last one
	 * @param vehicle
	 * @param fixedStopTask
	 */
    public void arrival(DvrpVehicle vehicle, FixedStopTask fixedStopTask) {
        boolean finished = fixedStopTask.getLineService().advance(fixedStopTask.getStop());
        if(finished) {
            LineService poll = activeLineServiceVehicles.get(vehicle.getId()).poll();
            Verify.verify(poll != null);
            Verify.verify(poll.equals(fixedStopTask.getLineService()));

            //if no line services are scheduled any more for the vehicle, remove it from the list of active vehicles
            if (activeLineServiceVehicles.get(vehicle.getId()).isEmpty()) {
                activeLineServiceVehicles.remove(vehicle.getId());
            }
        }
    }

    private DrtStopTask recreateStopTask(
            DvrpVehicle vehicle,
            DrtStopTask oldStop,
            double beginTime,
            double endTime) {

        if (oldStop instanceof CapacityChangeTask capacityChangeTask) {
            return new DefaultDrtCapacityChangeTask(
                    beginTime,
                    endTime,
                    oldStop.getLink(),
                    capacityChangeTask.getChangedCapacity());
        }

        DrtStopTask newStop = taskFactory.createStopTask(
                vehicle,
                beginTime,
                endTime,
                oldStop.getLink());

        for (AcceptedDrtRequest request : oldStop.getPickupRequests().values()) {
            newStop.addPickupRequest(request);
        }

        for (AcceptedDrtRequest request : oldStop.getDropoffRequests().values()) {
            newStop.addDropoffRequest(request);
        }

        if (oldStop instanceof FixedStopTask fixedStop) {
            return fixedStop.withTimes(newStop);
        }

        return newStop;
    }

    private double addDriveAndWaitIfNecessary(
            DvrpVehicle vehicle,
            Link fromLink,
            double fromTime,
            DrtStopTask targetStop) {

        Schedule schedule = vehicle.getSchedule();

        VrpPathWithTravelData path =
                VrpPaths.calcAndCreatePath(
                        fromLink,
                        targetStop.getLink(),
                        fromTime,
                        router,
                        travelTime);

        schedule.addTask(
                taskFactory.createDriveTask(
                        vehicle,
                        path,
                        DrtDriveTask.TYPE));

        double arrivalTime = path.getArrivalTime();
        double earliestArrivalTime = targetStop.calcEarliestArrivalTime();

        if (arrivalTime < earliestArrivalTime) {
            schedule.addTask(
                    taskFactory.createStayTask(
                            vehicle,
                            arrivalTime,
                            earliestArrivalTime,
                            targetStop.getLink()));

            return earliestArrivalTime;
        }

        return arrivalTime;
    }

    public record LineServiceChain(
            LineService service,
            List<LineService> chainedServices) {

        public List<LineService> allServices() {
            List<LineService> result = new ArrayList<>(1 + chainedServices.size());
            result.add(service);
            result.addAll(chainedServices);
            return result;
        }
    }

}

package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LineServiceInsertionCostCalculator implements InsertionCostCalculator {

    private final LineServiceManager lineServiceManager;
    private final InsertionCostCalculator delegate;
    private final boolean allowOnDemand;
    private final Map<Id<Link>, TransitStopFacility> stopsByLink;

    public LineServiceInsertionCostCalculator(LineServiceManager lineServiceManager, InsertionCostCalculator delegate,
                                              FlexibleTransitParams.StopFlexibility stopFlexibility, TransitSchedule transitSchedule) {
        this.lineServiceManager = lineServiceManager;
        this.delegate = delegate;
        this.allowOnDemand = switch (stopFlexibility) {
            case none -> false;
            case stopNetwork -> true;
        };
        this.stopsByLink = new HashMap<>();

        for (TransitStopFacility stop : transitSchedule.getFacilities().values()) {
            stopsByLink.put(stop.getLinkId(), stop);
        }
    }


    @Override
    public double calculate(DrtRequest drtRequest, InsertionGenerator.Insertion insertion, InsertionDetourTimeCalculator.DetourTimeInfo detourTimeInfo) {
        InsertionGenerator.InsertionPoint pickup = insertion.pickup;
        InsertionGenerator.InsertionPoint dropoff = insertion.dropoff;
        // only active line service insertions
        //
        if (lineServiceManager.getActiveLineServiceVehicles().containsKey(insertion.vehicleEntry.vehicle.getId())) {
            if ((pickup.index < dropoff.index || allowOnDemand) &&
                    // at a mandatory stop the stop task may only be extended (merge), also the ongoing one at index 0
                    (allowOnDemand || StopMerge.pickupMergesIntoExistingStop(drtRequest, pickup, insertion.vehicleEntry))) {
                if (pickup.previousWaypoint.getLink().getId().equals(drtRequest.getFromLink().getId()) || allowOnDemand) {
                    if (dropoff.previousWaypoint.getLink().getId().equals(drtRequest.getToLink().getId()) || allowOnDemand) {

                        if (allowOnDemand) {

                            LineService lineService = lineServiceManager.getActiveLineServiceVehicles().get(insertion.vehicleEntry.vehicle.getId()).peek();

                            //TODO: this fails if one link has multiple stops (because then the map can return null),
                            // and we get an NPE when looking for the attributes below
                            //this also fails if requests occur during line service on stops that are not in the transit schedule file
                            //we should probably add all stops from the DrtStopNetwork in the constructor???
                            TransitStopFacility puStop = stopsByLink.get(pickup.newWaypoint.getLink().getId());
                            TransitStopFacility doStop = stopsByLink.get(dropoff.newWaypoint.getLink().getId());


                            boolean puFixedStop = puStop != null && lineService.getSpec().isMandatory(puStop.getId());
                            boolean doFixedStop = doStop != null && lineService.getSpec().isMandatory(doStop.getId());

                            if (puFixedStop) {
                                // is a fixed stop
                                // TODO (MOB-1751): only a merge into an existing stop task (StopMerge), as without on-demand
                                //  insertions; changes the Kelheim baseline (19 of 148 rides), so done with the segment filter
                                if (!pickup.previousWaypoint.getLink().getId().equals(drtRequest.getFromLink().getId())) {
                                    return INFEASIBLE_SOLUTION_COST;
                                }
                            }

                            if (doFixedStop) {
                                // is a fixed stop
                                if (!dropoff.previousWaypoint.getLink().getId().equals(drtRequest.getToLink().getId())) {
                                    return INFEASIBLE_SOLUTION_COST;
                                }
                            }

                            if (puFixedStop && doFixedStop) {
                                return delegate.calculate(drtRequest, insertion, detourTimeInfo);

                            }

                            // wenn der naechste stop gleicher ort -> reject, da optional stop danach appended werden muss
                            if (pickup.nextWaypoint instanceof FixedStopWaypoint && pickup.nextWaypoint.getLink().equals(pickup.newWaypoint.getLink())) {
                                // rejected auch den ersten stop wenn zwei mal derselbe hintereinander kommt, vmtl ok für pickup
                                return INFEASIBLE_SOLUTION_COST;
                            }

                            // das gleiche bei dropoff (next kann null sein)
                            if (dropoff.nextWaypoint instanceof FixedStopWaypoint && dropoff.nextWaypoint.getLink().equals(dropoff.newWaypoint.getLink())) {
                                return INFEASIBLE_SOLUTION_COST;
                            }


                            FixedStopWaypoint beforePickupFixedStop = null;
                            for (int i = 0; i < pickup.index; i++) {
                                StopWaypoint stopWaypoint = insertion.vehicleEntry.stops.get(i);
                                if (stopWaypoint instanceof FixedStopWaypoint) {
                                    beforePickupFixedStop = (FixedStopWaypoint) stopWaypoint;
                                }
                            }

                            FixedStopWaypoint afterPickupFixedStop = null;
                            FixedStopWaypoint beforeDropoffFixedStop = null;
                            for (int i = pickup.index; i < dropoff.index; i++) {
                                StopWaypoint stopWaypoint = insertion.vehicleEntry.stops.get(i);
                                if (stopWaypoint instanceof FixedStopWaypoint) {
                                    if (afterPickupFixedStop == null) {
                                        afterPickupFixedStop = (FixedStopWaypoint) stopWaypoint;
                                    }
                                    beforeDropoffFixedStop = (FixedStopWaypoint) stopWaypoint;
                                }
                            }

                            FixedStopWaypoint afterDropoffFixedStop = null;
                            for (int i = dropoff.index; i < insertion.vehicleEntry.stops.size(); i++) {
                                StopWaypoint stopWaypoint = insertion.vehicleEntry.stops.get(i);
                                if (stopWaypoint instanceof FixedStopWaypoint) {
                                    afterDropoffFixedStop = (FixedStopWaypoint) stopWaypoint;
                                    break;
                                }
                            }


                            // segment rule, as with the former previous/next stop attributes: if the vehicle plan has a mandatory
                            // stop before (after) the boarding or alighting, it must be the start (end) of a segment of the stop
                            FlexRouteSpec spec = lineService.getSpec();
                            if (!segmentRuleHolds(spec, puStop, beforePickupFixedStop, afterPickupFixedStop)
                                    || !segmentRuleHolds(spec, doStop, beforeDropoffFixedStop, afterDropoffFixedStop)) {
                                return INFEASIBLE_SOLUTION_COST;
                            }
                        }

                        return delegate.calculate(drtRequest, insertion, detourTimeInfo);
                    }
                    return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
                }
                return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
            } else {
                return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
            }
        } else {
            // a flexible transit mode serves line requests only, no mixed operation with ordinary drt
            return InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
        }
    }

    /**
     * A stop without segment is free. Otherwise one of its segments must fit: a mandatory stop before the boarding or alighting
     * in the vehicle plan is the segment start, one after it the segment end. Compares stops, not departures, as before.
     */
    static boolean segmentRuleHolds(FlexRouteSpec spec, TransitStopFacility stop, FixedStopWaypoint before,
                                            FixedStopWaypoint after) {
        if (stop == null || spec.isMandatory(stop.getId())) {
            return true;
        }
        List<Segment> segments = spec.segmentsAllowing(stop.getId());
        if (segments.isEmpty()) {
            return true;
        }
        for (Segment segment : segments) {
            boolean startFits = before == null || stopOf(before).equals(spec.start(segment).getId());
            boolean endFits = after == null || stopOf(after).equals(spec.end(segment).getId());
            if (startFits && endFits) {
                return true;
            }
        }
        return false;
    }

    private static Id<TransitStopFacility> stopOf(FixedStopWaypoint waypoint) {
        return ((FixedStopTask) waypoint.getTask()).getStop().getStopFacility().getId();
    }
}

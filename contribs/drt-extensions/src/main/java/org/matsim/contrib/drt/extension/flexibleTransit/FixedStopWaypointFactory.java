package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointFactory;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;

public class FixedStopWaypointFactory implements StopWaypointFactory {

    private final StopWaypointFactory delegate;
    private final DvrpLoadType loadType;
    private final boolean limitTravelTime;

    /**
     * @param limitTravelTime if false, the latest arrival of the passengers is ignored at every stop (see
     *                        {@link FlexibleTransitParams#isLimitTravelTime()}); mandatory stops keep their schedule
     */
    public FixedStopWaypointFactory(StopWaypointFactory delegate, DvrpLoadType loadType, boolean limitTravelTime) {
        this.delegate = delegate;
        this.loadType = loadType;
        this.limitTravelTime = limitTravelTime;
    }


    @Override
    public StopWaypoint createStopWaypoint(DrtStopTask drtStopTask, DvrpLoad outgoingOccupancy) {
        if (drtStopTask instanceof FixedStopTask fixedStopTask) {
            double latestArrival = limitTravelTime ? fixedStopTask.calcLatestArrivalTime() : fixedStopTask.calcLatestScheduleArrivalTime();
            return new FixedStopWaypoint(fixedStopTask, outgoingOccupancy, loadType, drtStopTask.getBeginTime(), latestArrival);
        }
        StopWaypoint waypoint = delegate.createStopWaypoint(drtStopTask, outgoingOccupancy);
        return limitTravelTime ? waypoint : new UnlimitedArrivalStopWaypoint(waypoint);
    }
}

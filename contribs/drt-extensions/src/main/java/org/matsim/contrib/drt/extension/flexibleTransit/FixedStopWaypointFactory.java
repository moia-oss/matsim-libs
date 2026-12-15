package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointFactory;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;

public class FixedStopWaypointFactory implements StopWaypointFactory {

    private final StopWaypointFactory delegate;
    private final DvrpLoadType loadType;

    public FixedStopWaypointFactory(StopWaypointFactory delegate, DvrpLoadType loadType) {
        this.delegate = delegate;
        this.loadType = loadType;
    }


    @Override
    public StopWaypoint createStopWaypoint(DrtStopTask drtStopTask, DvrpLoad outgoingOccupancy) {
        if (drtStopTask instanceof FixedStopTask fixedStopTask) {
            return new FixedStopWaypoint(fixedStopTask, outgoingOccupancy, loadType, drtStopTask.getBeginTime());
        }
        return delegate.createStopWaypoint(drtStopTask, outgoingOccupancy);
    }
}

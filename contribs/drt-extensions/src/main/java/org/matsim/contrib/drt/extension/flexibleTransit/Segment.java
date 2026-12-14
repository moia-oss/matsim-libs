package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * The part of a flexible line after mandatory stop {@link #fromIndex()} of its route, up to the next mandatory stop. After the
 * last mandatory stop the segment is open: it ends at the first mandatory stop of the chained departure. A segment decides which
 * on-demand stops passengers may use in it; how it is described (a list of stops today, later possibly a stop group or an area)
 * is up to the implementation.
 */
public interface Segment {

	/** Index of the mandatory stop that opens the segment, in {@link FlexRouteSpec#mandatoryStops()}. */
	int fromIndex();

	/** True after the last mandatory stop: the segment ends at the first mandatory stop of the chained departure. */
	boolean isOpenEnd();

	/** Whether passengers may board or alight at this stop in this segment. */
	boolean allows(Id<TransitStopFacility> stopId);
}

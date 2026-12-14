package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.Set;

/** A segment given as a set of on-demand stops, in any order and as often as the insertion chooses. */
record StopSetSegment(int fromIndex, boolean isOpenEnd, Set<Id<TransitStopFacility>> stops) implements Segment {

	StopSetSegment {
		stops = Set.copyOf(stops);
	}

	@Override
	public boolean allows(Id<TransitStopFacility> stopId) {
		return stops.contains(stopId);
	}
}

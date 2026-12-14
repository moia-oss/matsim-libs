package org.matsim.contrib.drt.extension.flexibleTransit;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The segment rule of {@link LineServiceInsertionCostCalculator}: an on-demand stop may be served only between the start and
 * end of one of its segments. Same loose rule as the former facility attributes.
 */
class SegmentRuleTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility m0 = facility("m0"), m1 = facility("m1"), m2 = facility("m2");
	private final TransitStopFacility o1 = facility("o1"), o2 = facility("o2"), free = facility("free");
	private final FlexRouteSpec spec = FlexRouteSpec.of(f.createTransitRoute(Id.create("r", TransitRoute.class), null,
			List.of(mandatory(m0), onDemand(o1), mandatory(m1), mandatory(m2), onDemand(o2)), "flex"));

	@Test
	void onDemandStopBetweenItsSegmentStops_holds() {
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o1, waypoint(m0), waypoint(m1))).isTrue();
	}

	@Test
	void onDemandStopInAnotherSegment_fails() {
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o1, waypoint(m1), waypoint(m2))).isFalse();
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o1, waypoint(m0), waypoint(m2))).isFalse();
	}

	@Test
	void missingNeighbourFits() {
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o1, null, waypoint(m1))).isTrue();
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o1, waypoint(m0), null)).isTrue();
	}

	@Test
	void openSegmentEndsAtTheFirstMandatoryStop() {
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o2, waypoint(m2), waypoint(m0))).isTrue();
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, o2, waypoint(m2), waypoint(m1))).isFalse();
	}

	@Test
	void mandatoryStopsAndStopsWithoutSegmentAreFree() {
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, m1, waypoint(m2), waypoint(m0))).isTrue();
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, free, waypoint(m2), waypoint(m0))).isTrue();
		assertThat(LineServiceInsertionCostCalculator.segmentRuleHolds(spec, null, waypoint(m2), waypoint(m0))).isTrue();
	}

	// ---------------------------------------------------------------------------------------------------------------

	private FixedStopWaypoint waypoint(TransitStopFacility facility) {
		FixedStopTask task = mock(FixedStopTask.class);
		when(task.getStop()).thenReturn(mandatory(facility));
		FixedStopWaypoint waypoint = mock(FixedStopWaypoint.class);
		when(waypoint.getTask()).thenReturn(task);
		return waypoint;
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private TransitRouteStop mandatory(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).build();
	}

	private TransitRouteStop onDemand(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).onDemand(true).build();
	}
}

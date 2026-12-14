package org.matsim.contrib.drt.extension;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.run.DrtConfigGroup.OperationalScheme;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A flexible transit mode needs a stop network, so door2door is rejected. */
class DrtWithExtensionsConfigGroupFlexTest {

	@Test
	void flexTransitWithDoor2door_isRejected() {
		DrtWithExtensionsConfigGroup drt = flexDrt(OperationalScheme.door2door);
		assertThatThrownBy(() -> drt.checkConsistency(config())).hasMessageContaining("door2door");
	}

	@Test
	void flexTransitWithStopbased_isAccepted() {
		DrtWithExtensionsConfigGroup drt = flexDrt(OperationalScheme.stopbased);
		drt.setTransitStopFile("stops.xml");
		assertThatCode(() -> drt.checkConsistency(config())).doesNotThrowAnyException();
	}

	private static DrtWithExtensionsConfigGroup flexDrt(OperationalScheme scheme) {
		DrtWithExtensionsConfigGroup drt = new DrtWithExtensionsConfigGroup();
		drt.setOperationalScheme(scheme);
		drt.addParameterSet(new FlexibleTransitParams().setLineScheduleFile("lines.xml").setStopFlexibility(StopFlexibility.none));
		return drt;
	}

	private static Config config() {
		return ConfigUtils.createConfig();
	}
}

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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;

/** {@link FlexibleTransit} refuses a mode without stop compression: its waiting at mandatory stops would not count as slack. */
class FlexibleTransitTest {

	@Test
	void flexibleTransitNeedsStopCompression() {
		DrtWithExtensionsConfigGroup drtCfg = new DrtWithExtensionsConfigGroup();

		assertThatThrownBy(() -> FlexibleTransit.requireStopCompression(drtCfg))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("stopCompression");

		drtCfg.setStopCompression(true);
		assertThatCode(() -> FlexibleTransit.requireStopCompression(drtCfg)).doesNotThrowAnyException();
	}
}

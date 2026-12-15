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

package org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.core.config.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;

/** The command line flags of RunKelheim map onto the flexible transit parameter set as the former flags did. */
class RunKelheimFlexOptionsTest {

	@Test
	void configWithoutTheSet_getsTheKelheimDefaults() throws CommandLine.ConfigurationException {
		DrtWithExtensionsConfigGroup drt = drtWithStops();

		RunKelheim.applyFlexOptions(RunKelheim.parseArgs(new String[0]), drt, true);

		FlexibleTransitParams params = drt.getFlexibleTransitParams().orElseThrow();
		// as before: lines from the drt transit stop file, on-demand stops allowed (former allow-on-demand=true), max wait enforced
		assertThat(params.getLineScheduleFile()).isEqualTo("stops.xml");
		assertThat(params.getStopFlexibility()).isEqualTo(StopFlexibility.stopNetwork);
		assertThat(params.isEnforceMaxWait()).isTrue();
	}

	@Test
	void optionsOverrideTheSet() throws CommandLine.ConfigurationException {
		DrtWithExtensionsConfigGroup drt = drtWithStops();
		drt.addParameterSet(new FlexibleTransitParams().setLineScheduleFile("old.xml").setStopFlexibility(StopFlexibility.stopNetwork));

		RunKelheim.applyFlexOptions(RunKelheim.parseArgs(new String[]{"--line-schedule", "lines.xml",
				"--stop-flexibility", "none", "--enforce-max-wait", "false"}), drt, true);

		FlexibleTransitParams params = drt.getFlexibleTransitParams().orElseThrow();
		assertThat(params.getLineScheduleFile()).isEqualTo("lines.xml");
		assertThat(params.getStopFlexibility()).isEqualTo(StopFlexibility.none);
		assertThat(params.isEnforceMaxWait()).isFalse();
	}

	@Test
	void noFlexTransit_removesTheSet() throws CommandLine.ConfigurationException {
		DrtWithExtensionsConfigGroup drt = drtWithStops();
		RunKelheim.addKelheimFlexParams(drt);

		RunKelheim.applyFlexOptions(RunKelheim.parseArgs(new String[0]), drt, false);

		assertThat(drt.getFlexibleTransitParams()).isEmpty();
	}

	private static DrtWithExtensionsConfigGroup drtWithStops() {
		DrtWithExtensionsConfigGroup drt = new DrtWithExtensionsConfigGroup();
		drt.setTransitStopFile("stops.xml");
		return drt;
	}
}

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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

/**
 * Repeating an earlier run: {@code --config} loads its config, the path options replace the input files that no
 * longer exist at their original location.
 */
class RunKelheimTest {

	@Test
	void loadsConfigAndOverridesPaths(@TempDir Path dir) throws CommandLine.ConfigurationException {
		Config original = RunKelheim.createConfig(true, 1000, 0.3, 0.3, "EstimatedDemand", 1.0);
		DrtConfigGroup.getSingleModeDrtConfig(original).setTransitStopFile("/old/schedule.xml");
		original.network().setInputFile("/old/network.xml.gz");
		original.controller().setLastIteration(7);
		String configFile = dir.resolve("output_config.xml").toString();
		ConfigUtils.writeConfig(original, configFile);

		CommandLine cmd = RunKelheim.parseArgs(new String[] {
				"--config", configFile,
				"--network", "network.xml.gz",
				"--plans", "plans.xml.gz",
				"--transit-stops", "schedule.xml",
				"--drt-fleet", "drt_vehicles.xml.gz",
				"--output", "out" });
		Config config = RunKelheim.prepareConfig(cmd, true);
		DrtConfigGroup drt = DrtConfigGroup.getSingleModeDrtConfig(config);

		// parameters come from the loaded config ...
		assertThat(config.controller().getLastIteration()).isEqualTo(7);
		// ... paths from the options
		assertThat(config.network().getInputFile()).isEqualTo("network.xml.gz");
		assertThat(config.plans().getInputFile()).isEqualTo("plans.xml.gz");
		assertThat(drt.getTransitStopFile()).isEqualTo("schedule.xml");
		assertThat(drt.getVehiclesFile()).isEqualTo("drt_vehicles.xml.gz");
		assertThat(config.controller().getOutputDirectory()).isEqualTo("out");
	}

	@Test
	void withoutConfigBuildsTheConfigInCode() throws CommandLine.ConfigurationException {
		Config config = RunKelheim.prepareConfig(RunKelheim.parseArgs(new String[] { "--output", "out" }), true);

		// flex transit settings of createConfig
		assertThat(config.controller().getLastIteration()).isZero();
		assertThat(DrtConfigGroup.getSingleModeDrtConfig(config).getVehiclesFile()).isNull();
		assertThat(config.controller().getOutputDirectory()).isEqualTo("out");
	}
}

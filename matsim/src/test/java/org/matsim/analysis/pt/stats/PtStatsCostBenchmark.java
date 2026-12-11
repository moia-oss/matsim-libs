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

package org.matsim.analysis.pt.stats;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.core.config.Config;
import org.matsim.core.controler.Controler;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Wall-clock cost of the PT stats: pt-tutorial with {@code transit.writePtStats} on and off, run alternately so drift
 * affects both variants alike, after one discarded warm-up run. The sims are deterministic, so the difference is the
 * cost of the stats.
 * <p>
 * Not part of the normal build. Run with
 * {@code mvn -pl matsim test -Dtest=PtStatsCostBenchmark -DptStatsBenchmark=true}; it writes
 * {@code pt_stats_benchmark.csv} (one row per run) to the test output directory and logs a summary.
 */
@EnabledIfSystemProperty(named = "ptStatsBenchmark", matches = "true")
class PtStatsCostBenchmark {

	private static final Logger log = LogManager.getLogger(PtStatsCostBenchmark.class);

	private static final int ITERATIONS = 10;
	private static final int REPEATS = 3;

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private enum Variant {ON, OFF}

	private record Run(int run, Variant variant, double seconds) {
	}

	@Test
	void ptTutorial_withAndWithoutPtStats() throws IOException {
		runOnce(Variant.ON, "warmup");

		List<Run> runs = new ArrayList<>();
		for (int repeat = 0; repeat < REPEATS; repeat++) {
			// alternate the order: ON OFF, OFF ON, ...
			List<Variant> order = repeat % 2 == 0 ? List.of(Variant.ON, Variant.OFF) : List.of(Variant.OFF, Variant.ON);
			for (Variant variant : order) {
				runs.add(new Run(runs.size(), variant, runOnce(variant, "run" + runs.size())));
			}
		}

		List<String> lines = new ArrayList<>(List.of("run;variant;iterations;seconds"));
		runs.forEach(run -> lines.add(run.run() + ";" + run.variant() + ";" + ITERATIONS + ";" + run.seconds()));
		Files.write(Path.of(utils.getOutputDirectory(), "pt_stats_benchmark.csv"), lines);

		double on = mean(runs, Variant.ON);
		double off = mean(runs, Variant.OFF);
		// overhead = (mean ON - mean OFF) / mean OFF
		log.info("PT stats benchmark, pt-tutorial, {} iterations, {} runs each: ON {} s, OFF {} s, overhead {} %",
			ITERATIONS, REPEATS, on, off, 100 * (on - off) / off);
	}

	private double runOnce(Variant variant, String name) {
		Config config = utils.loadConfig(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("pt-tutorial"), "0.config.xml"));
		config.controller().setLastIteration(ITERATIONS - 1);
		config.controller().setOutputDirectory(utils.getOutputDirectory() + name);
		config.transit().setWritePtStats(variant == Variant.ON);
		Controler controler = new Controler(config);
		long start = System.nanoTime();
		controler.run();
		return (System.nanoTime() - start) / 1e9;
	}

	private static double mean(List<Run> runs, Variant variant) {
		return runs.stream().filter(run -> run.variant() == variant).mapToDouble(Run::seconds).average().orElseThrow();
	}
}

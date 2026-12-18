package org.matsim.core.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.core.config.groups.ScoringConfigGroup.ActivityParams;
import org.matsim.core.config.groups.ScoringConfigGroup.ModeParams;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultSelector;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultStrategy;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ConfigChangesetTest {

	@TempDir
	Path tempDir;

	@Test
	void overwritesParamsAndKeepsTheRest() throws IOException {
		Config config = ConfigUtils.createConfig();
		config.global().setNumberOfThreads(4);
		config.controller().setLastIteration(10);

		apply(config, """
				<module name="controller"><param name="lastIteration" value="0"/></module>
				""");

		assertEquals(0, config.controller().getLastIteration());
		assertEquals(4, config.global().getNumberOfThreads());
	}

	@Test
	void mergesParameterSetsByTheirIdentifyingParameters() throws IOException {
		Config config = ConfigUtils.createConfig();
		int modes = config.scoring().getModes().size();
		double walkConstant = config.scoring().getModes().get("walk").getConstant();

		apply(config, """
				<module name="scoring">
					<parameterset type="scoringParameters">
						<parameterset type="modeParams">
							<param name="mode" value="car"/>
							<param name="constant" value="-1.5"/>
						</parameterset>
						<parameterset type="modeParams">
							<param name="mode" value="drt"/>
						</parameterset>
					</parameterset>
				</module>
				""");

		assertEquals(-1.5, config.scoring().getModes().get("car").getConstant());
		assertEquals(walkConstant, config.scoring().getModes().get("walk").getConstant());
		assertNotNull(config.scoring().getModes().get("drt"));
		assertEquals(modes + 1, config.scoring().getModes().size());
	}

	@Test
	void missingIdentifyingParameterMatchesAnUnsetOne() throws IOException {
		Config config = ConfigUtils.createConfig();
		config.replanning().addStrategySettings(strategy(DefaultStrategy.ReRoute, null, 0.1));
		config.replanning().addStrategySettings(strategy(DefaultStrategy.ReRoute, "freight", 0.2));

		apply(config, """
				<module name="replanning">
					<parameterset type="strategysettings">
						<param name="strategyName" value="ReRoute"/>
						<param name="weight" value="0.5"/>
					</parameterset>
				</module>
				""");

		assertEquals(0.5, weight(config, null));
		assertEquals(0.2, weight(config, "freight"));
	}

	@Test
	void removesParameterSets() throws IOException {
		Config config = ConfigUtils.createConfig();
		config.replanning().addStrategySettings(strategy(DefaultStrategy.ReRoute, null, 0.1));

		apply(config, """
				<module name="replanning">
					<parameterset type="strategysettings" remove="true">
						<param name="strategyName" value="ReRoute"/>
					</parameterset>
				</module>
				""");

		assertTrue(config.replanning().getStrategySettings().isEmpty());
	}

	@Test
	void ambiguousReferenceFails() {
		Config config = ConfigUtils.createConfig();
		ConfigGroup custom = config.createModule("custom");
		custom.addParameterSet(new ConfigGroup("item"));
		custom.addParameterSet(new ConfigGroup("item"));

		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> apply(config, """
				<module name="custom">
					<parameterset type="item"><param name="value" value="1"/></parameterset>
				</module>
				"""));
		assertTrue(e.getMessage().contains("custom.item"), e.getMessage());
	}

	@Test
	void minimalConfigIsAChangesetOfTheDefaults() throws IOException {
		Config variant = ConfigUtils.createConfig();
		variant.controller().setLastIteration(42);
		variant.qsim().setFlowCapFactor(0.25);
		variant.scoring().getModes().get("car").setConstant(-2);
		ActivityParams home = new ActivityParams("home");
		home.setTypicalDuration(12 * 3600);
		variant.scoring().addActivityParams(home);
		ModeParams drt = new ModeParams("drt");
		drt.setMarginalUtilityOfTraveling(-3);
		variant.scoring().addModeParams(drt);
		variant.replanning().addStrategySettings(strategy(DefaultSelector.ChangeExpBeta, null, 0.8));

		Path minimal = tempDir.resolve("minimal.xml");
		ConfigUtils.writeMinimalConfig(variant, minimal.toString());

		Config rebuilt = ConfigUtils.createConfig();
		assertNotEquals(write(variant), write(rebuilt));
		ConfigUtils.applyChangeset(rebuilt, minimal.toUri().toURL());

		assertEquals(write(variant), write(rebuilt));
	}

	@Test
	void loadConfigIntoAnExistingConfigDuplicatesWhatAChangesetMerges() throws IOException {
		// the reason for this class: the same file through loadConfig(config, file) adds a second set
		Config config = ConfigUtils.createConfig();
		config.replanning().addStrategySettings(strategy(DefaultStrategy.ReRoute, null, 0.1));
		Path file = writeChangeset("""
				<module name="replanning">
					<parameterset type="strategysettings">
						<param name="strategyName" value="ReRoute"/>
						<param name="weight" value="0.5"/>
					</parameterset>
				</module>
				""");

		Config loaded = ConfigUtils.createConfig();
		loaded.replanning().addStrategySettings(strategy(DefaultStrategy.ReRoute, null, 0.1));
		ConfigUtils.loadConfig(loaded, file.toString());
		assertEquals(2, loaded.replanning().getStrategySettings().size());

		ConfigUtils.applyChangeset(config, file.toUri().toURL());
		assertEquals(1, config.replanning().getStrategySettings().size());
		assertEquals(0.5, weight(config, null));
	}

	private void apply(Config config, String modules) throws IOException {
		ConfigUtils.applyChangeset(config, writeChangeset(modules).toUri().toURL());
	}

	private Path writeChangeset(String modules) throws IOException {
		Path file = Files.createTempFile(tempDir, "changeset", ".xml");
		Files.writeString(file, """
				<?xml version="1.0" ?>
				<!DOCTYPE config SYSTEM "http://www.matsim.org/files/dtd/config_v2.dtd">
				<config>
				""" + modules + "</config>" + System.lineSeparator(), StandardCharsets.UTF_8);
		return file;
	}

	private static String write(Config config) {
		StringWriter writer = new StringWriter();
		new ConfigWriter(config).writeStream(writer);
		return writer.toString();
	}

	private static StrategySettings strategy(String name, String subpopulation, double weight) {
		StrategySettings settings = new StrategySettings();
		settings.setStrategyName(name);
		settings.setSubpopulation(subpopulation);
		settings.setWeight(weight);
		return settings;
	}

	private static double weight(Config config, String subpopulation) {
		return config.replanning().getStrategySettings().stream()
				.filter(s -> Objects.equals(s.getSubpopulation(), subpopulation))
				.findFirst().orElseThrow().getWeight();
	}
}

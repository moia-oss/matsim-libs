package org.matsim.contrib.drt.run;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsParams;
import org.matsim.contrib.drt.optimizer.insertion.selective.SelectiveInsertionSearchParams;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DrtConfigChangesetTest {

	@TempDir
	Path tempDir;

	@Test
	void changesetMergesIntoTheExistingDrtMode() throws IOException {
		DrtConfigGroup drt = new DrtConfigGroup();
		drt.setStopDuration(60);
		drt.addOrGetDrtOptimizationConstraintsParams().addOrGetDefaultDrtOptimizationConstraintsSet().setMaxWaitTime(600);
		MultiModeDrtConfigGroup multiModeDrt = new MultiModeDrtConfigGroup();
		multiModeDrt.addParameterSet(drt);
		Config config = ConfigUtils.createConfig(multiModeDrt);

		Path changeset = tempDir.resolve("changeset.xml");
		Files.writeString(changeset, """
				<config>
					<module name="multiModeDrt">
						<parameterset type="drt">
							<param name="mode" value="drt"/>
							<param name="stopDuration" value="45"/>
							<parameterset type="drtOptimizationConstraints">
								<parameterset type="drtOptimizationConstraintsSet">
									<param name="constraintSetName" value="default"/>
									<param name="maxWaitTime" value="900"/>
								</parameterset>
								<parameterset type="spatialConstraintSetChooser">
									<param name="zonesFile" value="zones.gpkg"/>
								</parameterset>
							</parameterset>
							<parameterset type="SelectiveInsertionSearch"/>
						</parameterset>
					</module>
				</config>
				""", StandardCharsets.UTF_8);
		ConfigUtils.applyChangeset(config, changeset.toUri().toURL());

		assertEquals(1, MultiModeDrtConfigGroup.get(config).getModalElements().size());
		DrtConfigGroup merged = DrtConfigGroup.getSingleModeDrtConfig(config);
		assertEquals(45, merged.getStopDuration());
		DrtOptimizationConstraintsParams constraints = merged.addOrGetDrtOptimizationConstraintsParams();
		assertEquals(1, constraints.getDrtOptimizationConstraintsSets().size());
		assertEquals(900, constraints.addOrGetDefaultDrtOptimizationConstraintsSet().getMaxWaitTime());
		assertTrue(constraints.getSpatialConstraintSetChooserParams().isPresent());
		// one of several insertion searches: the new one replaces the default
		assertInstanceOf(SelectiveInsertionSearchParams.class, merged.getDrtInsertionSearchParams());
	}
}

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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PtStatsCsvTest {

	private static final String DELIMITER = ";";

	@TempDir
	private Path dir;

	/** Values with at most two decimals survive the format exactly; NaN too. */
	private static final PtStatsSummaries.Rows ITERATION_0 = new PtStatsSummaries.Rows(
		new PtCustomerStats(621, 640, 0.03, 298.89, 875, 565, 446, 290, 96.62, 100, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
			368.67, 4069.08, 5391.3, 2008.98, 1.5, 2, 0.01, 1, 0.5),
		new PtVehicleStats(2, 100, 123408, 51793, 610000, 464500, 0.76, 2526900, 305000, 232250, 1263450, 4.14, 0.18, 48800000,
			0.05, -6.35, -15.05));
	private static final PtStatsSummaries.Rows ITERATION_1 = new PtStatsSummaries.Rows(
		new PtCustomerStats(0, 0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
			Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0, 0, Double.NaN, 0, Double.NaN),
		new PtVehicleStats(0, 0, 0, 0, 0, 0, Double.NaN, 0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0,
			Double.NaN, Double.NaN, Double.NaN));

	@Test
	void writeThenRead_returnsTheRowsWritten() {
		write(null, 0, ITERATION_0);
		write("run", 1, ITERATION_1);

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER)).containsExactly(
			new PtStatsCsv.Row<>(PtStatsCsv.NO_RUN_ID, 0, ITERATION_0.customerStats()),
			new PtStatsCsv.Row<>("run", 1, ITERATION_1.customerStats()));
		assertThat(PtStatsCsv.readVehicleStats(vehicleFile(), DELIMITER)).containsExactly(
			new PtStatsCsv.Row<>(PtStatsCsv.NO_RUN_ID, 0, ITERATION_0.vehicleStats()),
			new PtStatsCsv.Row<>("run", 1, ITERATION_1.vehicleStats()));
	}

	@Test
	void write_roundsToTwoDecimals() {
		PtCustomerStats precise = new PtCustomerStats(1, 1, 0, 1.23456, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
		write(null, 0, new PtStatsSummaries.Rows(precise, ITERATION_0.vehicleStats()));

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER).getFirst().stats().waitAverage()).isEqualTo(1.23);
	}

	@Test
	void read_failsOnAnotherHeader() throws IOException {
		Files.writeString(customerFile(), "runId;iteration;rides\nNA;0;1\n");

		assertThatThrownBy(() -> PtStatsCsv.readCustomerStats(customerFile(), DELIMITER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unexpected header");
	}

	private void write(String runId, int iteration, PtStatsSummaries.Rows rows) {
		PtStatsCsv.appendRows(customerFile().toString(), vehicleFile().toString(), DELIMITER, runId, iteration, rows);
	}

	private Path customerFile() {
		return dir.resolve(PtStatsCsv.CUSTOMER_STATS_FILE);
	}

	private Path vehicleFile() {
		return dir.resolve(PtStatsCsv.VEHICLE_STATS_FILE);
	}
}

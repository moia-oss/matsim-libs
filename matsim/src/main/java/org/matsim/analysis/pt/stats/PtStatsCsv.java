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

import jakarta.annotation.Nullable;
import org.matsim.core.utils.io.IOUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;

/**
 * Writes and reads the PT stats files. The format is described in {@link org.matsim.analysis.pt.stats the package documentation}.
 */
public final class PtStatsCsv {

	public static final String CUSTOMER_STATS_FILE = "pt_customer_stats.csv";
	public static final String VEHICLE_STATS_FILE = "pt_vehicle_stats.csv";

	/** Written when the config has no run id, as in DRT. */
	static final String NO_RUN_ID = "NA";

	private static final String RUN_ID = "runId";
	private static final String ITERATION = "iteration";

	/** One row of a stats file. */
	public record Row<R>(String runId, int iteration, R stats) {
	}

	private PtStatsCsv() {
	}

	public static List<Row<PtCustomerStats>> readCustomerStats(Path file, String delimiter) {
		return read(file, delimiter, PtCustomerStats.Column.values(), PtCustomerStats::fromColumns);
	}

	public static List<Row<PtVehicleStats>> readVehicleStats(Path file, String delimiter) {
		return read(file, delimiter, PtVehicleStats.Column.values(), PtVehicleStats::fromColumns);
	}

	/** Fails if the header is not exactly the one this version writes. */
	private static <R, C extends StatsColumn<R>> List<Row<R>> read(Path file, String delimiter, C[] columns,
																	 Function<ToDoubleFunction<C>, R> factory) {
		List<String> lines;
		try (BufferedReader reader = IOUtils.getBufferedReader(file.toString())) {
			lines = reader.lines().toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		if (lines.isEmpty()) {
			throw new IllegalStateException(file + " is empty; expected a header");
		}
		Pattern split = Pattern.compile(Pattern.quote(delimiter));
		List<String> header = List.of(split.split(lines.getFirst(), -1));
		if (!header.equals(header(columns))) {
			throw new IllegalStateException(file + ": unexpected header " + header + ", expected " + header(columns));
		}
		List<Row<R>> rows = new ArrayList<>();
		for (String line : lines.subList(1, lines.size())) {
			String[] cells = split.split(line, -1);
			if (cells.length != header.size()) {
				throw new IllegalStateException(file + ": row has " + cells.length + " cells, header " + header.size() + ": " + line);
			}
			// columns follow runId and iteration, in enum order
			R stats = factory.apply(column -> Double.parseDouble(cells[2 + ((Enum<?>) column).ordinal()]));
			rows.add(new Row<>(cells[0], Integer.parseInt(cells[1]), stats));
		}
		return rows;
	}

	/** Adds one row to each file; writes the header first if a file does not exist yet. */
	public static void appendRows(String customerStatsFile, String vehicleStatsFile, String delimiter, @Nullable String runId, int iteration,
								  PtStatsSummaries.Rows rows) {
		appendRow(customerStatsFile, delimiter, runId, iteration, PtCustomerStats.Column.values(), rows.customerStats());
		appendRow(vehicleStatsFile, delimiter, runId, iteration, PtVehicleStats.Column.values(), rows.vehicleStats());
	}

	private static <R> void appendRow(String file, String delimiter, String runId, int iteration, StatsColumn<R>[] columns, R row) {
		boolean newFile = !new File(file).exists();
		try (BufferedWriter writer = IOUtils.getAppendingBufferedWriter(file)) {
			if (newFile) {
				writer.write(line(delimiter, header(columns)));
			}
			writer.write(line(delimiter, values(runId, iteration, columns, row)));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static List<String> header(StatsColumn<?>[] columns) {
		List<String> cells = new ArrayList<>(List.of(RUN_ID, ITERATION));
		Arrays.stream(columns).map(StatsColumn::header).forEach(cells::add);
		return cells;
	}

	/** At most two decimals, as in DRT; NaN and infinities in Java notation so that they can be read back. */
	private static String format(DecimalFormat format, double value) {
		return Double.isFinite(value) ? format.format(value) : Double.toString(value);
	}

	private static <R> List<String> values(String runId, int iteration, StatsColumn<R>[] columns, R row) {
		DecimalFormat format = new DecimalFormat();
		format.setDecimalFormatSymbols(new DecimalFormatSymbols(Locale.US));
		format.setMinimumIntegerDigits(1);
		format.setMaximumFractionDigits(2);
		format.setGroupingUsed(false);

		List<String> cells = new ArrayList<>(List.of(runId == null ? NO_RUN_ID : runId, Integer.toString(iteration)));
		Arrays.stream(columns).map(column -> format(format, column.value(row))).forEach(cells::add);
		return cells;
	}

	private static String line(String delimiter, List<String> cells) {
		return String.join(delimiter, cells) + "\n";
	}
}

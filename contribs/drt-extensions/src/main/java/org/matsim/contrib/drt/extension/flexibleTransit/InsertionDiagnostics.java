package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.passenger.DrtRequest;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TEMP-DIAGNOSTICS: disposable debug code, off by default; remove once the rejections are understood.
 * <p>
 * Optional diagnosis of {@link LineServiceInsertionCostCalculator}: when the system property {@value #PROPERTY} names a file,
 * every evaluated insertion is counted per request and outcome, and the counts are written to that file when the JVM ends
 * (csv: request, reason, insertions). A request is rejected when all of its insertions are infeasible, so the reasons of a
 * rejected request show which check failed. Without the property it does nothing.
 */
final class InsertionDiagnostics {

	static final String PROPERTY = "flex.insertionDiagnostics";

	/** The outcome of an insertion; the refusals in the order {@link SegmentFilter} checks them. */
	enum Reason {
		/** The vehicle has no active line service (no mixed operation). */
		VEHICLE_NOT_ACTIVE,
		// StopFlexibility.none
		/** The pickup is not before the dropoff in the vehicle's stop list. */
		PICKUP_NOT_BEFORE_DROPOFF,
		/** The waypoint before the pickup is not on the request's origin link. */
		PICKUP_PREVIOUS_LINK_MISMATCH,
		/**
		 * The waypoint before the pickup is on the request's origin link, but the pickup would not merge into an existing stop
		 * task there (a capacity change, a stop task ending before the request may start, or no ongoing stop task at index 0).
		 */
		PICKUP_NO_STOP_TO_MERGE,
		/** The waypoint before the dropoff is not on the request's destination link. */
		DROPOFF_PREVIOUS_LINK_MISMATCH,
		// StopFlexibility.stopNetwork and segments
		/** The pickup is at a mandatory stop, but the waypoint before the pickup is not on its link. */
		PICKUP_FIXED_PREVIOUS_LINK,
		/** The dropoff is at a mandatory stop, but the waypoint before the dropoff is not on its link. */
		DROPOFF_FIXED_PREVIOUS_LINK,
		/** No segment of the line holds a stop on the pickup link (refused with {@code segments} only). */
		PICKUP_NOT_ON_SEGMENT,
		/** No segment of the pickup stop starts at the mandatory stop before the pickup. */
		PICKUP_PREVIOUS_FIXED,
		/** A segment of the pickup stop starts at the mandatory stop before it, but none ends at the one after. */
		PICKUP_NEXT_FIXED,
		/** No segment of the line holds a stop on the dropoff link (refused with {@code segments} only). */
		DROPOFF_NOT_ON_SEGMENT,
		/** No segment of the dropoff stop starts at the mandatory stop before the dropoff. */
		DROPOFF_PREVIOUS_FIXED,
		/** A segment of the dropoff stop starts at the mandatory stop before it, but none ends at the one after. */
		DROPOFF_NEXT_FIXED,
		/** The line checks passed; the standard DRT insertion cost (slack, passenger limits) is infeasible. */
		DELEGATE_INFEASIBLE,
		/** The standard DRT insertion cost is finite. */
		FEASIBLE
	}

	private static final Map<String, Map<Reason, AtomicLong>> COUNTS = new ConcurrentHashMap<>();
	private static volatile boolean hookRegistered;

	private InsertionDiagnostics() {
	}

	static void record(DrtRequest request, Reason reason) {
		String file = System.getProperty(PROPERTY);
		if (file == null) {
			return;
		}
		register(file);
		String shortfallFile = System.getProperty(SHORTFALL_PROPERTY);
		if (shortfallFile != null) {
			registerShortfall(shortfallFile); // written (header only) also when no insertion was infeasible on time
		}
		COUNTS.computeIfAbsent(request.getId().toString(), k -> new ConcurrentHashMap<>())
				.computeIfAbsent(reason, k -> new AtomicLong()).incrementAndGet();
	}

	static final String SHORTFALL_PROPERTY = "flex.insertionShortfall";
	private static final Map<String, Shortfalls> SHORTFALLS = new ConcurrentHashMap<>();
	private static volatile boolean shortfallHookRegistered;

	static boolean shortfallEnabled() {
		return System.getProperty(SHORTFALL_PROPERTY) != null;
	}

	/** Per request over its time-infeasible insertions: the least vehicle shortfall among those meeting the passenger's
	 *  limits (NaN: none does), the least passenger shortfall, and how many insertions. */
	private static final class Shortfalls {
		double vehicleS = Double.NaN;
		double passengerS = Double.POSITIVE_INFINITY;
		long insertions;

		synchronized void add(InsertionShortfall s) {
			insertions++;
			passengerS = Math.min(passengerS, s.passengerS());
			if (s.passengerS() == 0) {
				vehicleS = Double.isNaN(vehicleS) ? s.vehicleS() : Math.min(vehicleS, s.vehicleS());
			}
		}
	}

	/**
	 * When the system property {@value #SHORTFALL_PROPERTY} names a file, keeps per request the shortfalls of its insertions
	 * that the standard DRT insertion cost found infeasible, written when the JVM ends (csv: request, vehicle_shortfall_s
	 * (empty: no insertion met the passenger's limits), passenger_shortfall_s, insertions).
	 */
	static void recordShortfall(DrtRequest request, InsertionShortfall shortfall) {
		String file = System.getProperty(SHORTFALL_PROPERTY);
		if (file == null) {
			return;
		}
		registerShortfall(file);
		SHORTFALLS.computeIfAbsent(request.getId().toString(), k -> new Shortfalls()).add(shortfall);
	}

	private static synchronized void registerShortfall(String file) {
		if (shortfallHookRegistered) {
			return;
		}
		shortfallHookRegistered = true;
		Runtime.getRuntime().addShutdownHook(new Thread(() -> writeShortfalls(Path.of(file))));
	}

	private static void writeShortfalls(Path file) {
		try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8))) {
			out.println("request,vehicle_shortfall_s,passenger_shortfall_s,insertions");
			new TreeMap<>(SHORTFALLS).forEach((request, s) -> out.println(String.join(",", request,
					Double.isNaN(s.vehicleS) ? "" : Long.toString(Math.round(s.vehicleS)),
					Long.toString(Math.round(s.passengerS)), Long.toString(s.insertions))));
		} catch (IOException e) {
			throw new IllegalStateException("Cannot write the insertion shortfalls to " + file, e);
		}
	}

	static final String DUMP_PROPERTY = "flex.insertionDump";
	private static final Set<String> DUMPED = ConcurrentHashMap.newKeySet();
	private static PrintWriter dumpOut;

	/**
	 * When the system property {@value #DUMP_PROPERTY} names a file, writes once per request and vehicle the vehicle's planned
	 * stop list as seen by the insertion: csv (request, submitted, from, to, vehicle, route, departure, start link@time, stops
	 * link@arrival&lt;latest departure separated by space, slack per insertion index separated by space).
	 */
	static void dump(DrtRequest request, VehicleEntry entry, LineService service) {
		String file = System.getProperty(DUMP_PROPERTY);
		if (file == null || !DUMPED.add(request.getId() + "|" + entry.vehicle.getId())) {
			return; // checked before the lock: unset, it costs the insertion no synchronisation
		}
		writeDump(file, request, entry, service);
	}

	private static synchronized void writeDump(String file, DrtRequest request, VehicleEntry entry, LineService service) {
		try {
			if (dumpOut == null) {
				dumpOut = new PrintWriter(Files.newBufferedWriter(Path.of(file), StandardCharsets.UTF_8));
				dumpOut.println("request,submitted_s,from_link,to_link,vehicle,route,departure,start,stops,slack");
				Runtime.getRuntime().addShutdownHook(new Thread(() -> dumpOut.close()));
			}
			StringBuilder stops = new StringBuilder();
			entry.stops.forEach(s -> stops.append(s.getLink().getId()).append('@').append((long) s.getArrivalTime())
					.append('<').append((long) s.getLatestDepartureTime()).append(' '));
			StringBuilder slack = new StringBuilder();
			for (int i = 0; i <= entry.stops.size(); i++) {
				slack.append((long) Math.min(entry.getSlackTime(i), 99999)).append(' ');
			}
			dumpOut.println(String.join(",", request.getId().toString(), Long.toString((long) request.getSubmissionTime()),
					request.getFromLink().getId().toString(), request.getToLink().getId().toString(),
					entry.vehicle.getId().toString(), service.getRoute().getId().toString(),
					service.getDeparture().getId().toString(),
					entry.start.getLink().getId() + "@" + (long) entry.start.getDepartureTime(), stops.toString().trim(),
					slack.toString().trim()));
		} catch (IOException e) {
			throw new IllegalStateException("Cannot write the insertion dump to " + file, e);
		}
	}

	private static synchronized void register(String file) {
		if (hookRegistered) {
			return;
		}
		hookRegistered = true;
		Runtime.getRuntime().addShutdownHook(new Thread(() -> write(Path.of(file))));
	}

	private static void write(Path file) {
		try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8))) {
			out.println("request,reason,insertions");
			new TreeMap<>(COUNTS).forEach((request, reasons) -> new TreeMap<>(reasons)
					.forEach((reason, count) -> out.println(request + "," + reason + "," + count.get())));
		} catch (IOException e) {
			throw new IllegalStateException("Cannot write the insertion diagnostics to " + file, e);
		}
	}
}

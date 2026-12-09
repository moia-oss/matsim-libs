package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.passenger.DrtRequest;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Optional diagnosis of {@link LineServiceInsertionCostCalculator}: when the system property
 * {@value #PROPERTY} names a file, every evaluated insertion is counted per request and outcome, and the counts are
 * written to that file when the JVM ends (csv: request, reason, insertions). A request is rejected when all of its
 * insertions are infeasible, so the reasons of a rejected request show which check failed. Without the property it does nothing.
 */
final class InsertionDiagnostics {

    static final String PROPERTY = "flex.insertionDiagnostics";

    enum Reason {
        /** The vehicle has no active line service (and mixed operation is off). */
        VEHICLE_NOT_ACTIVE,
        /** The pickup is not before the dropoff in the vehicle's stop list. */
        PICKUP_NOT_BEFORE_DROPOFF,
        /** The pickup would be inserted at index 0 (before the vehicle's first planned stop): "stop may only be extended". */
        PICKUP_AT_INDEX_0,
        /** The waypoint before the pickup is not on the request's origin link. */
        PICKUP_PREVIOUS_LINK_MISMATCH,
        /** The waypoint before the dropoff is not on the request's destination link. */
        DROPOFF_PREVIOUS_LINK_MISMATCH,
        /** The structural checks passed; the standard DRT insertion cost (time constraints, capacity) is infeasible. */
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
        COUNTS.computeIfAbsent(request.getId().toString(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(reason, k -> new AtomicLong()).incrementAndGet();
    }

    static final String DUMP_PROPERTY = "flex.insertionDump";
    private static final java.util.Set<String> DUMPED = ConcurrentHashMap.newKeySet();
    private static PrintWriter dumpOut;

    /**
     * Temporary: when the system property {@value #DUMP_PROPERTY} names a file, writes once per request and vehicle the
     * vehicle's planned stop list as seen by the insertion: csv (request, submitted, from, to, vehicle, route, departure,
     * start link@time, stops link@arrival separated by space).
     */
    static synchronized void dump(org.matsim.contrib.drt.passenger.DrtRequest request,
                                  org.matsim.contrib.drt.optimizer.VehicleEntry entry, LineService service) {
        String file = System.getProperty(DUMP_PROPERTY);
        if (file == null || !DUMPED.add(request.getId() + "|" + entry.vehicle.getId())) {
            return;
        }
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

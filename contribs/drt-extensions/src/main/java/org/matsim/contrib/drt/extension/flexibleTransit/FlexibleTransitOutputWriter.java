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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.passenger.PassengerDroppedOffEvent;
import org.matsim.contrib.dvrp.passenger.PassengerPickedUpEvent;
import org.matsim.contrib.dvrp.vrpagent.TaskEndedEvent;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;

/**
 * Writes two files per iteration (and, in the last iteration, to the output directory):
 * <ul>
 * <li>{@code <mode>_fixed_stops.csv}: one row per visit of a mandatory stop with the schedule times (latest arrival, departure,
 * latest departure, see {@link ScheduleTimes}), the actual arrival and departure of the vehicle and the passengers boarding and
 * alighting there;</li>
 * <li>{@code <mode>_line_services.csv}: one row per line service chain that was scheduled on a vehicle or cancelled.</li>
 * </ul>
 * Times in seconds; the deviation from the schedule is left to the analysis (e.g. actual departure minus departure).
 */
final class FlexibleTransitOutputWriter implements BasicEventHandler, IterationEndsListener {

	static final String FIXED_STOPS_HEADER = "vehicle;line;route;departure;departureTime;stopIndex;stop;link;latestArrival;"
			+ "plannedDeparture;latestDeparture;arrival;actualDeparture;boardings;alightings";
	static final String LINE_SERVICES_HEADER = "time;status;line;route;departureTime;vehicle;cancelledDepartures";

	private final String mode;
	private final TransitSchedule lineSchedule;
	private final OutputDirectoryHierarchy outputDirectory;

	private final Map<Id<DvrpVehicle>, Visit> ongoing = new HashMap<>();
	private final Map<String, Integer> stopIndexByService = new HashMap<>();
	private final List<String> fixedStops = new ArrayList<>();
	private final List<String> lineServices = new ArrayList<>();

	FlexibleTransitOutputWriter(String mode, TransitSchedule lineSchedule, OutputDirectoryHierarchy outputDirectory) {
		this.mode = mode;
		this.lineSchedule = lineSchedule;
		this.outputDirectory = outputDirectory;
	}

	private static final class Visit {
		final FixedStopArrivalEvent arrival;
		final int stopIndex;
		int boardings;
		int alightings;

		Visit(FixedStopArrivalEvent arrival, int stopIndex) {
			this.arrival = arrival;
			this.stopIndex = stopIndex;
		}
	}

	@Override
	public void handleEvent(Event event) {
		switch (event) {
			case FixedStopArrivalEvent arrival when arrival.getMode().equals(mode) -> {
				String service = arrival.getLine() + "|" + arrival.getRoute() + "|" + arrival.getDeparture();
				int stopIndex = stopIndexByService.merge(service, 0, (index, zero) -> index + 1);
				ongoing.put(arrival.getVehicleId(), new Visit(arrival, stopIndex));
			}
			case PassengerPickedUpEvent pickup when pickup.getMode().equals(mode) && ongoing.containsKey(pickup.getVehicleId()) ->
					ongoing.get(pickup.getVehicleId()).boardings++;
			case PassengerDroppedOffEvent dropoff when dropoff.getMode().equals(mode) && ongoing.containsKey(dropoff.getVehicleId()) ->
					ongoing.get(dropoff.getVehicleId()).alightings++;
			case TaskEndedEvent ended when ended.getDvrpMode().equals(mode) && DefaultDrtStopTask.TYPE.equals(ended.getTaskType()) -> {
				Visit visit = ongoing.remove(ended.getDvrpVehicleId());
				if (visit != null) {
					fixedStops.add(fixedStopRow(visit, ended.getTime()));
				}
			}
			case LineServiceScheduledEvent scheduled when scheduled.getMode().equals(mode) -> lineServices.add(String.join(";",
					format(scheduled.getTime()), "scheduled", scheduled.getTransitLineId().toString(),
					scheduled.getTransitRouteId().toString(), format(scheduled.getDepartureTime()), scheduled.getVehicleId().toString(), ""));
			case LineServiceCancelledEvent cancelled when cancelled.getMode().equals(mode) -> lineServices.add(String.join(";",
					format(cancelled.getTime()), "cancelled", cancelled.getTransitLineId().toString(),
					cancelled.getTransitRouteId().toString(), format(cancelled.getDepartureTime()), "",
					String.valueOf(cancelled.getServices())));
			default -> {
			}
		}
	}

	private String fixedStopRow(Visit visit, double departure) {
		FixedStopArrivalEvent arrival = visit.arrival;
		TransitRoute route = lineSchedule.getTransitLines().get(arrival.getLine()).getRoutes().get(arrival.getRoute());
		TransitRouteStop stop = FlexRouteSpec.of(route).mandatoryStops().get(visit.stopIndex);
		double departureTime = route.getDepartures().get(arrival.getDeparture()).getDepartureTime();
		return String.join(";", arrival.getVehicleId().toString(), arrival.getLine().toString(), arrival.getRoute().toString(),
				arrival.getDeparture().toString(), format(departureTime), String.valueOf(visit.stopIndex),
				arrival.getStopFacility().toString(), arrival.getLinkId().toString(),
				format(departureTime + ScheduleTimes.latestArrivalOffset(route, stop)),
				stop.getDepartureOffset().isDefined() ? format(departureTime + stop.getDepartureOffset().seconds()) : "",
				format(departureTime + ScheduleTimes.latestDepartureOffset(stop)),
				format(arrival.getTime()), format(departure), String.valueOf(visit.boardings), String.valueOf(visit.alightings));
	}

	private static String format(double time) {
		return String.format(Locale.ROOT, "%.1f", time);
	}

	@Override
	public void reset(int iteration) {
		ongoing.clear();
		stopIndexByService.clear();
		fixedStops.clear();
		lineServices.clear();
	}

	@Override
	public void notifyIterationEnds(IterationEndsEvent event) {
		write(outputDirectory.getIterationFilename(event.getIteration(), mode + "_fixed_stops.csv"), FIXED_STOPS_HEADER, fixedStops);
		write(outputDirectory.getIterationFilename(event.getIteration(), mode + "_line_services.csv"), LINE_SERVICES_HEADER,
				lineServices);
		if (event.isLastIteration()) {
			write(outputDirectory.getOutputFilename(mode + "_fixed_stops.csv"), FIXED_STOPS_HEADER, fixedStops);
			write(outputDirectory.getOutputFilename(mode + "_line_services.csv"), LINE_SERVICES_HEADER, lineServices);
		}
	}

	List<String> fixedStopRows() {
		return List.copyOf(fixedStops);
	}

	List<String> lineServiceRows() {
		return List.copyOf(lineServices);
	}

	private static void write(String file, String header, List<String> rows) {
		try (BufferedWriter writer = IOUtils.getBufferedWriter(file)) {
			writer.write(header);
			writer.newLine();
			for (String row : rows) {
				writer.write(row);
				writer.newLine();
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}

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

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Writes the optional stops of the Kelheim line in the old format (facility attributes previous/next), which flexible transit no
 * longer reads. Convert the result with {@link ConvertOptionalStopAttributes}.
 */
public class DefineOptionalStops {

	public static final String SCHEDULE_PATH = "/Users/nico.kuehnel/Documents/simulation/kelheim/schedule.xml";

	public static void main(String[] args) {

		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new TransitScheduleReader(scenario).readFile(SCHEDULE_PATH);

		TransitStopFacility bahnhof = scenario.getTransitSchedule().getFacilities().get(Id.create("Bahnhof", TransitStopFacility.class));

		bahnhof.getAttributes().putAttribute("drt:circle-line:circle-antiClockwise:next", "KelheimwinzerStrasse");
		bahnhof.getAttributes().putAttribute("drt:circle-line:circle-antiClockwise:previous", "Schuetzenheim");
		new TransitScheduleWriter(scenario.getTransitSchedule()).writeFile(SCHEDULE_PATH);


	}
}

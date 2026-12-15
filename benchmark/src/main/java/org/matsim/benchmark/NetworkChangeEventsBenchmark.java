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

package org.matsim.benchmark;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.events.BeforeMobsimEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.controler.listener.BeforeMobsimListener;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.io.NetworkChangeEventsParser;
import org.matsim.core.network.io.NetworkChangeEventsWriter;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.vehicles.Vehicle;

/**
 * Measures the cost of network change events (NCE) in the way they are typically used: one ABSOLUTE freespeed event
 * per link and time bin, as written by {@code CreateNetworkChangeEvents}.
 *
 * <p>Three variants: a static network with freespeed travel times, the time-variant network with freespeed travel
 * times read through {@code link.getFreespeed(time)}, and the static network with a plain array holding the same
 * travel times as the time-variant one. The last two give identical travel times, so routing explores the same
 * search space and any difference is the cost of the data structure. The static variant is faster to route on also
 * because the ALT landmarks use the base freespeed as lower bound, which is tight only without the events.
 *
 * <p>Compares a static network with a time-variant network carrying such events:
 * <ol>
 *   <li>loading: writing, parsing and registering the events, heap used</li>
 *   <li>travel time lookups with 1 and n threads</li>
 *   <li>routing: SpeedyALT, 1 and n threads</li>
 *   <li>mobsim (optional, {@code --qsim}): one iteration of the berlin example with and without events</li>
 * </ol>
 *
 * <pre>
 *   java -Xmx8G -cp ... org.matsim.benchmark.NetworkChangeEventsBenchmark [--threads 8] [--bin 900] [--qsim] [--neutral]
 * </pre>
 */
public final class NetworkChangeEventsBenchmark {

	private static final double END_TIME = 24 * 3600.;
	private static final long SEED = 4711;

	private static int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
	private static double binSize = 900.;
	private static long lookupsPerThread = 20_000_000;
	private static int routingQueries = 2_000;
	private static boolean runQSim = false;
	private static int repetitions = 3;
	private static boolean neutralEvents = false;
	private static int iterations = 0;
	private static boolean qsimOnly = false;
	private static String label = "";

	public static void main(String[] args) throws Exception {
		parseArgs(args);

		URL berlin = ExamplesUtils.getTestScenarioURL("berlin");
		String networkFile = IOUtils.extendUrl(berlin, "network.xml.gz").toString();

		if (qsimOnly) {
			Path changeEventsFile = Files.createTempFile("nce-benchmark", ".xml.gz");
			Network timeVariantNetwork = readTimeVariantNetwork(networkFile);
			new NetworkChangeEventsWriter().write(changeEventsFile.toString(), createChangeEvents(timeVariantNetwork));
			benchmarkMobsim(berlin, changeEventsFile);
			Files.deleteIfExists(changeEventsFile);
			return;
		}

		Network staticNetwork = NetworkUtils.readNetwork(networkFile);
		Network timeVariantNetwork = readTimeVariantNetwork(networkFile);
		System.out.printf("network: %d links, %d nodes; bins of %.0f s up to %.0f h; %d threads%n",
			staticNetwork.getLinks().size(), staticNetwork.getNodes().size(), binSize, END_TIME / 3600, threads);

		Path changeEventsFile = Files.createTempFile("nce-benchmark", ".xml.gz");
		benchmarkLoading(timeVariantNetwork, changeEventsFile);

		ProfileTravelTime profile = new ProfileTravelTime(timeVariantNetwork);
		TravelTime freespeed = new FreeSpeedTravelTime();

		benchmarkLookups("static", staticNetwork, freespeed);
		benchmarkLookups("time-variant", timeVariantNetwork, freespeed);
		benchmarkLookups("profile", staticNetwork, profile);

		benchmarkRouting("static", staticNetwork, freespeed);
		benchmarkRouting("time-variant", timeVariantNetwork, freespeed);
		benchmarkRouting("profile", staticNetwork, profile);

		if (runQSim) {
			benchmarkMobsim(berlin, null);
			benchmarkMobsim(berlin, changeEventsFile);
		}
		Files.deleteIfExists(changeEventsFile);
	}

	private static Network readTimeVariantNetwork(String networkFile) {
		NetworkConfigGroup networkConfig = new NetworkConfigGroup();
		networkConfig.setTimeVariantNetwork(true);
		return NetworkUtils.readNetwork(networkFile, networkConfig);
	}

	/**
	 * One ABSOLUTE freespeed event per link and bin, freespeed reduced by a random factor in [0.5, 1]. With
	 * {@code --neutral}, the events set the base freespeed, so that the mobsim runs the same traffic and only the cost of
	 * handling the events remains.
	 */
	static List<NetworkChangeEvent> createChangeEvents(Network network) {
		Random random = new Random(SEED);
		List<NetworkChangeEvent> events = new ArrayList<>();
		for (Link link : network.getLinks().values()) {
			for (double time = 0; time < END_TIME; time += binSize) {
				NetworkChangeEvent event = new NetworkChangeEvent(time);
				event.addLink(link);
				double factor = neutralEvents ? 1 : 0.5 + 0.5 * random.nextDouble();
				double freespeed = link.getFreespeed() * factor;
				event.setFreespeedChange(
					new NetworkChangeEvent.ChangeValue(NetworkChangeEvent.ChangeType.ABSOLUTE_IN_SI_UNITS, freespeed));
				events.add(event);
			}
		}
		return events;
	}

	private static void benchmarkLoading(Network timeVariantNetwork, Path changeEventsFile) {
		if (changeEventsFile.toFile().length() == 0) {
			new NetworkChangeEventsWriter().write(changeEventsFile.toString(), createChangeEvents(timeVariantNetwork));
		}

		long heapBefore = usedHeap();
		long start = System.nanoTime();
		List<NetworkChangeEvent> parsed = new ArrayList<>();
		new NetworkChangeEventsParser(timeVariantNetwork, parsed).readFile(changeEventsFile.toString());
		long parsedAt = System.nanoTime();
		NetworkUtils.setNetworkChangeEvents(timeVariantNetwork, parsed);
		long registeredAt = System.nanoTime();
		// first lookup per link triggers the lazy recalculation; force it so that it is measured here
		double checksum = 0;
		for (Link link : timeVariantNetwork.getLinks().values()) {
			checksum += link.getFreespeed(0);
		}
		long recalculatedAt = System.nanoTime();
		long heapAfter = usedHeap();

		System.out.printf("loading: %,d events, file %.1f MB; parse %.2f s, register %.2f s, first lookup %.2f s;"
				+ " heap +%.0f MB (checksum %.1f)%n",
			parsed.size(), changeEventsFile.toFile().length() / 1e6, (parsedAt - start) / 1e9,
			(registeredAt - parsedAt) / 1e9, (recalculatedAt - registeredAt) / 1e9,
			(heapAfter - heapBefore) / 1e6, checksum);
	}

	private static void benchmarkLookups(String label, Network network, TravelTime travelTime) throws Exception {
		Link[] links = network.getLinks().values().toArray(new Link[0]);
		for (int n : new int[] { 1, threads }) {
			double best = Double.MAX_VALUE;
			for (int rep = 0; rep < repetitions + 1; rep++) { // first repetition is warm-up
				double seconds = runParallel(n, worker -> {
					Random random = new Random(SEED + worker);
					double sum = 0;
					for (long i = 0; i < lookupsPerThread; i++) {
						Link link = links[random.nextInt(links.length)];
						sum += travelTime.getLinkTravelTime(link, random.nextDouble() * END_TIME, null, null);
					}
					return sum;
				});
				if (rep > 0) {
					best = Math.min(best, seconds);
				}
			}
			double nsPerLookup = best * 1e9 / lookupsPerThread;
			System.out.printf("lookups %-12s %2d threads: %6.1f ns per lookup and thread, %7.1f M lookups/s total%n",
				label, n, nsPerLookup, n * lookupsPerThread / best / 1e6);
		}
	}

	private static void benchmarkRouting(String label, Network network, TravelTime travelTime) throws Exception {
		LeastCostPathCalculatorFactory factory = new SpeedyALTFactory();
		// builds graph and landmarks once, outside the measurement
		factory.createPathCalculator(network, new OnlyTimeDependentTravelDisutility(travelTime), travelTime);

		Node[] nodes = network.getNodes().values().toArray(new Node[0]);
		for (int n : new int[] { 1, threads }) {
			double best = Double.MAX_VALUE;
			for (int rep = 0; rep < repetitions + 1; rep++) {
				double seconds = runParallel(n, worker -> {
					LeastCostPathCalculator router = factory.createPathCalculator(network,
						new OnlyTimeDependentTravelDisutility(travelTime), travelTime);
					Random random = new Random(SEED + worker);
					double sum = 0;
					for (int q = 0; q < routingQueries; q++) {
						Node from = nodes[random.nextInt(nodes.length)];
						Node to = nodes[random.nextInt(nodes.length)];
						double departure = 6 * 3600 + random.nextDouble() * 14 * 3600;
						LeastCostPathCalculator.Path path = router.calcLeastCostPath(from, to, departure, null, null);
						sum += path == null ? 0 : path.travelTime;
					}
					return sum;
				});
				if (rep > 0) {
					best = Math.min(best, seconds);
				}
			}
			System.out.printf("routing %-12s %2d threads: %6.2f ms per query and thread, %7.0f queries/s total%n",
				label, n, best * 1e3 / routingQueries, n * routingQueries / best);
		}
	}

	private static void benchmarkMobsim(URL berlin, Path changeEventsFile) {
		Config config = ConfigUtils.loadConfig(IOUtils.extendUrl(berlin, "config.xml"));
		String variant = (changeEventsFile == null ? "static" : "time-variant") + label;
		config.controller().setOutputDirectory("output/nce-benchmark-" + variant);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setLastIteration(iterations);
		config.controller().setWriteEventsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.global().setNumberOfThreads(threads);
		config.qsim().setNumberOfThreads(threads);
		if (changeEventsFile != null) {
			config.network().setTimeVariantNetwork(true);
			config.network().setChangeEventsInputFile(changeEventsFile.toUri().toString());
		}

		Scenario scenario = ScenarioUtils.loadScenario(config);
		Controler controler = new Controler(scenario);
		MobsimTimer timer = new MobsimTimer();
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addControllerListenerBinding().toInstance(timer);
			}
		});
		long start = System.nanoTime();
		controler.run();
		System.out.printf("mobsim  %-12s: %d iterations, mobsim %.1f s in total, whole run %.1f s%n", variant,
			iterations + 1, timer.seconds, (System.nanoTime() - start) / 1e9);
	}

	/**
	 * Plain array of link travel times per bin, filled from the time-variant network. Gives the same values as
	 * {@link FreeSpeedTravelTime} on that network, because all events start at bin boundaries.
	 */
	private static final class ProfileTravelTime implements TravelTime {
		private final double[][] travelTimes;
		private final int bins;

		ProfileTravelTime(Network timeVariantNetwork) {
			bins = (int)Math.ceil(END_TIME / binSize);
			travelTimes = new double[Id.getNumberOfIds(Link.class)][];
			for (Link link : timeVariantNetwork.getLinks().values()) {
				double[] row = travelTimes[link.getId().index()] = new double[bins];
				for (int bin = 0; bin < bins; bin++) {
					row[bin] = link.getLength() / link.getFreespeed(bin * binSize);
				}
			}
		}

		@Override
		public double getLinkTravelTime(Link link, double time, Person person, Vehicle vehicle) {
			int bin = Math.min(Math.max((int)(time / binSize), 0), bins - 1);
			return travelTimes[link.getId().index()][bin];
		}
	}

	private static final class MobsimTimer implements BeforeMobsimListener, AfterMobsimListener {
		private long start;
		private double seconds;

		@Override
		public void notifyBeforeMobsim(BeforeMobsimEvent event) {
			start = System.nanoTime();
		}

		@Override
		public void notifyAfterMobsim(AfterMobsimEvent event) {
			seconds += (System.nanoTime() - start) / 1e9;
		}
	}

	@FunctionalInterface
	private interface Worker {
		double run(int worker) throws Exception;
	}

	/** Runs the worker in n threads and returns the wall time in seconds. */
	private static double runParallel(int n, Worker worker) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(n);
		try {
			List<Future<Double>> futures = new ArrayList<>();
			long start = System.nanoTime();
			for (int i = 0; i < n; i++) {
				int id = i;
				futures.add(executor.submit(() -> worker.run(id)));
			}
			double checksum = 0;
			for (Future<Double> future : futures) {
				checksum += future.get();
			}
			double seconds = (System.nanoTime() - start) / 1e9;
			if (Double.isNaN(checksum)) {
				throw new IllegalStateException("unexpected checksum");
			}
			return seconds;
		} finally {
			executor.shutdown();
		}
	}

	private static long usedHeap() {
		Runtime runtime = Runtime.getRuntime();
		for (int i = 0; i < 3; i++) {
			System.gc();
		}
		return runtime.totalMemory() - runtime.freeMemory();
	}

	private static void parseArgs(String[] args) {
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--threads" -> threads = Integer.parseInt(args[++i]);
				case "--bin" -> binSize = Double.parseDouble(args[++i]);
				case "--lookups" -> lookupsPerThread = Long.parseLong(args[++i]);
				case "--queries" -> routingQueries = Integer.parseInt(args[++i]);
				case "--repetitions" -> repetitions = Integer.parseInt(args[++i]);
				case "--qsim" -> runQSim = true;
				case "--neutral" -> neutralEvents = true;
				case "--iterations" -> iterations = Integer.parseInt(args[++i]);
				case "--qsim-only" -> {
					runQSim = true;
					qsimOnly = true;
				}
				case "--label" -> label = "-" + args[++i];
				default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
			}
		}
	}

	private NetworkChangeEventsBenchmark() {
	}
}

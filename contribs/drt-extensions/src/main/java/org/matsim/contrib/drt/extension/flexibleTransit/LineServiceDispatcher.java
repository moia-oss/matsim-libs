package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.extension.flexibleTransit.LineServiceManager.LineServiceChain;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy;
import org.matsim.contrib.drt.extension.flexibleTransit.vehicleSelection.FlexibleTransitVehicleSelectionStrategy.LineServiceInsertion;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Decides when a line service chain is dispatched and to which vehicle, without touching vehicle schedules.
 * <p>
 * A chain is due once its first departure is at most {@code leadTimeS} ahead. Each chain is due exactly once: a chain whose
 * departure is already closer than the lead time at the first step (e.g. right after the simulation start) is due at that step.
 * If the selection strategy finds no vehicle, the chain is cancelled; it is not offered again.
 */
final class LineServiceDispatcher {

	sealed interface Decision permits Assigned, Cancelled {
		LineServiceChain chain();
	}

	record Assigned(LineServiceChain chain, LineServiceInsertion insertion) implements Decision {
	}

	record Cancelled(LineServiceChain chain) implements Decision {
	}

	private final List<LineServiceChain> chains;
	private final double leadTimeS;
	private final FlexibleTransitVehicleSelectionStrategy selectionStrategy;
	private int next = 0;

	/** @param chains sorted by first departure, see {@link LineServiceChains} */
	LineServiceDispatcher(List<LineServiceChain> chains, double leadTimeS, FlexibleTransitVehicleSelectionStrategy selectionStrategy) {
		if (!(leadTimeS >= 0)) {
			throw new IllegalArgumentException("The line service lead time must be 0 or more seconds, but is " + leadTimeS);
		}
		this.chains = chains;
		this.leadTimeS = leadTimeS;
		this.selectionStrategy = selectionStrategy;
	}

	/** Chains that became due since the last call, in departure order. */
	List<LineServiceChain> due(double now) {
		List<LineServiceChain> due = new ArrayList<>();
		while (next < chains.size() && chains.get(next).service().getDeparture().getDepartureTime() <= now + leadTimeS) {
			due.add(chains.get(next++));
		}
		return due;
	}

	Decision decide(double now, Map<Id<DvrpVehicle>, VehicleEntry> vehicleEntries, LineServiceChain chain) {
		return selectionStrategy.selectVehicle(now, vehicleEntries, chain)
				.<Decision>map(insertion -> new Assigned(chain, insertion))
				.orElseGet(() -> new Cancelled(chain));
	}
}

package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.contrib.drt.prebooking.logic.AdaptivePrebookingLogic;
import org.matsim.contrib.drt.prebooking.logic.ProbabilityBasedPrebookingLogic;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.core.controler.Controler;

/**
 * Installs the flexible line service into a controller: the prebooking logic, {@link LineServiceQSimModule} and
 * {@link LineServiceModule}. Study independent: the load type is not bound here (the caller binds the
 * {@code DvrpLoadType} of its fleet), and the capacity a vehicle needs to run a line service is passed in.
 */
public final class FlexTransitInstaller {

    /** How passengers book their rides. */
    public enum PrebookingLogic {ADAPTIVE, PROBABILITY, NONE}

    private FlexTransitInstaller() {
    }

    /**
     * @param prebookingSlackS         slack of the prebooking logic in seconds (ignored for {@link PrebookingLogic#NONE})
     * @param allowOnDemand            false: a request only extends a stop of the active line service; true: optional stops and detours
     * @param enforceMaxWait           a pickup after the request's latest start is infeasible
     * @param mixed                    true: vehicles without an active line service also take requests
     * @param requiredCapacity         the capacity a vehicle needs to run a line service
     * @param lineServiceLeadTimeS     seconds before its departure at which a line service is scheduled on a vehicle
     *                                 ({@link LineServiceManager#DEFAULT_LEAD_TIME_S} in Kelheim)
     */
    public static void install(Controler controller, DrtConfigGroup drtConfig, PrebookingLogic prebookingLogic,
                               double prebookingSlackS, boolean allowOnDemand, boolean enforceMaxWait, boolean mixed,
                               DvrpLoad requiredCapacity, double lineServiceLeadTimeS) {
        switch (prebookingLogic) {
            case ADAPTIVE -> AdaptivePrebookingLogic.install(controller, drtConfig, prebookingSlackS);
            case PROBABILITY -> ProbabilityBasedPrebookingLogic.install(controller, drtConfig, 1, prebookingSlackS);
            case NONE -> { }
        }
        controller.addOverridingQSimModule(new LineServiceQSimModule(drtConfig, allowOnDemand, enforceMaxWait, mixed,
                requiredCapacity, lineServiceLeadTimeS));
        controller.addOverridingModule(new LineServiceModule(drtConfig));
    }
}

package org.matsim.contrib.drt.extension.flexibleTransit.application.kelheim;

import org.geotools.api.referencing.FactoryException;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.contrib.common.zones.systems.grid.h3.H3GridZoneSystemParams;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransit;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.extension.flexibleTransit.MoiaDvrpLoadType;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsParams;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSetImpl;
import org.matsim.contrib.drt.optimizer.insertion.extensive.ExtensiveInsertionSearchParams;
import org.matsim.contrib.drt.optimizer.rebalancing.RebalancingParams;
import org.matsim.contrib.drt.optimizer.rebalancing.mincostflow.MinCostFlowRebalancingStrategyParams;
import org.matsim.contrib.drt.prebooking.PrebookingParams;
import org.matsim.contrib.drt.prebooking.logic.AdaptivePrebookingLogic;
import org.matsim.contrib.drt.prebooking.logic.ProbabilityBasedPrebookingLogic;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.DrtControlerCreator;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.load.IntegersLoad;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeModule;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.contrib.zone.skims.DvrpTravelTimeMatrixParams;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.matsim.contrib.drt.optimizer.rebalancing.mincostflow.MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EstimatedRelativeDemand;

public class RunKelheim {


    private final static boolean FLEX_TRANSIT = true;
    private final static StopFlexibility STOP_FLEXIBILITY = StopFlexibility.stopNetwork;
    private final static boolean PREBOOKING = true;

    public static final String SCHEDULE_FILE = "";
    public static final String PLANS_FILE =    "";
    public static final String FLEET_FILE =    "";
    public static final String NETWORK_FILE =  "";
    public static final String OUTPUT_PATH =   "";

    /** Submission slack of the prebooking logics in seconds. */
    private static final double PREBOOKING_SLACK = 1800;

    /**
     * How flex transit requests are prebooked.
     * <ul>
     *     <li>{@code ADAPTIVE}: {@link AdaptivePrebookingLogic}, the default of this class.</li>
     *     <li>{@code PROBABILITY}: {@link ProbabilityBasedPrebookingLogic} with probability 1, i.e. every request
     *     30 min before its planned departure. Used in the ABMTrans 2026 runs (see their logfile).</li>
     *     <li>{@code NONE}: no prebooking, requests are submitted at departure.</li>
     * </ul>
     */
    public enum PrebookingLogicType {ADAPTIVE, PROBABILITY, NONE}

    /**
     * Runs the Kelheim flex transit / DRT scenario.
     * <p>
     * Without {@code --config}, the config is built in code as before. With {@code --config}, an existing config (e.g.
     * the {@code output_config.xml} of an earlier run) is loaded instead, so that a run can be repeated with exactly
     * its parameters. Input and output paths can be overridden in both cases.
     */
    public static void main(String[] args) throws CommandLine.ConfigurationException, FactoryException {

        CommandLine cmd = parseArgs(args);

        boolean flexTransit = booleanOption(cmd, "flex-transit", FLEX_TRANSIT);
        boolean prebooking = booleanOption(cmd, "prebooking", PREBOOKING);
        PrebookingLogicType prebookingLogic = prebooking ?
                PrebookingLogicType.valueOf(cmd.getOption("prebooking-logic").orElse("adaptive").toUpperCase()) :
                PrebookingLogicType.NONE;

        final Config config = prepareConfig(cmd, flexTransit);
        DrtWithExtensionsConfigGroup drtConfigGroup = (DrtWithExtensionsConfigGroup) DrtConfigGroup.getSingleModeDrtConfig(config);
        applyFlexOptions(cmd, drtConfigGroup, flexTransit);

        final Controler controller = DrtControlerCreator.createControler(config, false);
        configureFlexTransit(controller, drtConfigGroup, prebookingLogic);
        controller.run();
    }

    /**
     * Builds the config (or loads it with {@code --config}) and applies the path options.
     */
    static Config prepareConfig(CommandLine cmd, boolean flexTransit) throws CommandLine.ConfigurationException {
        final Config config;
        if (cmd.hasOption("config")) {
            config = ConfigUtils.loadConfig(cmd.getOptionStrict("config"),
                    new MultiModeDrtConfigGroup(DrtWithExtensionsConfigGroup::new), new DvrpConfigGroup());
        } else {
            double maxWalkDistance = Double.parseDouble(cmd.getOption("max-walk-distance").orElse("1000")); // in meters
            double rebalancingAlpha = Double.parseDouble(cmd.getOption("rebalancing-alpha").orElse("0.3"));
            double rebalancingBeta = Double.parseDouble(cmd.getOption("rebalancing-beta").orElse("0.3"));
            String rebalancingType = cmd.getOption("rebalancing-type").orElse("EstimatedDemand");
            double beelineDistanceScalingFactor = Double.parseDouble(cmd.getOption("beeline-distance-scaling-factor").orElse("1.0"));
            config = createConfig(flexTransit, maxWalkDistance, rebalancingAlpha, rebalancingBeta, rebalancingType,
                    beelineDistanceScalingFactor);
        }

        DrtConfigGroup drtConfigGroup = DrtConfigGroup.getSingleModeDrtConfig(config);
        cmd.getOption("network").ifPresent(config.network()::setInputFile);
        cmd.getOption("plans").ifPresent(config.plans()::setInputFile);
        cmd.getOption("vehicles").ifPresent(config.vehicles()::setVehiclesFile);
        cmd.getOption("transit-stops").ifPresent(drtConfigGroup::setTransitStopFile);
        cmd.getOption("output").ifPresent(config.controller()::setOutputDirectory);
        // DVRP fleet file (e.g. drt_vehicles.xml.gz of an earlier run); takes precedence over the matsim vehicles
        cmd.getOption("drt-fleet").ifPresent(drtConfigGroup::setVehiclesFile);
        return config;
    }

    static CommandLine parseArgs(String[] args) throws CommandLine.ConfigurationException {
        return new CommandLine.Builder(args).allowOptions(
                "data-path",
                "static-path",
                "output-path",
                "use-moia-cost-function",
                "use-moia-constraints",
                "use-network-change-events",
                "use-dvrp-tt-for-change-events",
                "fleet-filename",
                "use-dvrp-tt-for-change-events",
                "shifts-prefix", // prefix to the default shifts filename. Allows reading a modified shifts file (e.g. scaled up/down shifts)
                "plans-prefix",
                "stops-prefix",
                "fleet-prefix",
                "opfas-prefix",
                "max-walk-distance",
                "h3resolution",
                "max-abs-detour",
                "use-max-abs-detour-constraint",
                "max-rel-detour",
                "use-max-rel-detour-constraint",
                "min-abs-detour",
                "use-min-abs-detour-constraint",
                "detour-scaling-factor",
                "wait-time-factor",
                //repeated insertion stuff
                "use-repeated-selective-insertion",
                "insertion-retry-count",
                // options read below
                "rebalancing-alpha",
                "rebalancing-beta",
                "rebalancing-type",
                "beeline-distance-scaling-factor",
                // config and paths
                "config",
                "network",
                "plans",
                "transit-stops",
                "vehicles",
                "drt-fleet",
                "output",
                // flex transit switches
                "flex-transit",
                "prebooking",
                "prebooking-logic",
                "line-schedule",
                "stop-flexibility",
                "enforce-max-wait"
        ).build();
    }

    private static boolean booleanOption(CommandLine cmd, String name, boolean defaultValue) {
        return Boolean.parseBoolean(cmd.getOption(name).orElse(String.valueOf(defaultValue)));
    }

    /**
     * The config of the ABMTrans 2026 runs, built in code (input paths are left empty).
     */
    public static Config createConfig(boolean flexTransit, double maxWalkDistance, double rebalancingAlpha,
                                      double rebalancingBeta, String rebalancingType,
                                      double beelineDistanceScalingFactor) {

        MultiModeDrtConfigGroup multiModeDrtConfigGroup = new MultiModeDrtConfigGroup(DrtWithExtensionsConfigGroup::new);

        DrtWithExtensionsConfigGroup drtConfigGroup = new DrtWithExtensionsConfigGroup();
        drtConfigGroup.setMode(TransportMode.drt);
        drtConfigGroup.setStopDuration(60.);
        drtConfigGroup.setUseModeFilteredSubnetwork(false);
        drtConfigGroup.setOperationalScheme(DrtConfigGroup.OperationalScheme.stopbased);
        drtConfigGroup.setPlotDetailedCustomerStats(true);
        drtConfigGroup.setIdleVehiclesReturnToDepots(false);
        drtConfigGroup.setNumberOfThreads(Math.min(20, Runtime.getRuntime().availableProcessors()));
        drtConfigGroup.addParameterSet(new ExtensiveInsertionSearchParams());

        H3GridZoneSystemParams zonesParams = new H3GridZoneSystemParams();
        zonesParams.setH3Resolution(7);
        drtConfigGroup.addParameterSet(zonesParams);

        // #####################
        // prebooking

        PrebookingParams prebookingParams = new PrebookingParams();
        prebookingParams.setMaximumPassengerDelay(600);
        prebookingParams.setUnschedulingMode(PrebookingParams.UnschedulingMode.Routing);
        prebookingParams.setScheduleWaitBeforeDrive(true);
        drtConfigGroup.addParameterSet(prebookingParams);

        // #####################

        // #####################
        // rebalancing
        ConfigGroup rebalancing = drtConfigGroup.createParameterSet("rebalancing");
        drtConfigGroup.addParameterSet(rebalancing);
        ((RebalancingParams) rebalancing).setInterval(900);
        ((RebalancingParams) rebalancing).setMaxTimeBeforeIdle(300);
        ((RebalancingParams) rebalancing).setTargetLinkSelection(RebalancingParams.TargetLinkSelection.mostCentral);
        rebalancing.addParameterSet(zonesParams);


        MinCostFlowRebalancingStrategyParams strategyParams = new MinCostFlowRebalancingStrategyParams();
        strategyParams.setTargetAlpha(0.3);
        strategyParams.setTargetBeta(0.3);
        strategyParams.setRebalancingTargetCalculatorType(EstimatedRelativeDemand);
        rebalancing.addParameterSet(strategyParams);

        // #####################

        DrtOptimizationConstraintsParams params = drtConfigGroup.addOrGetDrtOptimizationConstraintsParams();
        DrtOptimizationConstraintsSetImpl constraintsSet = params.addOrGetDefaultDrtOptimizationConstraintsSet();
        //constraintsSet.setMaxWaitTime(flexTransit ? 3600 : 900);
        constraintsSet.setMaxWaitTime(60 * 60);
        constraintsSet.setMaxTravelTimeBeta(flexTransit ? 9999999 : 10 * 60);
        constraintsSet.setMaxDetourBeta(flexTransit ? 9999999 : 10 * 60);
        constraintsSet.setMaxDetourAlpha(flexTransit ? 9999999 : 1.5);
        constraintsSet.setMaxTravelTimeAlpha(flexTransit ? 9999999 : 1.5);
        constraintsSet.setMaxAbsoluteDetour(flexTransit ? 9999999 : 30 * 60);
        constraintsSet.setMinimumAllowedDetour(10 * 60);
        constraintsSet.setMaxWalkDistance(maxWalkDistance);
        constraintsSet.setMaxAllowedPickupDelay(5 * 60);
        //constraintsSet.setRejectRequestIfMaxWaitOrTravelTimeViolated(!flexTransit);
        constraintsSet.setRejectRequestIfMaxWaitOrTravelTimeViolated(true);

        //constraintsSet.setRejectRequestIfMaxWaitOrTravelTimeViolated(tr);


        drtConfigGroup.setTransitStopFile(SCHEDULE_FILE);

        RebalancingParams rebalancingParams = drtConfigGroup.getRebalancingParams().orElseThrow();
        rebalancingParams.setRebalancingMinIdleGap(1800);

        // adjustment of the rebalancing strategy
        MinCostFlowRebalancingStrategyParams rebalancingStrategyParams =
                (MinCostFlowRebalancingStrategyParams) rebalancingParams.getRebalancingStrategyParams();
        rebalancingStrategyParams.setTargetAlpha(rebalancingAlpha);
        rebalancingStrategyParams.setTargetBeta(rebalancingBeta);
        switch (rebalancingType) {
            case "EstimatedDemand":
                rebalancingStrategyParams.setRebalancingTargetCalculatorType(MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EstimatedDemand);
                break;
            case "EstimatedRelativeDemand":
                rebalancingStrategyParams.setRebalancingTargetCalculatorType(MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EstimatedRelativeDemand);
                break;
            case "EqualVehicleDensity":
                rebalancingStrategyParams.setRebalancingTargetCalculatorType(MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EqualVehicleDensity);
                break;
            case "EqualRebalancableVehicleDistribution":
                rebalancingStrategyParams.setRebalancingTargetCalculatorType(MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EqualRebalancableVehicleDistribution);
                break;
            case "EqualVehiclesToPopulationRatio":
                rebalancingStrategyParams.setRebalancingTargetCalculatorType(MinCostFlowRebalancingStrategyParams.RebalancingTargetCalculatorType.EqualVehiclesToPopulationRatio);
                break;
            default:
                throw new IllegalArgumentException("Unknown rebalancing type: " + rebalancingType);
        }

        multiModeDrtConfigGroup.addParameterSet(drtConfigGroup);

        DvrpConfigGroup dvrpConfigGroup = new DvrpConfigGroup();
        DvrpTravelTimeMatrixParams matrixParams = dvrpConfigGroup.getTravelTimeMatrixParams();
        H3GridZoneSystemParams h3Params = (H3GridZoneSystemParams) matrixParams.createParameterSet(H3GridZoneSystemParams.SET_NAME);
        h3Params.setH3Resolution(9);
        matrixParams.addParameterSet(h3Params);
        matrixParams.setMaxNeighborDistance(1000);


        final Config config = ConfigUtils.createConfig(multiModeDrtConfigGroup,
                dvrpConfigGroup);

        config.global().setNumberOfThreads(10);
        config.qsim().setNumberOfThreads(10);
        config.eventsManager().setNumberOfThreads(10);
        config.global().setDefaultDelimiter(",");
        config.global().setCoordinateSystem("EPSG:25832");

        Set<String> modes = new HashSet<>();
        modes.add("drt");
        config.travelTimeCalculator().setAnalyzedModes(modes);

        // scale the walking distance estimation
        Map<String, RoutingConfigGroup.TeleportedModeParams> teleportParams = config.routing().getTeleportedModeParams();
        double beelineDistanceFactor = teleportParams.get("walk").getBeelineDistanceFactor();
        teleportParams.get("walk").setBeelineDistanceFactor(beelineDistanceScalingFactor * beelineDistanceFactor);


        ScoringConfigGroup.ModeParams scoreParams = new ScoringConfigGroup.ModeParams("drt");
        config.scoring().addModeParams(scoreParams);
        ScoringConfigGroup.ModeParams scoreParams2 = new ScoringConfigGroup.ModeParams("walk");
        config.scoring().addModeParams(scoreParams2);

        config.plans().setInputFile(PLANS_FILE);
        config.network().setInputFile(NETWORK_FILE);

        config.qsim().setSimStarttimeInterpretation(QSimConfigGroup.StarttimeInterpretation.onlyUseStarttime);
        config.qsim().setSimEndtimeInterpretation(QSimConfigGroup.EndtimeInterpretation.onlyUseEndtime);
        // 7 days à 24 hrs à 60 min à 60 s plus some overhead of 2 hrs
        config.qsim().setEndTime(26 * 60 * 60);

        final ScoringConfigGroup.ActivityParams origin = new ScoringConfigGroup.ActivityParams("origin");
        origin.setScoringThisActivityAtAll(false);
        config.scoring().addActivityParams(origin);

        final ScoringConfigGroup.ActivityParams destination = new ScoringConfigGroup.ActivityParams("destination");
        destination.setScoringThisActivityAtAll(false);
        config.scoring().addActivityParams(destination);

        final ReplanningConfigGroup.StrategySettings stratSets = new ReplanningConfigGroup.StrategySettings();
        stratSets.setWeight(1);
        stratSets.setStrategyName(DefaultPlanStrategiesModule.DefaultSelector.KeepLastSelected);
        config.replanning().addStrategySettings(stratSets);

        config.controller().setLastIteration(flexTransit ? 0: 1);
        config.controller().setWriteEventsInterval(1);

        config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
        config.controller().setOutputDirectory(OUTPUT_PATH);

        prebookingParams.setUnschedulingMode(flexTransit ? PrebookingParams.UnschedulingMode.Routing: PrebookingParams.UnschedulingMode.StopBased);
        prebookingParams.setAbortRejectedPrebookings(true);
        prebookingParams.setMaximumPassengerDelay(60);

        config.vehicles().setVehiclesFile(FLEET_FILE);

        return config;
    }

    /**
     * Applies the flex options to the {@link FlexibleTransitParams} of the mode. Without {@code --flex-transit}, the set
     * is removed. Otherwise it is created if missing (e.g. a config of a run from before the set existed) with the
     * Kelheim defaults, and options given on the command line override its values.
     */
    static void applyFlexOptions(CommandLine cmd, DrtWithExtensionsConfigGroup drtCfg, boolean flexTransit) {
        if (!flexTransit) {
            drtCfg.getFlexibleTransitParams().ifPresent(drtCfg::removeParameterSet);
            return;
        }
        FlexibleTransitParams params = addKelheimFlexParams(drtCfg);
        cmd.getOption("line-schedule").ifPresent(params::setLineScheduleFile);
        cmd.getOption("stop-flexibility").map(StopFlexibility::valueOf).ifPresent(params::setStopFlexibility);
        cmd.getOption("enforce-max-wait").map(Boolean::parseBoolean).ifPresent(params::setEnforceMaxWait);
    }

    /**
     * The flexible transit parameters of the mode; if missing, added with the Kelheim defaults: lines from the drt transit
     * stop file, {@link StopFlexibility#stopNetwork}.
     */
    public static FlexibleTransitParams addKelheimFlexParams(DrtWithExtensionsConfigGroup drtCfg) {
        return drtCfg.getFlexibleTransitParams().orElseGet(() -> {
            FlexibleTransitParams params = new FlexibleTransitParams()
                    .setLineScheduleFile(drtCfg.getTransitStopFile())
                    .setStopFlexibility(STOP_FLEXIBILITY);
            drtCfg.addParameterSet(params);
            return params;
        });
    }

    /**
     * Adds the load type and, if the mode has {@link FlexibleTransitParams}, prebooking and the line service modules.
     * Prebooking is installed for flex transit runs only, as in the ABMTrans 2026 runs.
     */
    public static void configureFlexTransit(Controler controller, DrtWithExtensionsConfigGroup drtConfigGroup,
                                            PrebookingLogicType prebookingLogic) {
        controller.addOverridingModule(new AbstractDvrpModeModule(drtConfigGroup.getMode()) {
            @Override
            public void install() {
                bindModal(DvrpLoadType.class).toInstance(new MoiaDvrpLoadType());
            }
        });

        if (drtConfigGroup.getFlexibleTransitParams().isPresent()) {
            switch (prebookingLogic) {
                case ADAPTIVE -> AdaptivePrebookingLogic.install(controller, drtConfigGroup, PREBOOKING_SLACK);
                case PROBABILITY -> ProbabilityBasedPrebookingLogic.install(controller, drtConfigGroup, 1, PREBOOKING_SLACK);
                case NONE -> { }
            }

            IntegersLoad minimumRequiredCapacityForLineService = new MoiaDvrpLoadType().getLoad(1, 0);
            FlexibleTransit.install(controller, drtConfigGroup, minimumRequiredCapacityForLineService);
        }
    }
}

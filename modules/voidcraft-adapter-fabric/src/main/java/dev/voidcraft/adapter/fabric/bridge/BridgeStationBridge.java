package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.application.station.CourseKeeping;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * The one mutable seam a Fabric block entity in this module is allowed to reach into
 * {@code voidcraft-bootstrap}'s runtime.
 *
 * <p>Blocks and block entities are ordinary Fabric singletons instantiated once at class-load
 * time; they cannot be constructor-injected with the per-server-start {@link StationGateway} the
 * composition root builds. This static holder is the accepted alternative
 * {@code VsShipAdapter.attachTo(MinecraftServer)} already establishes elsewhere in this codebase:
 * the composition root sets it in {@code startRuntime} and clears it in {@code stopRuntime}, and
 * every accessor here is a bounded read of whatever is currently live rather than a place to cache
 * ship or crew state of its own.
 */
public final class BridgeStationBridge {

    private static volatile StationGateway gateway;
    private static volatile BridgeStatusSource statusSource;
    private static volatile SimulationClock clock;
    private static volatile TacticalFireFeedback fireFeedback;
    private static volatile CourseKeeping courseKeeping;
    private static volatile dev.voidcraft.application.computer.ShipComputerSeats shipComputers;
    private static volatile java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.hullfield.HullFieldReport>> defenseViews;
    private static volatile java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.automation.AutomationConsoleView> automationViews;
    private static volatile java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.environment.EnvironmentReadout>> environmentViews;
    private static volatile java.util.function.BiFunction<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.navigation.NavMapRequest, dev.voidcraft.contract.navigation.NavMapView> navMaps;

    private BridgeStationBridge() {
    }

    /**
     * Installs this tick's authority. Called once per server start.
     *
     * @param installedGateway the station gateway
     * @param installedStatusSource the status callback
     */
    public static void install(StationGateway installedGateway, BridgeStatusSource installedStatusSource) {
        gateway = Objects.requireNonNull(installedGateway, "installedGateway");
        statusSource = Objects.requireNonNull(installedStatusSource, "installedStatusSource");
    }

    /**
     * Installs the clock that turns a server tick into the Voidcraft tick a console stamps with.
     * Called once per server start.
     *
     * @param installedClock this server run's simulation clock
     */
    public static void installClock(SimulationClock installedClock) {
        clock = Objects.requireNonNull(installedClock, "installedClock");
    }

    /**
     * Installs where a Tactical console reports the presses it answered itself (ADR-0067). Called
     * once per server start.
     *
     * @param installedFeedback the feedback sink
     */
    public static void installFireFeedback(TacticalFireFeedback installedFeedback) {
        fireFeedback = Objects.requireNonNull(installedFeedback, "installedFeedback");
    }

    /**
     * Installs what keeps a course flying when a Helm's pilot stands up (ADR-0091). Called once per
     * server start.
     *
     * @param installedKeeping the course keeper
     */
    public static void installCourseKeeping(CourseKeeping installedKeeping) {
        courseKeeping = Objects.requireNonNull(installedKeeping, "installedKeeping");
    }

    /**
     * Installs each ship's own computer seat (ADR-0141 D1), through which her computer acts. Called once per server
     * start.
     *
     * @param installedSeats the seats
     */
    public static void installShipComputers(dev.voidcraft.application.computer.ShipComputerSeats installedSeats) {
        shipComputers = Objects.requireNonNull(installedSeats, "installedSeats");
    }

    /**
     * The live ship computer seats, when a server is running.
     *
     * @return the seats, empty between server runs
     */
    public static Optional<dev.voidcraft.application.computer.ShipComputerSeats> shipComputers() {
        return Optional.ofNullable(shipComputers);
    }

    /**
     * Installs what an Automation Console's seat is shown (ADR-0147): one ship's own automation, built on the server.
     * Called once per server start.
     *
     * @param installedViews the projector
     */
    public static void installAutomationViews(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.automation.AutomationConsoleView> installedViews) {
        automationViews = Objects.requireNonNull(installedViews, "installedViews");
    }

    /**
     * Installs what a Helm seat's navigation map is shown (Issue #42, ADR-0169 D7): one ship's charts projected for
     * one request, built on the server. Called once per server start.
     *
     * @param installedMaps the projector
     */
    public static void installNavMaps(java.util.function.BiFunction<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.navigation.NavMapRequest, dev.voidcraft.contract.navigation.NavMapView>
            installedMaps) {
        navMaps = Objects.requireNonNull(installedMaps, "installedMaps");
    }

    /**
     * @return the Helm map projector, empty between server runs or when navigation did not start
     */
    public static Optional<java.util.function.BiFunction<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.navigation.NavMapRequest, dev.voidcraft.contract.navigation.NavMapView>>
            navMaps() {
        return Optional.ofNullable(navMaps);
    }

    /**
     * Installs what a Defense Console's seat is shown (ADR-0148): one ship's hull field report, built on the server.
     * Called once per server start.
     *
     * @param installedViews the report source
     */
    /** ADR-0180: the environment each ship's consoles and computer read. */
    public static void installEnvironmentViews(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.environment.EnvironmentReadout>> installedViews) {
        environmentViews = Objects.requireNonNull(installedViews, "installedViews");
    }

    /** The installed environment views, empty between server runs. */
    public static Optional<java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.environment.EnvironmentReadout>>> environmentViews() {
        return Optional.ofNullable(environmentViews);
    }

    public static void installDefenseViews(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.hullfield.HullFieldReport>> installedViews) {
        defenseViews = Objects.requireNonNull(installedViews, "installedViews");
    }

    /**
     * The live Defense Console report source, when a server is running.
     *
     * @return the source, empty between server runs
     */
    public static Optional<java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            Optional<dev.voidcraft.model.hullfield.HullFieldReport>>> defenseViews() {
        return Optional.ofNullable(defenseViews);
    }

    /**
     * The live Automation Console projector, when a server is running.
     *
     * @return the projector, empty between server runs
     */
    public static Optional<java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.automation.AutomationConsoleView>> automationViews() {
        return Optional.ofNullable(automationViews);
    }

    /**
     * The live course keeper, when a server is running.
     *
     * @return the keeper, empty between server runs
     */
    public static Optional<CourseKeeping> courseKeeping() {
        return Optional.ofNullable(courseKeeping);
    }

    /**
     * The live fire-feedback sink, when a server is running.
     *
     * @return the sink, empty between server runs
     */
    public static Optional<TacticalFireFeedback> fireFeedback() {
        return Optional.ofNullable(fireFeedback);
    }

    /**
     * The Voidcraft tick a console acting now stamps its press, seat or unbind with.
     *
     * <p>ADR-0059: while {@code /voidcraftdev timescale} has slowed the simulation, the Voidcraft
     * tick trails the server's, and a lease or session stamped with the raw server tick would sit
     * in the gateway's future. With no clock installed, and at the default scale, this is the
     * server tick unchanged.
     *
     * @param serverTick the server's own tick counter
     * @return the Voidcraft tick, at least one
     */
    public static TickStamp simulationTick(long serverTick) {
        SimulationClock installed = clock;
        long tick = installed == null ? serverTick : installed.simulationTick(serverTick);
        return new TickStamp(Math.max(1L, tick));
    }

    /** Clears the installed authority. Called on server stop. */
    public static void uninstall() {
        TacticalFleetChannel.clear();
        gateway = null;
        statusSource = null;
        clock = null;
        fireFeedback = null;
        courseKeeping = null;
        shipComputers = null;
        automationViews = null;
        navMaps = null;
        defenseViews = null;
        environmentViews = null;
        // The diagnostics suppressor remembers each console's last reported cause so a re-derived
        // binding does not log twenty identical lines a second. Those memories belong to one server
        // run: an integrated client starts a second world in the same JVM, and a console whose
        // first outcome there matched its last outcome in the previous world would be silent
        // exactly when a developer most wants to see it.
        BridgeStationDiagnostics.reset();
    }

    /**
     * The live station gateway, when a server is running.
     *
     * @return the gateway, empty between server runs
     */
    public static Optional<StationGateway> gateway() {
        return Optional.ofNullable(gateway);
    }

    /**
     * The live status callback, when a server is running.
     *
     * @return the callback, empty between server runs
     */
    public static Optional<BridgeStatusSource> statusSource() {
        return Optional.ofNullable(statusSource);
    }
}

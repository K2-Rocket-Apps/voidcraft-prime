package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.application.station.StationGateway;
import java.util.Objects;
import java.util.Optional;

/**
 * The one mutable seam a placed power block's block entity is allowed to reach into
 * {@code voidcraft-bootstrap}'s runtime.
 *
 * <p>Same shape as {@code dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge} and
 * {@code dev.voidcraft.adapter.fabric.repair.RepairInteractionBridge}: a block entity is an
 * ordinary Fabric singleton instantiated once at class-load time and cannot be
 * constructor-injected with the per-server-start status source the composition root builds. The
 * composition root installs this in {@code startRuntime} and clears it in {@code stopRuntime}.
 *
 * <p>Carries its own {@link StationGateway} reference, alongside {@code
 * dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge}'s copy of the same gateway, rather than
 * making a placed power block's block entity reach into the station package for a capability that
 * has nothing to do with bridge consoles: {@link StationGateway#siteOfPlacedBlock} is a general
 * "which ship owns this placed block" lookup, and a caller outside the station package should not
 * have to import a station-named singleton to reach it.
 */
public final class PowerBlockBridge {

    private static volatile StationGateway gateway;
    private static volatile PowerBlockStatusSource statusSource;

    private PowerBlockBridge() {
    }

    /**
     * Installs this server run's authoritative ship locator and power-block status source.
     *
     * @param installedGateway the station gateway, for {@link StationGateway#siteOfPlacedBlock}
     * @param installedStatusSource the status callback
     */
    public static void install(StationGateway installedGateway, PowerBlockStatusSource installedStatusSource) {
        gateway = Objects.requireNonNull(installedGateway, "installedGateway");
        statusSource = Objects.requireNonNull(installedStatusSource, "installedStatusSource");
    }

    /** Clears the installed gateway and status source. Called on server stop. */
    public static void uninstall() {
        gateway = null;
        statusSource = null;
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
     * The live status source, when a server is running.
     *
     * @return the callback, empty between server runs
     */
    public static Optional<PowerBlockStatusSource> statusSource() {
        return Optional.ofNullable(statusSource);
    }
}

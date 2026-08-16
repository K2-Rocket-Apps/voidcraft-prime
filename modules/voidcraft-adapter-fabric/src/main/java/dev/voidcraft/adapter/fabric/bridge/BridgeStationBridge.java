package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.application.station.StationGateway;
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

    /** Clears the installed authority. Called on server stop. */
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
     * The live status callback, when a server is running.
     *
     * @return the callback, empty between server runs
     */
    public static Optional<BridgeStatusSource> statusSource() {
        return Optional.ofNullable(statusSource);
    }
}

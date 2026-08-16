package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.DevCommandGateway;
import java.util.Objects;
import java.util.Optional;

/**
 * The one mutable seam the developer command tree is allowed to reach into
 * {@code voidcraft-bootstrap}'s runtime.
 *
 * <p>Mirrors {@code BridgeStationBridge} exactly, for the same reason: the composition root sets
 * this in {@code startRuntime} and clears it in {@code stopRuntime}, and the command tree's
 * executors read whatever is currently live rather than caching anything of their own.
 */
public final class DevCommandBridge {

    private static volatile DevCommandGateway gateway;

    private DevCommandBridge() {
    }

    /**
     * Installs this server run's gateway. Called once per server start, only when the developer
     * command suite is enabled.
     *
     * @param installedGateway the live gateway
     */
    public static void install(DevCommandGateway installedGateway) {
        gateway = Objects.requireNonNull(installedGateway, "installedGateway");
    }

    /** Clears the installed gateway. Called on server stop. */
    public static void uninstall() {
        gateway = null;
    }

    /**
     * The live gateway, when a server is running with the developer command suite enabled.
     *
     * @return the gateway, empty otherwise
     */
    public static Optional<DevCommandGateway> gateway() {
        return Optional.ofNullable(gateway);
    }
}

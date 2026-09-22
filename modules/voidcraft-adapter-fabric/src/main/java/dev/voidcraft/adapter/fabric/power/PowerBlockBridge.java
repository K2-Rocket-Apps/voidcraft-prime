package dev.voidcraft.adapter.fabric.power;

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
 */
public final class PowerBlockBridge {

    private static volatile PowerBlockStatusSource statusSource;

    private PowerBlockBridge() {
    }

    /**
     * Installs this server run's authoritative power-block status source.
     *
     * @param installedStatusSource the status callback
     */
    public static void install(PowerBlockStatusSource installedStatusSource) {
        statusSource = Objects.requireNonNull(installedStatusSource, "installedStatusSource");
    }

    /** Clears the installed status source. Called on server stop. */
    public static void uninstall() {
        statusSource = null;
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

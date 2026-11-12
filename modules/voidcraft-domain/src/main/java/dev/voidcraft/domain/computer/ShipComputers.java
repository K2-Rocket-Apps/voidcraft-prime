package dev.voidcraft.domain.computer;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerCoreRatings;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Whether a ship's computer works (ADR-0136 D2).
 *
 * <p>Answered from the component index and the last power allocation when it is asked; nothing is kept, so the
 * answer can never be staler than the solve it reads, and a restart that rediscovers the same blocks under the same
 * solve gives the same answer. One question costs one pass over that ship's cores, capped at
 * {@value ComputerCoreRatings#MAX_CORES_CONSIDERED}. A client's claim about the computer is never consulted.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipComputers {

    private final ComponentRegistry components;
    private final ComputerPowerPort power;
    private final BooleanSupplier enabled;

    /**
     * @param components the authoritative component index
     * @param power whether a core was served watts
     * @param enabled whether the server's operator allows Lumen at all
     */
    public ShipComputers(ComponentRegistry components, ComputerPowerPort power, BooleanSupplier enabled) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
        this.enabled = Objects.requireNonNull(enabled, "enabled");
    }

    /**
     * Whether a core can run at all, before power.
     *
     * @param core its component
     * @return true while it has integrity and is not destroyed or knocked out
     */
    public static boolean inService(ComponentRecord core) {
        return core.health().isIntact()
                && core.operatingState() != ComponentOperatingState.DESTROYED
                && core.operatingState() != ComponentOperatingState.INOPERATIVE;
    }

    /**
     * One ship's computer, now.
     *
     * @param ship the ship
     * @return its status
     */
    public ComputerStatus statusOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!enabled.getAsBoolean()) {
            return ComputerStatus.DISABLED;
        }
        List<ComponentRecord> records = components.byCapability(ship, ComputerCoreTypes.CORE_CAPABILITY);
        int cores = 0;
        int inService = 0;
        int served = 0;
        int bestServed = -1;
        int bestInService = 0;
        for (ComponentRecord record : records) {
            if (cores >= ComputerCoreRatings.MAX_CORES_CONSIDERED) {
                break;
            }
            if (!ComputerCoreTypes.isCore(record)) {
                continue;
            }
            cores++;
            if (!inService(record)) {
                continue;
            }
            inService++;
            int health = healthPermille(record);
            bestInService = Math.max(bestInService, health);
            if (power.powered(ship, record.key())) {
                served++;
                bestServed = Math.max(bestServed, health);
            }
        }
        if (cores == 0) {
            return ComputerStatus.NO_CORE;
        }
        if (inService == 0) {
            return new ComputerStatus(ComputerAvailability.DESTROYED, cores, 0, 0, 0);
        }
        if (served == 0) {
            return new ComputerStatus(ComputerAvailability.UNPOWERED, cores, inService, 0, bestInService);
        }
        return new ComputerStatus(ComputerAvailability.OPERATIONAL, cores, inService, served, bestServed);
    }

    private static int healthPermille(ComponentRecord record) {
        int maximum = record.health().maximum();
        if (maximum <= 0) {
            return 0;
        }
        return (int) Math.min(1000L, (long) record.health().current() * 1000L / maximum);
    }
}

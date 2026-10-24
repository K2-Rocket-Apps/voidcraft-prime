package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerStatus;
import java.util.Objects;

/**
 * What a player is told about their ship's computer (ADR-0136 D2): the same facts {@link ComputerStatus} holds, for
 * the one ship the server says they are aboard. It names no ship, component or cell.
 *
 * @param aboard whether the server places the player aboard a ship at all
 * @param availability the computer's availability; {@link ComputerAvailability#NO_CORE} when not aboard
 * @param cores how many cores the ship carries
 * @param inService how many of them are in service
 * @param served how many in-service cores are served power
 * @param healthPermille the serving core's health, in thousandths
 */
public record ComputerView(boolean aboard, ComputerAvailability availability, int cores, int inService, int served,
        int healthPermille) {

    /** The player is not aboard any ship. */
    public static final ComputerView NOT_ABOARD = new ComputerView(false, ComputerAvailability.NO_CORE, 0, 0, 0, 0);

    public ComputerView {
        Objects.requireNonNull(availability, "availability");
        if (cores < 0 || cores > 255 || inService < 0 || inService > cores || served < 0 || served > inService) {
            throw new IllegalArgumentException("core counts out of range");
        }
        if (healthPermille < 0 || healthPermille > 1000) {
            throw new IllegalArgumentException("health permille out of range");
        }
        if (!aboard && availability != ComputerAvailability.NO_CORE && availability != ComputerAvailability.DISABLED) {
            throw new IllegalArgumentException("a player not aboard has no computer to describe");
        }
    }

    /**
     * The view of one ship's status.
     *
     * @param status the server's status
     * @return the view
     */
    public static ComputerView of(ComputerStatus status) {
        return new ComputerView(true, status.availability(), Math.min(255, status.cores()),
                Math.min(255, status.inService()), Math.min(255, status.served()), status.bestHealthPermille());
    }

    /**
     * Whether Lumen may answer on this ship.
     *
     * @return true when aboard and operational
     */
    public boolean operational() {
        return aboard && availability.operational();
    }
}

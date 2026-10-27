package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerStatus;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * What a player is told about their ship's computer (ADR-0136 D2): the same facts {@link ComputerStatus} holds, for
 * the one ship the server says they are aboard, and which computer that is (ADR-0141 D4).
 *
 * <p>{@code computer} is an opaque number the server derives from the ship, the same for every player and every visit,
 * so a client can keep each ship's conversation apart; it is never a key the server resolves anything by, and a call
 * that names a computer the caller is no longer bound to is refused rather than redirected. {@code shipName} is words
 * for the player to read. Neither names a component or a cell.
 *
 * @param aboard whether the server places the player aboard a ship at all
 * @param availability the computer's availability; {@link ComputerAvailability#NO_CORE} when not aboard
 * @param cores how many cores the ship carries
 * @param inService how many of them are in service
 * @param served how many in-service cores are served power
 * @param healthPermille the serving core's health, in thousandths
 * @param computer which ship's computer this is, positive when aboard and zero when not
 * @param shipName the ship's name as her crew reads it, empty when not aboard
 */
public record ComputerView(boolean aboard, ComputerAvailability availability, int cores, int inService, int served,
        int healthPermille, long computer, String shipName) {

    /** The longest ship name, in UTF-8 bytes. */
    public static final int MAX_SHIP_NAME_BYTES = 64;

    /** The player is not aboard any ship. */
    public static final ComputerView NOT_ABOARD = new ComputerView(false, ComputerAvailability.NO_CORE, 0, 0, 0, 0,
            0L, "");

    public ComputerView {
        Objects.requireNonNull(availability, "availability");
        Objects.requireNonNull(shipName, "shipName");
        if (cores < 0 || cores > 255 || inService < 0 || inService > cores || served < 0 || served > inService) {
            throw new IllegalArgumentException("core counts out of range");
        }
        if (healthPermille < 0 || healthPermille > 1000) {
            throw new IllegalArgumentException("health permille out of range");
        }
        if (!aboard && availability != ComputerAvailability.NO_CORE && availability != ComputerAvailability.DISABLED
                && availability != ComputerAvailability.MATCH) {
            throw new IllegalArgumentException("a player not aboard has no computer to describe");
        }
        if (aboard != computer > 0) {
            throw new IllegalArgumentException("a computer is named exactly when the player is aboard");
        }
        if (!aboard && !shipName.isEmpty()) {
            throw new IllegalArgumentException("a player not aboard has no ship to name");
        }
        if (shipName.getBytes(StandardCharsets.UTF_8).length > MAX_SHIP_NAME_BYTES) {
            throw new IllegalArgumentException("ship name too long");
        }
    }

    /**
     * The view of one ship's status.
     *
     * @param status the server's status
     * @param computer which ship's computer, positive
     * @param shipName the ship's name, at most {@link #MAX_SHIP_NAME_BYTES} bytes once cut by {@link #nameOf}
     * @return the view
     */
    public static ComputerView of(ComputerStatus status, long computer, String shipName) {
        return new ComputerView(true, status.availability(), Math.min(255, status.cores()),
                Math.min(255, status.inService()), Math.min(255, status.served()), status.bestHealthPermille(),
                computer, nameOf(shipName));
    }

    /**
     * A ship's name cut to what the wire carries, at a character boundary.
     *
     * @param name the name
     * @return at most {@link #MAX_SHIP_NAME_BYTES} bytes of it
     */
    public static String nameOf(String name) {
        String trimmed = Objects.requireNonNull(name, "name").strip();
        while (trimmed.getBytes(StandardCharsets.UTF_8).length > MAX_SHIP_NAME_BYTES) {
            trimmed = trimmed.substring(0, trimmed.offsetByCodePoints(trimmed.length(), -1));
        }
        return trimmed;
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

package dev.voidcraft.contract.power;

import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * What an Engineering console's power panel shows its own seat: the breakers, the batteries and the life support
 * lock. Sent on {@code voidcraft:power_panel_view} only to a player whose open menu is that console.
 *
 * @param ship the ship it describes
 * @param autoMode emergency power's mode
 * @param breakers at most {@link #MAX_BREAKERS}, numbered as the ship computer and the Automation Console number them
 * @param breakersOmitted breakers aboard beyond the list
 * @param stored watt-ticks stored on the whole ship
 * @param capacity watt-ticks the whole ship can store
 * @param reserve watt-ticks of the capacity kept for life support alone: with the lock off, no other load draws a
 *     battery below its share of it, so the ship goes dark at this much stored
 * @param chargeWatts watts going into storage this tick
 * @param dischargeWatts watts coming out of storage this tick
 * @param lock the life support lock
 */
public record PowerPanelReport(ShipKey ship, EmergencyPowerMode autoMode, List<Breaker> breakers, int breakersOmitted,
        long stored, long capacity, long reserve, int chargeWatts, int dischargeWatts, Lock lock) {

    /** The most breakers listed, as many as the ship computer numbers. */
    public static final int MAX_BREAKERS = 32;
    /** The longest label, in UTF-8 bytes. */
    public static final int MAX_LABEL_BYTES = 32;

    public PowerPanelReport {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(autoMode, "autoMode");
        Objects.requireNonNull(lock, "lock");
        breakers = List.copyOf(breakers);
        if (breakers.size() > MAX_BREAKERS) {
            throw new IllegalArgumentException("at most " + MAX_BREAKERS + " breakers, got " + breakers.size());
        }
        if (breakersOmitted < 0 || stored < 0 || capacity < 0 || chargeWatts < 0 || dischargeWatts < 0) {
            throw new IllegalArgumentException("counts and energies must not be negative");
        }
        if (reserve < 0 || reserve > capacity) {
            throw new IllegalArgumentException("reserve " + reserve + " outside 0 to " + capacity);
        }
    }

    /**
     * One breaker.
     *
     * @param number 1 first
     * @param cell its ship-local cell
     * @param label the room it stands in, empty when not known
     * @param closed whether it conducts
     * @param damaged damaged or unavailable
     * @param autoMayUse Auto is on and no crew order or trip has taken it from Auto
     * @param tie Auto counts it as a tie between two networks
     * @param lastBy who last moved it
     */
    public record Breaker(int number, BlockCell cell, String label, boolean closed, boolean damaged,
            boolean autoMayUse, boolean tie, BreakerMover lastBy) {
        public Breaker {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(lastBy, "lastBy");
            if (number < 1 || number > 255) {
                throw new IllegalArgumentException("breaker number 1 to 255, got " + number);
            }
            if (label.getBytes(StandardCharsets.UTF_8).length > MAX_LABEL_BYTES) {
                throw new IllegalArgumentException("label over " + MAX_LABEL_BYTES + " bytes: " + label);
            }
        }
    }

    /** Why the lock is on. The ordinals are the wire values; append only. */
    public enum LockCause {
        NONE, OUT_OF_THE_FIGHT, NO_GENERATION, CRITICAL_AIR_SHORT
    }

    /**
     * The life support lock.
     *
     * @param on at least one network's batteries feed only air
     * @param offOrdered the crew turned it off; it holds off until power returns
     * @param recovering generation is back and the lock is counting down to release
     * @param secondsLeft seconds the locked batteries would feed every working life support unit at its full draw,
     *     after what a plant still gives it; 0 when off, {@link #UNTIMED} when no locked battery would be drawn on
     * @param lockedNetworks how many networks are locked
     * @param cause why
     */
    public record Lock(boolean on, boolean offOrdered, boolean recovering, int secondsLeft, int lockedNetworks,
            LockCause cause) {
        /** The clock when the lock is on but a plant carries the air, so no battery is feeding it. */
        public static final int UNTIMED = Integer.MAX_VALUE;
        /** No lock. */
        public static final Lock OFF = new Lock(false, false, false, 0, 0, LockCause.NONE);

        public Lock {
            Objects.requireNonNull(cause, "cause");
            if (secondsLeft < 0 || lockedNetworks < 0 || lockedNetworks > 255) {
                throw new IllegalArgumentException("seconds or network count out of range");
            }
        }
    }

    /**
     * Shortens a room name to fit the label's byte limit, never splitting a character.
     *
     * @param name the name
     * @return at most {@link #MAX_LABEL_BYTES} bytes of it
     */
    public static String label(String name) {
        String text = Objects.requireNonNull(name, "name");
        while (text.getBytes(StandardCharsets.UTF_8).length > MAX_LABEL_BYTES) {
            text = text.substring(0, text.offsetByCodePoints(text.length(), -1));
        }
        return text;
    }
}

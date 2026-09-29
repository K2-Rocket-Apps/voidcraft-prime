package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * The Tactical console's tractor keys (Issue #276, tractor T4; ADR-0072 D8): which button id asks which
 * emitter to hold, pull, push, let go, or work weaker or harder.
 *
 * <p>The Tractor page has six keys for each of the emitters a readiness report carries
 * ({@link TacticalReadinessProjection#MAXIMUM_TRACTORS}, T1 and T2), in the negative range the bank keys
 * left free below {@link TacticalBankButtons#LOWEST}: T1's are {@code -109} (hold) to {@code -114}
 * (stronger), T2's {@code -115} to {@code -120}, in {@link Key} order. {@code TacticalButtonIdTest} pins
 * them, and {@code -121} to {@code -128} stay free. A key's id is all the server reads: the slot and the
 * key.
 *
 * <p>What a press asks for is {@link TractorPresets}'s answer, the one mapping a person, a script and an
 * AI all press through. A mode key names the emitter in that slot and aims at the pressing seat's own
 * designation when it has one, down the emitter's axis when it has none; the envelope carries only that
 * choice, never a ship. A strength key steps the emitter's own current setting, read on the server, by
 * {@link TractorPresets#STRENGTH_STEP_PERMILLE}.
 */
public final class TacticalTractorButtons {

    /** One emitter's keys, in id order. */
    public enum Key {
        /** Hold the target where it is. */
        HOLD(Optional.of(TractorMode.HOLD), 0),
        /** Reel it in. */
        PULL(Optional.of(TractorMode.PULL), 0),
        /** Push it clear. */
        PUSH(Optional.of(TractorMode.PUSH), 0),
        /** Let go. */
        RELEASE(Optional.of(TractorMode.RELEASE), 0),
        /** One step weaker. */
        WEAKER(Optional.empty(), -1),
        /** One step stronger. */
        STRONGER(Optional.empty(), 1);

        private final Optional<TractorMode> mode;
        private final int step;

        Key(Optional<TractorMode> mode, int step) {
            this.mode = mode;
            this.step = step;
        }

        /** @return the mode this key asks for, empty for a strength key */
        public Optional<TractorMode> mode() {
            return mode;
        }

        /** @return the strength steps this key moves, 0 for a mode key */
        public int step() {
            return step;
        }
    }

    /** How many emitters have keys: the rows a readiness report carries. */
    public static final int SLOTS = TacticalReadinessProjection.MAXIMUM_TRACTORS;

    /** How many keys each emitter has. */
    public static final int KEYS_PER_SLOT = Key.values().length;

    /** T1's hold key, the highest tractor id: the first below the lowest bank key. */
    public static final int FIRST = TacticalBankButtons.LOWEST - 1;

    /** The lowest id this class answers. */
    public static final int LOWEST = FIRST - (SLOTS * KEYS_PER_SLOT - 1);

    private TacticalTractorButtons() {
    }

    /**
     * One key's id.
     *
     * @param slot the emitter slot, 1 to {@value #SLOTS}
     * @param key the key
     * @return its id
     */
    public static int id(int slot, Key key) {
        Objects.requireNonNull(key, "key");
        if (slot < 1 || slot > SLOTS) {
            throw new IllegalArgumentException("the Tractor page has keys for slots 1.." + SLOTS + ", got " + slot);
        }
        return FIRST - ((slot - 1) * KEYS_PER_SLOT + key.ordinal());
    }

    /**
     * What one id names.
     *
     * @param buttonId the pressed id
     * @return the slot and key, empty for any id that is not a tractor key
     */
    public static Optional<Pressed> keyOf(int buttonId) {
        if (buttonId > FIRST || buttonId < LOWEST) {
            return Optional.empty();
        }
        int offset = FIRST - buttonId;
        return Optional.of(new Pressed(offset / KEYS_PER_SLOT + 1, Key.values()[offset % KEYS_PER_SLOT]));
    }

    /**
     * The envelope body one press asks for, decided on the server.
     *
     * @param buttonId the pressed id
     * @param source the server's bridge status
     * @param session the pressing seat's session
     * @param ship the seat's own ship
     * @param role the seat's role
     * @return the body or a named refusal; empty when the id is not a tractor key
     */
    public static Optional<TacticalFirePresets.Press> pressFor(
            int buttonId, BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        return keyOf(buttonId).map(pressed -> {
            if (pressed.key().mode().isPresent()) {
                return TractorPresets.mode(source, session, ship, role, pressed.slot(), pressed.key().mode().get());
            }
            int current = source.tractorStrengthPermille(ship, pressed.slot())
                    .orElse(TractorEmitterExtension.MAX_STRENGTH_PERMILLE);
            return TractorPresets.strength(source, ship, pressed.slot(),
                    current + pressed.key().step() * TractorPresets.STRENGTH_STEP_PERMILLE);
        });
    }

    /**
     * One pressed tractor key.
     *
     * @param slot the emitter slot, 1 to {@value #SLOTS}
     * @param key which key
     */
    public record Pressed(int slot, Key key) {
        public Pressed {
            Objects.requireNonNull(key, "key");
        }
    }
}

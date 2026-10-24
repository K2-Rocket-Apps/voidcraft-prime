package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * The Tactical console's tractor keys (Issue #276, tractor T4; ADR-0072 D8; ADR-0081): which button id asks
 * which emitter to hold, pull, push, let go, work weaker or harder, tow, dock, or tow shorter or longer.
 *
 * <p>The Tractor page has ten keys for each of the emitters a readiness report carries
 * (T1 and T2), in the negative range the bank keys
 * left free below {@link TacticalBankButtons#LOWEST}. The first six of each emitter's keys are the first
 * block: T1's are {@code -109} (hold) to {@code -114} (stronger), T2's {@code -115} to {@code -120}, in
 * {@link Key} order. The last four came later (ADR-0081) and are the second block, so the first block's ids
 * never moved: T1's {@code -121} (tow) to {@code -124} (longer), T2's {@code -125} to {@code -128}.
 * {@code TacticalButtonIdTest} pins them all. A key's id is all the server reads: the slot and the key.
 *
 * <p>What a press asks for is {@link TractorPresets}'s answer, the one mapping a person, a script and an
 * AI all press through. A mode key names the emitter in that slot and aims at the pressing seat's own
 * designation when it has one, down the emitter's axis when it has none; the envelope carries only that
 * choice, never a ship. A strength key is a step of {@link TractorPresets#STRENGTH_STEP_PERMILLE}, and a
 * tow length key a step of {@link TractorPresets#TOW_STEP_METRES}, applied to the emitter's own setting when
 * the command drains, so two presses before one drain are two steps.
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
        WEAKER(Optional.empty(), -1, 0),
        /** One step stronger. */
        STRONGER(Optional.empty(), 1, 0),
        /** Keep the target on a tether at the tow length. */
        TOW(Optional.of(TractorMode.TOW), 0, 0),
        /** Lead the target to this ship's dock point. */
        DOCK(Optional.of(TractorMode.DOCK), 0, 0),
        /** One tow length step shorter. */
        SHORTER(Optional.empty(), 0, -1),
        /** One tow length step longer. */
        LONGER(Optional.empty(), 0, 1);

        private final Optional<TractorMode> mode;
        private final int step;
        private final int lengthStep;

        Key(Optional<TractorMode> mode, int step) {
            this(mode, step, 0);
        }

        Key(Optional<TractorMode> mode, int step, int lengthStep) {
            this.mode = mode;
            this.step = step;
            this.lengthStep = lengthStep;
        }

        /** @return the mode this key asks for, empty for a strength or tow length key */
        public Optional<TractorMode> mode() {
            return mode;
        }

        /** @return the strength steps this key moves, 0 for any other key */
        public int step() {
            return step;
        }

        /** @return the tow length steps this key moves, 0 for any other key */
        public int lengthStep() {
            return lengthStep;
        }
    }

    /** Key IDs encode a two-emitter page; Operations maps those IDs to T3-T6 on the server. */
    public static final int SLOTS = TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS;

    /** How many keys each emitter has. */
    public static final int KEYS_PER_SLOT = Key.values().length;

    /** How many of each emitter's keys are in the first block: Hold to Stronger (Issue #276). */
    public static final int FIRST_BLOCK_KEYS = Key.TOW.ordinal();

    /** How many are in the second block: Tow to Longer (ADR-0081). */
    public static final int SECOND_BLOCK_KEYS = KEYS_PER_SLOT - FIRST_BLOCK_KEYS;

    /** T1's hold key, the highest tractor id: the first below the lowest bank key. */
    public static final int FIRST = TacticalBankButtons.LOWEST - 1;

    /** T1's tow key, the first id below the first block. */
    public static final int SECOND_FIRST = FIRST - SLOTS * FIRST_BLOCK_KEYS;

    /** The lowest id this class answers. */
    public static final int LOWEST = SECOND_FIRST - (SLOTS * SECOND_BLOCK_KEYS - 1);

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
        if (key.ordinal() < FIRST_BLOCK_KEYS) {
            return FIRST - ((slot - 1) * FIRST_BLOCK_KEYS + key.ordinal());
        }
        return SECOND_FIRST - ((slot - 1) * SECOND_BLOCK_KEYS + key.ordinal() - FIRST_BLOCK_KEYS);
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
        if (buttonId > SECOND_FIRST) {
            int offset = FIRST - buttonId;
            return Optional.of(new Pressed(offset / FIRST_BLOCK_KEYS + 1, Key.values()[offset % FIRST_BLOCK_KEYS]));
        }
        int offset = SECOND_FIRST - buttonId;
        return Optional.of(new Pressed(offset / SECOND_BLOCK_KEYS + 1,
                Key.values()[FIRST_BLOCK_KEYS + offset % SECOND_BLOCK_KEYS]));
    }

    /** The unchanged key ID, mapped to the server-synchronized Operations page. */
    public static Optional<Pressed> pageKeyOf(int buttonId, int slotOffset) {
        if (slotOffset < 0 || slotOffset % SLOTS != 0) {
            throw new IllegalArgumentException("tractor page offset must be nonnegative and aligned");
        }
        return keyOf(buttonId).map(pressed -> new Pressed(pressed.slot() + slotOffset, pressed.key()));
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
        return pressFor(buttonId, source, session, ship, role, 0);
    }

    /** Reuse the pinned T1/T2 button ids for a different Operations page on the server. */
    public static Optional<TacticalFirePresets.Press> pressFor(
            int buttonId, BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role,
            int slotOffset) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        return pageKeyOf(buttonId, slotOffset).map(pressed -> {
            int slot = pressed.slot();
            if (pressed.key().mode().isPresent()) {
                return TractorPresets.mode(source, session, ship, role, slot, pressed.key().mode().get());
            }
            if (pressed.key().lengthStep() != 0) {
                return TractorPresets.towLengthStep(source, ship, slot, pressed.key().lengthStep());
            }
            return TractorPresets.strengthStep(source, ship, slot, pressed.key().step());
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

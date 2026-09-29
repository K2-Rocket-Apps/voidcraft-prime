package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import java.util.List;
import java.util.Objects;

/**
 * Everything the Tactical console's Tractor page shows (Issue #276, tractor T4; ADR-0073), already decided
 * by {@link TacticalTractorPresentation} from the seat's own projections.
 *
 * @param target the designated target and the lock on it, one or two lines
 * @param targetState how the target line reads: {@link ConsoleState#SELECTED} when a designation is held,
 *     {@link ConsoleState#DISABLED} when there is none
 * @param aim what an engage key will aim at when pressed: the seat's designation, or boresight — the
 *     server's own choice for the press, as the readiness rows carry it
 * @param emitters one row per emitter the report carried, T1 and T2
 * @param emittersEmpty what the page says when it has no rows: no report yet, or no emitter aboard
 * @param omitted emitters the hull has beyond the rows, which the page has no keys for
 * @param omittedHolding how many of those omitted emitters hold a hull
 * @param engaged whether any beam holds a hull, a row's or an omitted emitter's: the cue the view
 *     selector carries on every page
 */
public record TacticalTractorView(
        List<ConsoleText> target,
        ConsoleState targetState,
        TacticalReading aim,
        List<EmitterRow> emitters,
        ConsoleText emittersEmpty,
        int omitted,
        int omittedHolding,
        boolean engaged) {

    public TacticalTractorView {
        target = List.copyOf(Objects.requireNonNull(target, "target"));
        Objects.requireNonNull(targetState, "targetState");
        Objects.requireNonNull(aim, "aim");
        emitters = List.copyOf(Objects.requireNonNull(emitters, "emitters"));
        Objects.requireNonNull(emittersEmpty, "emittersEmpty");
        if (target.isEmpty()) {
            throw new IllegalArgumentException("the target header always says something, if only NO TARGET");
        }
        if (omitted < 0) {
            throw new IllegalArgumentException("omitted must not be negative");
        }
        if (omittedHolding < 0 || omittedHolding > omitted) {
            throw new IllegalArgumentException("omittedHolding must be within the omitted emitters");
        }
    }

    /** One emitter's keys, in the order the page draws them and the button ids number them. */
    public enum KeyKind {
        /** Hold the target where it is. */
        HOLD,
        /** Reel it in. */
        PULL,
        /** Push it clear. */
        PUSH,
        /** Let go. */
        RELEASE,
        /** One strength step down. */
        WEAKER,
        /** One strength step up. */
        STRONGER,
        /** Keep the target on a tether at the tow length (ADR-0081). */
        TOW,
        /** Lead the target to this ship's dock point (ADR-0081). */
        DOCK,
        /** One tow length step shorter. */
        SHORTER,
        /** One tow length step longer. */
        LONGER
    }

    /**
     * One key: whether pressing it could do anything now, and what its tooltip says.
     *
     * @param enabled whether the key is live
     * @param tooltip what the key does, or why it is not live
     */
    public record Command(boolean enabled, ConsoleText tooltip) {

        public Command {
            Objects.requireNonNull(tooltip, "tooltip");
        }
    }

    /**
     * One emitter's rows and keys.
     *
     * @param slot its slot, T1 or T2
     * @param glyph its class glyph
     * @param name its name, {@code T1 tractor}
     * @param state one word: IDLE, ENGAGING, HOLDING, PULLING, PUSHING, OVERHEATED or OFFLINE; a TOW with its
     *     tether's length, a DOCK with its distance to go, or DOCKED
     * @param held what it holds, as this seat knows it
     * @param range the beam's length
     * @param strain the beam's strain over its breaking strain
     * @param strength the crew's strength setting
     * @param power what the ship's power network did for it
     * @param heat its heat alarm
     * @param last why it last refused an engage or let go
     * @param keys its ten keys, in {@link KeyKind} order
     */
    public record EmitterRow(
            int slot,
            ConsoleText glyph,
            ConsoleText name,
            TacticalReading state,
            TacticalReading held,
            TacticalReading range,
            TacticalReading strain,
            TacticalReading strength,
            TacticalReading power,
            TacticalReading heat,
            TacticalReading last,
            List<Command> keys) {

        public EmitterRow {
            Objects.requireNonNull(glyph, "glyph");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(held, "held");
            Objects.requireNonNull(range, "range");
            Objects.requireNonNull(strain, "strain");
            Objects.requireNonNull(strength, "strength");
            Objects.requireNonNull(power, "power");
            Objects.requireNonNull(heat, "heat");
            Objects.requireNonNull(last, "last");
            keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
            if (keys.size() != KeyKind.values().length) {
                throw new IllegalArgumentException("an emitter has one key of each kind");
            }
            if (slot < 1) {
                throw new IllegalArgumentException("a slot starts at 1");
            }
        }

        /**
         * One of its keys.
         *
         * @param kind which
         * @return the key
         */
        public Command key(KeyKind kind) {
            return keys.get(Objects.requireNonNull(kind, "kind").ordinal());
        }
    }
}

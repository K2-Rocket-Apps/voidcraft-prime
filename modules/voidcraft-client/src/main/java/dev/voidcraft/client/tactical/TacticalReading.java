package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import java.util.Objects;

/**
 * One value on the Tactical console: something the seat knows, or an explicit {@code UNKNOWN}.
 *
 * <p>Sealed to exactly these two shapes so a surface cannot draw a value that is neither — there is
 * no third case where a missing number quietly renders as zero.
 */
public sealed interface TacticalReading permits TacticalReading.Known, TacticalReading.Unknown {

    /** The lang key every unknown value renders as: the word UNKNOWN and its reason's short tag. */
    String UNKNOWN_KEY = "voidcraft.tactical.unknown";

    /**
     * The text the reading draws.
     *
     * @return the text
     */
    ConsoleText text();

    /**
     * The state vocabulary entry the reading is coloured and cued by.
     *
     * @return the state
     */
    ConsoleState state();

    /**
     * @param text the value
     * @param state how it reads
     * @return a known reading
     */
    static TacticalReading known(ConsoleText text, ConsoleState state) {
        return new Known(text, state);
    }

    /**
     * @param reason why it is not known
     * @return an unknown reading
     */
    static TacticalReading unknown(UnknownReason reason) {
        return new Unknown(reason);
    }

    /**
     * A value this seat has earned.
     *
     * @param text the value
     * @param state how it reads
     */
    record Known(ConsoleText text, ConsoleState state) implements TacticalReading {

        public Known {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * A value this seat has not earned, drawn as {@code UNKNOWN}.
     *
     * @param reason why
     */
    record Unknown(UnknownReason reason) implements TacticalReading {

        public Unknown {
            Objects.requireNonNull(reason, "reason");
        }

        @Override
        public ConsoleText text() {
            return ConsoleText.of(UNKNOWN_KEY, ConsoleText.of(reason.tagKey()));
        }

        @Override
        public ConsoleState state() {
            return ConsoleState.STALE;
        }
    }
}

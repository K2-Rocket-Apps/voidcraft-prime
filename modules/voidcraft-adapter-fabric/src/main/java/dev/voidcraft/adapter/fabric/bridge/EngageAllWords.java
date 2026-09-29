package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.automation.EngagementEnd;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.EngagementRules;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;

/**
 * ENGAGE ALL's state on the Tactical console's status words (ADR-0087): what the automation is doing,
 * why it last stood down, and how the fight stands, in {@value #WORDS} words.
 *
 * <p>Every word fits a signed short — vanilla sends a menu slot as one on a dedicated server — so
 * the range is carried in whole metres up to {@value #MAX_RANGE_METRES} and the counts up to the same.
 * Nothing here names a ship or a contact: the automation's target is its own seat's contact, which
 * means nothing to the crew member reading the console, so the console is told only how far it is.
 */
public final class EngageAllWords {

    /** How many status words the state takes. */
    public static final int WORDS = 6;
    /** The phase's ordinal. */
    public static final int PHASE = 0;
    /** The last end's ordinal plus one; zero while none is recorded. */
    public static final int END = 1;
    /** Targets fought until the sensors lost them. */
    public static final int TARGETS = 2;
    /** Contacts the rules allow that the sensors held at the last evaluation. */
    public static final int HOSTILES = 3;
    /** The believed range to the target in whole metres, or -1 with none. */
    public static final int RANGE = 4;
    /** The rules' ordinal. */
    public static final int RULES = 5;
    /** The largest range and count a word carries. */
    public static final int MAX_RANGE_METRES = Short.MAX_VALUE;

    private EngageAllWords() {
    }

    /**
     * What the console shows.
     *
     * @param phase what the automation is doing
     * @param lastEnd why it last stood down, while it is off
     * @param targetsEngaged targets fought until the sensors lost them
     * @param hostilesHeld contacts the rules allow that the sensors held
     * @param rangeMetres the believed range to its target, empty with none
     * @param rules the rules it engages, or last engaged, under
     */
    public record Status(
            EngagementPhase phase,
            Optional<EngagementEnd> lastEnd,
            int targetsEngaged,
            int hostilesHeld,
            OptionalInt rangeMetres,
            EngagementRules rules) {

        /** Never engaged. */
        public static final Status NEVER = new Status(EngagementPhase.OFF, Optional.empty(), 0, 0, OptionalInt.empty(),
                EngagementRules.HOSTILE);

        public Status {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(lastEnd, "lastEnd");
            Objects.requireNonNull(rangeMetres, "rangeMetres");
            Objects.requireNonNull(rules, "rules");
            targetsEngaged = clamp(targetsEngaged);
            hostilesHeld = clamp(hostilesHeld);
            if (rangeMetres.isPresent()) {
                rangeMetres = OptionalInt.of(clamp(rangeMetres.getAsInt()));
            }
        }

        /**
         * Writes the state.
         *
         * @param words the status words
         * @param offset where the state starts
         */
        public void write(int[] words, int offset) {
            Objects.requireNonNull(words, "words");
            words[offset + PHASE] = phase.ordinal();
            words[offset + END] = lastEnd.map(end -> end.ordinal() + 1).orElse(0);
            words[offset + TARGETS] = targetsEngaged;
            words[offset + HOSTILES] = hostilesHeld;
            words[offset + RANGE] = rangeMetres.orElse(-1);
            words[offset + RULES] = rules.ordinal();
        }

        /** @return true when the automation holds the Helm and Tactical */
        public boolean active() {
            return phase.active();
        }
    }

    /**
     * Reads the state back, as a client's menu holds it; a word out of range reads as never engaged.
     *
     * @param word the status word at an index
     * @param offset where the state starts
     * @return the state
     */
    public static Status read(IntUnaryOperator word, int offset) {
        Objects.requireNonNull(word, "word");
        int phase = word.applyAsInt(offset + PHASE);
        int end = word.applyAsInt(offset + END);
        int rules = word.applyAsInt(offset + RULES);
        if (phase < 0 || phase >= EngagementPhase.values().length || end < 0 || end > EngagementEnd.values().length
                || rules < 0 || rules >= EngagementRules.values().length) {
            return Status.NEVER;
        }
        int range = word.applyAsInt(offset + RANGE);
        return new Status(EngagementPhase.values()[phase],
                end == 0 ? Optional.empty() : Optional.of(EngagementEnd.values()[end - 1]),
                Math.max(0, word.applyAsInt(offset + TARGETS)), Math.max(0, word.applyAsInt(offset + HOSTILES)),
                range < 0 ? OptionalInt.empty() : OptionalInt.of(range), EngagementRules.values()[rules]);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(MAX_RANGE_METRES, value));
    }
}

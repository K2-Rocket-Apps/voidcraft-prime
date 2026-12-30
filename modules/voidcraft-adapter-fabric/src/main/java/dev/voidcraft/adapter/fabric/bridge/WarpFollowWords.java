package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.warp.Warp;
import java.util.Objects;
import java.util.function.IntUnaryOperator;

/**
 * A PURSUE or ENGAGE ALL follow through warp on the Tactical console's status words (ADR-0187 D18), in {@value #WORDS}
 * words from {@link BridgeStationBlockEntity#TAC_IDX_WARP_FOLLOW}: what it does or why it does not, which the console
 * says with {@link WarpFollowReport#words()}. Like ENGAGE ALL's own words it names no ship, contact, place or route.
 */
public final class WarpFollowWords {

    /** How many status words the report takes. */
    public static final int WORDS = 5;
    /** The stage's ordinal. */
    public static final int STAGE = 0;
    /** The mode's ordinal. */
    public static final int MODE = 1;
    /** The reason's ordinal. */
    public static final int WHY = 2;
    /** The drive's own refusal's ordinal. */
    public static final int REFUSAL = 3;
    /** {@link WarpFollowReport#ENGINEERING}, {@link WarpFollowReport#BY_WAKE} and {@link WarpFollowReport#FOUND}. */
    public static final int FLAGS = 4;

    private WarpFollowWords() {
    }

    /**
     * Writes a report.
     *
     * @param report the report
     * @param words the status words
     * @param offset where it starts
     */
    public static void write(WarpFollowReport report, int[] words, int offset) {
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(words, "words");
        words[offset + STAGE] = report.stage().ordinal();
        words[offset + MODE] = report.mode().ordinal();
        words[offset + WHY] = report.why().ordinal();
        words[offset + REFUSAL] = report.refusal().ordinal();
        words[offset + FLAGS] = report.flags();
    }

    /**
     * Reads a report back, as a client's menu holds it; a word out of range reads as {@link WarpFollowReport#NONE}.
     *
     * @param word the status word at an index
     * @param offset where it starts
     * @return the report
     */
    public static WarpFollowReport read(IntUnaryOperator word, int offset) {
        Objects.requireNonNull(word, "word");
        int stage = word.applyAsInt(offset + STAGE);
        int mode = word.applyAsInt(offset + MODE);
        int why = word.applyAsInt(offset + WHY);
        int refusal = word.applyAsInt(offset + REFUSAL);
        int flags = word.applyAsInt(offset + FLAGS);
        if (!in(stage, WarpFollowStage.values().length) || !in(mode, WarpFollowMode.values().length)
                || !in(why, WarpFollowWhy.values().length) || !in(refusal, Warp.Refusal.values().length)
                || (flags & ~WarpFollowReport.ALL_FLAGS) != 0) {
            return WarpFollowReport.NONE;
        }
        return new WarpFollowReport(WarpFollowStage.values()[stage], WarpFollowMode.values()[mode],
                WarpFollowWhy.values()[why], Warp.Refusal.values()[refusal], flags);
    }

    private static boolean in(int ordinal, int count) {
        return ordinal >= 0 && ordinal < count;
    }
}

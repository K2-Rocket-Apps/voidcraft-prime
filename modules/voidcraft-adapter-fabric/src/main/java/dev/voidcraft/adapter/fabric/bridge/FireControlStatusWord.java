package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.sensor.SensorMode;
import java.util.List;
import java.util.Optional;

/**
 * How many fire-control arrays a ship has and the mode they share, in the one Tactical status word
 * {@link BridgeStationBlockEntity#TAC_IDX_FIRE_CONTROL} (ADR-0192). The low two bits are the mode (0 none or mixed,
 * then {@link SensorMode} order plus one); the rest is the count, capped at {@link #MAX_COUNT}.
 *
 * @param count how many fire-control arrays the ship has, at most {@link #MAX_COUNT}
 * @param mode the mode every one of them is in; empty with none, or when they disagree
 */
public record FireControlStatusWord(int count, Optional<SensorMode> mode) {

    /** The most arrays the word counts: a ship with more reads as this many. */
    public static final int MAX_COUNT = 1023;

    public FireControlStatusWord {
        mode = java.util.Objects.requireNonNull(mode, "mode");
    }

    /**
     * @param modes each fire-control array's commanded mode, in any order
     * @return the word
     */
    public static int encode(List<SensorMode> modes) {
        SensorMode shared = null;
        boolean agree = true;
        for (SensorMode mode : modes) {
            if (shared == null) {
                shared = mode;
            } else if (shared != mode) {
                agree = false;
            }
        }
        int code = shared == null || !agree ? 0 : shared.ordinal() + 1;
        return Math.min(modes.size(), MAX_COUNT) << 2 | code;
    }

    /**
     * @param word a word {@link #encode} wrote
     * @return what it says
     */
    public static FireControlStatusWord decode(int word) {
        int code = word & 3;
        SensorMode[] modes = SensorMode.values();
        return new FireControlStatusWord(Math.max(0, word >> 2),
                code == 0 || code > modes.length ? Optional.empty() : Optional.of(modes[code - 1]));
    }
}

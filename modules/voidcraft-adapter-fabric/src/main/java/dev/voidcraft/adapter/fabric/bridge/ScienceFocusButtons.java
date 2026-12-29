package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import java.util.Optional;

/** Science's seven regional scan keys, following its three array modes (40 through 42). */
public final class ScienceFocusButtons {

    /** Bow lower through stern upper, in wire order, then AUTO. */
    public static final int FIRST = 43;
    /** Return analysis to the most exposed region. */
    public static final int AUTO = FIRST + HullArea.values().length;

    private ScienceFocusButtons() {
    }

    /** Only a valid region key or AUTO names a focus. */
    public static Optional<AimSpec> aimOf(int id) {
        if (id == AUTO) {
            return Optional.of(AimSpec.centre());
        }
        return id >= FIRST && id < AUTO
                ? Optional.of(new AimSpec.Area(HullArea.values()[id - FIRST])) : Optional.empty();
    }
}

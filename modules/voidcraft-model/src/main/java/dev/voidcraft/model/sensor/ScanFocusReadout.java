package dev.voidcraft.model.sensor;

import dev.voidcraft.model.targeting.HullArea;
import java.util.Objects;

/** One Science seat's requested region and the outcome of its last survey look. No target identity travels. */
public record ScanFocusReadout(HullArea area, Phase phase) {

    /** Stable menu order. Waiting for a return is distinct from a return that could not see the region. */
    public enum Phase {
        WAITING,
        SURVEYING,
        OUT_OF_VIEW,
        WHOLE_HULL
    }

    public ScanFocusReadout {
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(phase, "phase");
    }
}

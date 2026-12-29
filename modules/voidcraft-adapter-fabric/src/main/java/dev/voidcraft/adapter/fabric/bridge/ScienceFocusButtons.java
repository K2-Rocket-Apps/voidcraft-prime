package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.sensor.ScanFocusReadout;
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

    /** Encode one seat's focus in a vanilla menu word. Zero means automatic selection. */
    public static int word(ScanFocusReadout readout) {
        return 1 + readout.phase().ordinal() * HullArea.values().length + readout.area().ordinal();
    }

    /** Unknown menu words never become a valid region. */
    public static Optional<ScanFocusReadout> decode(int word) {
        HullArea[] areas = HullArea.values();
        ScanFocusReadout.Phase[] phases = ScanFocusReadout.Phase.values();
        if (word < 1 || word > areas.length * phases.length) {
            return Optional.empty();
        }
        return Optional.of(new ScanFocusReadout(areas[(word - 1) % areas.length], phases[(word - 1) / areas.length]));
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

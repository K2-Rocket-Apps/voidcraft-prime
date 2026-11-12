package dev.voidcraft.contract.hullfield;

import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import java.util.List;
import java.util.Objects;

/**
 * Every stealthed ship in one dimension (ADR-0148 D10, {@code voidcraft:stealth_list}): her engine id, mode and
 * phase, a few bytes each.
 *
 * <p>It is sent to every player in the dimension whenever it changes, when they join and when they arrive from
 * another dimension, so a client knows a ship is hidden <i>before</i> Valkyrien Skies first sends it that ship, and
 * no frame ever draws her while the client waits for her details. A ship absent from the list is not stealthed.
 *
 * @param entries the stealthed ships
 */
public record StealthListProjection(List<Entry> entries) {

    /** The most ships one list carries. */
    public static final int MAX_ENTRIES = 256;

    public StealthListProjection {
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        if (entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("too many stealthed ships");
        }
    }

    /**
     * One stealthed ship.
     *
     * @param engineId her client-facing id
     * @param mode camouflage or cloak
     * @param phase her phase
     * @param phaseAge ticks since the phase began
     * @param phaseTicks the phase's length, 0 when it has none
     */
    public record Entry(long engineId, StealthMode mode, StealthPhase phase, int phaseAge, int phaseTicks) {

        public Entry {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(phase, "phase");
            if (mode == StealthMode.OFF || phase == StealthPhase.OFF) {
                throw new IllegalArgumentException("a ship that is not stealthed is not on the list");
            }
            if (phaseAge < 0 || phaseAge > HullFieldStateProjection.MAX_AGE || phaseTicks < 0
                    || phaseTicks > HullFieldStateProjection.MAX_AGE) {
                throw new IllegalArgumentException("phase time out of range");
            }
        }
    }
}

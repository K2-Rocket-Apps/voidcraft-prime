package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Everything about one ship's hull fields that must survive a restart (ADR-0148 D10): the crew's settings, each
 * section's charge, the stealth field's phase and its clocks, and every breach field with its cells.
 *
 * <p>Ticks are stored as remaining durations, not absolute ticks, so a restored ship resumes a phase where it left
 * off whatever the server's tick counter reads after the restart. Coverage, emitter state and heat are not stored:
 * they are rebuilt from the hull and the component registry.
 *
 * @param ship the ship
 * @param polarized whether polarization is on
 * @param powerLevel the crew's power level, 1 to 4
 * @param charges each section's charge
 * @param stealthMode the stealth mode
 * @param stealthPhase the stealth phase
 * @param phaseRemainingTicks ticks left in a timed phase
 * @param raiseShieldsAfter whether shields go back up when recovery ends
 * @param fields every breach field
 * @param nextField the next field id to hand out
 */
public record HullFieldSnapshot(
        ShipKey ship,
        boolean polarized,
        int powerLevel,
        Map<ShieldRegion, Double> charges,
        StealthMode stealthMode,
        StealthPhase stealthPhase,
        int phaseRemainingTicks,
        boolean raiseShieldsAfter,
        List<Field> fields,
        int nextField) {

    public HullFieldSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(stealthMode, "stealthMode");
        Objects.requireNonNull(stealthPhase, "stealthPhase");
        charges = Map.copyOf(Objects.requireNonNull(charges, "charges"));
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
        if (powerLevel < PolarizationMath.MIN_POWER_LEVEL || powerLevel > PolarizationMath.MAX_POWER_LEVEL) {
            throw new IllegalArgumentException("power level " + powerLevel);
        }
        if (phaseRemainingTicks < 0 || nextField < 1) {
            throw new IllegalArgumentException("negative remaining ticks or field id");
        }
    }

    /**
     * One breach field as stored.
     *
     * @param id its id
     * @param phase its phase (a forming field is stored as forming and forms again from the start)
     * @param integrity its integrity
     * @param maxIntegrity its full integrity
     * @param recoverRemainingTicks ticks until a collapsed field may re-form
     * @param cells its cells
     */
    public record Field(int id, BreachFieldPhase phase, int integrity, int maxIntegrity, int recoverRemainingTicks,
            List<BlockCell> cells) {
        public Field {
            Objects.requireNonNull(phase, "phase");
            cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
            if (id < 1 || integrity < 0 || maxIntegrity < 1 || integrity > maxIntegrity || recoverRemainingTicks < 0
                    || cells.isEmpty()) {
                throw new IllegalArgumentException("malformed stored breach field " + id);
            }
        }
    }
}

package dev.voidcraft.contract.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's hull fields as one client is told them (ADR-0148 D10, {@code voidcraft:hull_field_state}).
 *
 * <p>Everything is keyed by the ship's client-facing engine id and placed in ship-local block cells: a receiving
 * client draws it through its own current render transform for that ship, so the effect stays welded to a moving,
 * turning hull. Times travel as <i>ages</i> (ticks since the moment) rather than server ticks, which a client cannot
 * compare with its own clock.
 *
 * <p>{@link #detail()} is withheld from a player the server does not count aboard while the ship is camouflaged or
 * cloaked: such a player is told only that she is stealthed and in which phase, never where her emitters or breach
 * fields are.
 *
 * @param engineId the ship's client-facing id
 * @param mode her stealth mode
 * @param phase her stealth phase
 * @param phaseAge ticks since the phase began
 * @param phaseTicks the phase's length, 0 when it has none
 * @param polarized whether her crew have polarization switched on
 * @param detail her sections, emitters and fields, when this client may know them
 */
public record HullFieldStateProjection(long engineId, StealthMode mode, StealthPhase phase, int phaseAge,
        int phaseTicks, boolean polarized, Optional<Detail> detail) {

    /**
     * The most emitters one ship's state carries: every emitter the server can give coverage to
     * ({@code HullFieldSystem.MAX_COVERING_EMITTERS}). It was 32, below that, so on a capital hull that already carried
     * two dozen emitters every one fitted after the 32nd protected her plating while the clients were never told it
     * existed and drew its stretch of hull dark (Issue #600).
     */
    public static final int MAX_EMITTERS = 63;

    /** The most breach fields one ship's state carries: a strategic hull holds 32 (ADR-0174). */
    public static final int MAX_FIELDS = 32;

    /**
     * The most breach-field cells one ship's whole state carries (ADR-0174): 1,600, so 32 strategic fields of up to
     * 384 cells never take a state past {@code HullFieldWire.STATE_BYTES}. The original three classes' worst case,
     * 16 fields of 96 cells, is 1,536, so no state an older build sent is cut.
     */
    public static final int MAX_TOTAL_FIELD_CELLS = 1_600;

    /** The most cells one field carries. */
    public static final int MAX_FIELD_CELLS = dev.voidcraft.model.hullfield.BreachFieldMath.MAX_FIELD_CELLS;

    /** The largest age a state carries: older moments are all simply "long ago". */
    public static final int MAX_AGE = 1_000_000;

    public HullFieldStateProjection {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(detail, "detail");
        requireAge(phaseAge, "phaseAge");
        if (phaseTicks < 0 || phaseTicks > MAX_AGE) {
            throw new IllegalArgumentException("phase length out of range");
        }
    }

    /**
     * What only an occupant, or anybody while she is not stealthed, is told.
     *
     * @param sections each section's state and charge band
     * @param emitters her emitters
     * @param fields her breach fields
     */
    public record Detail(Map<ShieldRegion, Section> sections, List<Emitter> emitters, List<Field> fields) {

        public Detail {
            sections = Map.copyOf(Objects.requireNonNull(sections, "sections"));
            emitters = List.copyOf(Objects.requireNonNull(emitters, "emitters"));
            fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
            if (emitters.size() > MAX_EMITTERS || fields.size() > MAX_FIELDS) {
                throw new IllegalArgumentException("too many emitters or fields");
            }
            if (fields.stream().mapToInt(field -> field.cells().size()).sum() > MAX_TOTAL_FIELD_CELLS) {
                throw new IllegalArgumentException("too many breach-field cells");
            }
        }
    }

    /**
     * One section.
     *
     * @param state its state
     * @param band its charge band
     */
    public record Section(SectionState state, HullFieldBand band) {

        public Section {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(band, "band");
        }
    }

    /**
     * One emitter.
     *
     * @param cell its ship-local cell
     * @param grade its class
     * @param online whether it is working
     * @param activationAge ticks since it began spreading polarization over her
     * @param radius its reach in blocks
     */
    public record Emitter(BlockCell cell, ComponentGrade grade, boolean online, int activationAge, int radius) {

        public Emitter {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
            requireAge(activationAge, "activationAge");
            if (radius < 0 || radius > 255) {
                throw new IllegalArgumentException("radius out of range");
            }
        }
    }

    /**
     * One breach field.
     *
     * @param id its id on the ship
     * @param nonce its formation's nonce: a new one each time it forms
     * @param phase its phase
     * @param band its integrity band
     * @param emitter the cell of the emitter that projects it
     * @param arrival the cell at the rim where the projection arrives
     * @param formAge ticks since its formation began
     * @param formTicks how long its formation takes, projection and spread together
     * @param projectionTicks how much of that the projection's run from the emitter to the rim takes
     * @param cells each cell and its delay, in ticks after the projection arrives, before the spread reaches it
     */
    public record Field(int id, long nonce, BreachFieldPhase phase, HullFieldBand band, BlockCell emitter,
            BlockCell arrival, int formAge, int formTicks, int projectionTicks, Map<BlockCell, Integer> cells) {

        public Field {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(band, "band");
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(arrival, "arrival");
            cells = Map.copyOf(Objects.requireNonNull(cells, "cells"));
            requireAge(formAge, "formAge");
            if (cells.size() > MAX_FIELD_CELLS || formTicks < 0 || formTicks > 255 || projectionTicks < 0
                    || projectionTicks > formTicks) {
                throw new IllegalArgumentException("field out of range");
            }
            for (int delay : cells.values()) {
                if (delay < 0 || delay > 255) {
                    throw new IllegalArgumentException("cell delay out of range");
                }
            }
        }
    }

    /**
     * Clamps an age into what a state carries.
     *
     * @param ticks ticks since a moment, possibly huge or negative
     * @return the age, in {@code [0, MAX_AGE]}
     */
    public static int age(long ticks) {
        return (int) Math.max(0L, Math.min(MAX_AGE, ticks));
    }

    private static void requireAge(int age, String name) {
        if (age < 0 || age > MAX_AGE) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }
}

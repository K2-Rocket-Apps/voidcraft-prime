package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * One hull field emitter class's numbers (Issue #548, ADR-0148): how far it reaches over the hull, how much
 * energy it holds and regains, what it draws, how big a hole it can seal, and how hard it resists a tractor.
 *
 * <p>The spec gives the three classes as relative characteristics; these are the values that realise them, pinned
 * by {@code HullFieldTuningTest} so each row is strictly ordered light &lt; standard &lt; capital where the spec
 * says it should be. Energy is in the same units as a weapon's shot energy and a shield's charge
 * ({@code DamageRequest.energy()}), so a standard torpedo's {@code 400} drains {@code 400} of it.
 *
 * @param grade the class these numbers belong to
 * @param coverageRadiusBlocks how far from the emitter an exterior hull cell is covered, in blocks
 * @param capacityEnergy the energy one emitter holds across the cells it covers
 * @param perCellCeilingEnergy the most energy one covered exterior cell can be backed by, however many emitters
 *     cover it: the stacking cap
 * @param regenPerTick energy one emitter restores per tick at full power and a balanced shields pip
 * @param regenPauseTicks ticks a section restores nothing after it absorbs a hit
 * @param regenHalfRateTicks ticks after the pause during which a section restores at half rate
 * @param holdWatts what an energised emitter draws to hold its charge
 * @param regenWatts what an emitter draws on top of its hold while it is restoring charge
 * @param breachCellsPerCluster the largest hole, in cells, one field can span
 * @param clusterIntegrity the energy one breach field can absorb before it collapses
 * @param containmentWatts what an emitter draws for each field it holds up (three times this while forming)
 * @param recoveryTicks ticks a collapsed field waits before it may re-form
 * @param maxClusters the most fields a ship whose best emitter is this class can hold at once
 * @param tractorResistanceMaxPermille the largest share of a tractor's force a fully charged hull of this class
 *     takes off, in thousandths; never 1000
 * @param heat the emitter's heat ladder
 */
public record HullFieldTuning(
        ComponentGrade grade,
        int coverageRadiusBlocks,
        int capacityEnergy,
        int perCellCeilingEnergy,
        int regenPerTick,
        int regenPauseTicks,
        int regenHalfRateTicks,
        int holdWatts,
        int regenWatts,
        int breachCellsPerCluster,
        int clusterIntegrity,
        int containmentWatts,
        int recoveryTicks,
        int maxClusters,
        int tractorResistanceMaxPermille,
        HullFieldHeat heat) {

    /** Fighters and shuttles: small reach, little energy, small holes. */
    public static final HullFieldTuning LIGHT = new HullFieldTuning(
            ComponentGrade.LIGHT, 16, 600, 4, 2, 40, 40, 4, 24, 6, 300, 8, 200, 4, 250,
            new HullFieldHeat(8, 6, 400, 700, 1000));

    /** Frigates and destroyers. */
    public static final HullFieldTuning STANDARD = new HullFieldTuning(
            ComponentGrade.STANDARD, 32, 1_800, 6, 6, 40, 40, 10, 64, 24, 900, 16, 160, 8, 450,
            new HullFieldHeat(8, 6, 400, 700, 1000));

    /** Cruisers and capital ships: wide reach, deep reserves, large holes, very high draw. */
    public static final HullFieldTuning CAPITAL = new HullFieldTuning(
            ComponentGrade.CAPITAL, 64, 6_000, 8, 20, 30, 30, 40, 240, 96, 3_000, 48, 120, 16, 650,
            new HullFieldHeat(8, 6, 400, 700, 1000));

    /**
     * Supercapital emitters (ADR-0174): 48,000 a emitter over a 96-block reach. Its per-cell ceiling of 64 lets
     * an emitter deliver its whole capacity over 750 covered cells, as a capital emitter does over 750 at 8, so
     * an Endeavour-sized hull can really hold it. Regeneration is 120 a tick (400 ticks empty to full, where
     * every original class takes 300), its heat ladder is eight times the capital's, and it seals holes twice
     * a capital emitter's size.
     */
    public static final HullFieldTuning SUPERCAPITAL = new HullFieldTuning(
            ComponentGrade.SUPERCAPITAL, 96, 48_000, 64, 120, 40, 40, 160, 1_200, 192, 12_000, 120, 100, 24, 780,
            new HullFieldHeat(24, 30, 3_200, 5_600, 8_000));

    /**
     * Strategic emitters (ADR-0174): 200,000 a emitter over a 128-block reach, a per-cell ceiling of 320 (625
     * cells deliver one emitter in full), 400 a tick regeneration (500 ticks empty to full) at a 4,000 W
     * regeneration draw, and the longest pause after a hit.
     */
    public static final HullFieldTuning STRATEGIC = new HullFieldTuning(
            ComponentGrade.STRATEGIC, 128, 200_000, 320, 400, 60, 60, 600, 4_000, 384, 40_000, 320, 80, 32, 860,
            new HullFieldHeat(60, 120, 12_800, 22_400, 32_000));

    public HullFieldTuning {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(heat, "heat");
        requirePositive(coverageRadiusBlocks, "coverageRadiusBlocks");
        requirePositive(capacityEnergy, "capacityEnergy");
        requirePositive(perCellCeilingEnergy, "perCellCeilingEnergy");
        requirePositive(regenPerTick, "regenPerTick");
        requireNonNegative(regenPauseTicks, "regenPauseTicks");
        requireNonNegative(regenHalfRateTicks, "regenHalfRateTicks");
        requirePositive(holdWatts, "holdWatts");
        requirePositive(regenWatts, "regenWatts");
        requirePositive(breachCellsPerCluster, "breachCellsPerCluster");
        requirePositive(clusterIntegrity, "clusterIntegrity");
        requirePositive(containmentWatts, "containmentWatts");
        requireNonNegative(recoveryTicks, "recoveryTicks");
        requirePositive(maxClusters, "maxClusters");
        if (tractorResistanceMaxPermille < 0 || tractorResistanceMaxPermille >= 1000) {
            throw new IllegalArgumentException(
                    "tractor resistance must leave some force through, got " + tractorResistanceMaxPermille);
        }
    }

    /**
     * The tuning of one class.
     *
     * @param grade the class
     * @return the class's constant
     */
    public static HullFieldTuning forGrade(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }

    /**
     * What an absorbed hit's energy is divided by to give the heat it puts on the covering emitters
     * (ADR-0148 used 20 for every class; ADR-0174 keeps that for the original three).
     *
     * @return 20 through capital, 40 supercapital, 80 strategic
     */
    public int impactHeatDivisor() {
        return switch (grade) {
            case LIGHT, STANDARD, CAPITAL -> 20;
            case SUPERCAPITAL -> 40;
            case STRATEGIC -> 80;
        };
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }
}

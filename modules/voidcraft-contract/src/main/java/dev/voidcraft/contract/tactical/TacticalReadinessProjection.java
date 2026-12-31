package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.WeaponBank;
import java.util.List;
import java.util.Objects;

/**
 * What a Tactical seat is shown about its own hull's armament: every energy-weapon mount, every
 * launcher and the magazine feeding it, and every point-defense mount — each with whether it can
 * act right now and, when it cannot, the reason the command path itself would give.
 *
 * <p>Issue #162's third gap: there was no weapon-readiness projection at all. A Tactical operator
 * could press fire and be refused, and nothing on the console said the capacitor was a third
 * charged or the magazine was empty. This is that projection, on {@code ScienceProjection}'s
 * pattern: a record here, a projector in {@code voidcraft-replication}, one codec
 * ({@link TacticalReadinessCodec}), one channel ({@code voidcraft:tactical_readiness}).
 *
 * <p><b>It describes the observer's own hull.</b> No field here names another hull by any server
 * identity, and the projector reads only the ship the seat is bound to. The one field that concerns
 * another hull at all is a tractor row's held hull, and that names it only by this seat's own contact
 * token — what the seat's Science report already told it — or not at all. It is published only to a
 * seat whose role holds the {@code WEAPONS} command
 * domain, which is the domain every fire, launch and point-defense command requires: what a seat
 * may read is what it may ask for, the rule {@code PointDefenseProjection} already follows.
 *
 * <p><b>It is bounded.</b> Each list has a ceiling, and a hull with more mounts than that reports
 * the excess as a count rather than growing the packet — the rule {@code BridgeReadoutProjection}
 * applies to its crew roster. The rows carried are the first in the order below — bearing mounts,
 * then the hull's own mount order — so with no target, slot one, the mount the console's fire
 * control commands, is always among them.
 *
 * <p><b>It is display-quantised.</b> Heat and capacitor charge ride in the projector's own
 * {@link #DISPLAY_STEP_PERMILLE} steps and cooldowns in whole seconds, so a mount cooling at one
 * heat unit a tick is not a packet a tick: change-only delivery compares these values, and they
 * change at the rate a console can show a change.
 *
 * <p><b>Bearing first</b> (version 2). The weapon and launcher rows are the mounts bearing on this
 * seat's target first, then the rest, each group in slot order: the rows a report can carry are the
 * ones a gunner is about to fire. So a report is per seat, not per hull, whenever a seat has a
 * target; the bank rows count the whole hull whatever rows were carried.
 *
 * @param weapons this hull's energy-weapon mounts, in mount order, at most {@link #MAXIMUM_WEAPONS}
 * @param omittedWeapons mounts beyond {@link #MAXIMUM_WEAPONS} this report did not carry
 * @param launchers this hull's launchers, in mount order, at most {@link #MAXIMUM_LAUNCHERS}
 * @param omittedLaunchers launchers beyond {@link #MAXIMUM_LAUNCHERS} this report did not carry
 * @param pointDefense this hull's point-defense mounts, in mount order, at most
 *     {@link #MAXIMUM_POINT_DEFENSE}
 * @param omittedPointDefense point-defense mounts beyond {@link #MAXIMUM_POINT_DEFENSE} this report
 *     did not carry
 * @param targetKnown whether this seat holds a designation the server could solve for, so that
 *     every {@code bearing} flag and bank count means something (Issue #272, ADR-0071); when false
 *     nothing bears
 * <p><b>Tractor emitters</b> (version 3; Issue #276, tractor T4). The hull's first
 * {@link #MAXIMUM_TRACTORS} tractor emitters in slot order for Operations (or just the first two for
 * the legacy Tactical view), how many more it has, and how many of those hold a hull, so the cue covers every
 * beam. A held hull is named only by this seat's own contact token for it, so the tractor rows, like the
 * bearings, are per seat.
 *
 * @param banks every non-empty weapon bank on the hull, in bank-index order, at most
 *     {@link WeaponBank#COUNT}
 * @param tractors the hull's first tractor emitters, slots 1 up without a gap, at most
 *     {@link #MAXIMUM_TRACTORS}
 * @param omittedTractors emitters beyond those, saturating at {@link #MAXIMUM_OMITTED_TRACTORS}
 * @param omittedTractorsHolding how many of those omitted emitters hold a hull, at most
 *     {@code omittedTractors}
 * @param tractorShip tractor v2's ship strip for Operations: her automatic level and auto catch list
 *     ({@link TractorShipReadiness#NONE} for a seat that is not shown it)
 */
public record TacticalReadinessProjection(
        List<WeaponMountReadiness> weapons,
        int omittedWeapons,
        List<LauncherReadiness> launchers,
        int omittedLaunchers,
        List<PointDefenseMountReadiness> pointDefense,
        int omittedPointDefense,
        boolean targetKnown,
        List<BankReadiness> banks,
        List<TractorEmitterReadiness> tractors,
        int omittedTractors,
        int omittedTractorsHolding,
        TractorShipReadiness tractorShip) {

    /** The most weapon rows one report carries. */
    public static final int MAXIMUM_WEAPONS = 16;

    /** The most launcher rows one report carries. */
    public static final int MAXIMUM_LAUNCHERS = 8;

    /** The most point-defense rows one report carries. */
    public static final int MAXIMUM_POINT_DEFENSE = 16;

    /** The largest omitted count one list may report: the ceiling of the unsigned short it rides as. */
    public static final int MAXIMUM_OMITTED = 65_535;

    /** The largest slot a row may carry: a hull has at most this many mounts of one kind reported. */
    public static final int MAXIMUM_SLOT = 65_535;

    /** Heat is capped at twice the tripping threshold; past that the number stops meaning anything. */
    public static final int MAXIMUM_HEAT_PERMILLE = 2_000;

    /** The longest cooldown or reload one row reports, in seconds. */
    public static final int MAXIMUM_SECONDS = 3_600;

    /** The step heat and capacitor charge are quantised to before publication, in permille. */
    public static final int DISPLAY_STEP_PERMILLE = 50;

    /** Tactical carries only T1 and T2 per report, preserving the legacy seat bandwidth budget. */
    public static final int MAXIMUM_TACTICAL_TRACTORS = 2;

    /** Operations can carry up to T6 per report, paging over two emitters at a time. */
    public static final int MAXIMUM_TRACTORS = 12;

    /** The largest omitted tractor count: the byte it rides as. */
    public static final int MAXIMUM_OMITTED_TRACTORS = 255;

    public TacticalReadinessProjection {
        Objects.requireNonNull(weapons, "weapons");
        Objects.requireNonNull(launchers, "launchers");
        Objects.requireNonNull(pointDefense, "pointDefense");
        Objects.requireNonNull(banks, "banks");
        Objects.requireNonNull(tractors, "tractors");
        Objects.requireNonNull(tractorShip, "tractorShip");
        weapons = List.copyOf(weapons);
        launchers = List.copyOf(launchers);
        pointDefense = List.copyOf(pointDefense);
        banks = List.copyOf(banks);
        tractors = List.copyOf(tractors);
        requireRange(tractors.size(), 0, MAXIMUM_TRACTORS, "tractor rows");
        for (int index = 0; index < tractors.size(); index++) {
            if (tractors.get(index).slot() != index + 1) {
                throw new IllegalArgumentException("tractor rows are slots 1 up, in order, without a gap");
            }
        }
        requireRange(omittedTractors, 0, MAXIMUM_OMITTED_TRACTORS, "omittedTractors");
        if (omittedTractors > 0 && tractors.size() < MAXIMUM_TACTICAL_TRACTORS) {
            throw new IllegalArgumentException("a list only omits rows once it is full");
        }
        requireRange(omittedTractorsHolding, 0, omittedTractors, "omittedTractorsHolding");
        requireRange(banks.size(), 0, WeaponBank.COUNT, "bank rows");
        for (int index = 1; index < banks.size(); index++) {
            if (banks.get(index).bank().index() <= banks.get(index - 1).bank().index()) {
                throw new IllegalArgumentException("bank rows must be unique and in bank order");
            }
        }
        if (!targetKnown && (weapons.stream().anyMatch(WeaponMountReadiness::bearing)
                || launchers.stream().anyMatch(LauncherReadiness::bearing)
                || banks.stream().anyMatch(bank -> bank.bearing() > 0))) {
            throw new IllegalArgumentException("nothing bears on a target the seat does not hold");
        }
        requireRange(weapons.size(), 0, MAXIMUM_WEAPONS, "weapon rows");
        requireRange(launchers.size(), 0, MAXIMUM_LAUNCHERS, "launcher rows");
        requireRange(pointDefense.size(), 0, MAXIMUM_POINT_DEFENSE, "point-defense rows");
        requireRange(omittedWeapons, 0, MAXIMUM_OMITTED, "omittedWeapons");
        requireRange(omittedLaunchers, 0, MAXIMUM_OMITTED, "omittedLaunchers");
        requireRange(omittedPointDefense, 0, MAXIMUM_OMITTED, "omittedPointDefense");
        if (omittedWeapons > 0 && weapons.size() < MAXIMUM_WEAPONS
                || omittedLaunchers > 0 && launchers.size() < MAXIMUM_LAUNCHERS
                || omittedPointDefense > 0 && pointDefense.size() < MAXIMUM_POINT_DEFENSE) {
            throw new IllegalArgumentException("a list only omits rows once it is full");
        }
        requireBearingFirst(weapons.stream().mapToInt(WeaponMountReadiness::slot).toArray(),
                weapons.stream().map(WeaponMountReadiness::bearing).toList(), "weapon");
        requireBearingFirst(launchers.stream().mapToInt(LauncherReadiness::slot).toArray(),
                launchers.stream().map(LauncherReadiness::bearing).toList(), "launcher");
        requireAscending(
                pointDefense.stream().mapToInt(PointDefenseMountReadiness::slot).toArray(), "point-defense");
    }

    /**
     * A report with no tractor emitters, as a version-2 report described a hull.
     *
     * @param weapons the weapon rows, bearing first
     * @param omittedWeapons weapon rows not carried
     * @param launchers the launcher rows, bearing first
     * @param omittedLaunchers launcher rows not carried
     * @param pointDefense the point-defense rows, in slot order
     * @param omittedPointDefense point-defense rows not carried
     * @param targetKnown whether the seat holds a solvable designation
     * @param banks the bank rows
     */
    public TacticalReadinessProjection(
            List<WeaponMountReadiness> weapons,
            int omittedWeapons,
            List<LauncherReadiness> launchers,
            int omittedLaunchers,
            List<PointDefenseMountReadiness> pointDefense,
            int omittedPointDefense,
            boolean targetKnown,
            List<BankReadiness> banks) {
        this(weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense, omittedPointDefense, targetKnown,
                banks, List.of(), 0, 0);
    }

    /**
     * A report whose omitted tractor emitters, if any, hold nothing.
     *
     * @param weapons the weapon rows, bearing first
     * @param omittedWeapons weapon rows not carried
     * @param launchers the launcher rows, bearing first
     * @param omittedLaunchers launcher rows not carried
     * @param pointDefense the point-defense rows, in slot order
     * @param omittedPointDefense point-defense rows not carried
     * @param targetKnown whether the seat holds a solvable designation
     * @param banks the bank rows
     * @param tractors the first tractor emitters, slots 1 up
     * @param omittedTractors emitters beyond them
     */
    public TacticalReadinessProjection(
            List<WeaponMountReadiness> weapons,
            int omittedWeapons,
            List<LauncherReadiness> launchers,
            int omittedLaunchers,
            List<PointDefenseMountReadiness> pointDefense,
            int omittedPointDefense,
            boolean targetKnown,
            List<BankReadiness> banks,
            List<TractorEmitterReadiness> tractors,
            int omittedTractors) {
        this(weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense, omittedPointDefense, targetKnown,
                banks, tractors, omittedTractors, 0);
    }

    /**
     * A report with no target and no bank rows, as a pre-bank report described a hull. Kept for
     * fixtures that exercise only the mount rows.
     *
     * @param weapons the weapon rows, in slot order
     * @param omittedWeapons weapon rows not carried
     * @param launchers the launcher rows, in slot order
     * @param omittedLaunchers launcher rows not carried
     * @param pointDefense the point-defense rows, in slot order
     * @param omittedPointDefense point-defense rows not carried
     */
    public TacticalReadinessProjection(
            List<WeaponMountReadiness> weapons,
            int omittedWeapons,
            List<LauncherReadiness> launchers,
            int omittedLaunchers,
            List<PointDefenseMountReadiness> pointDefense,
            int omittedPointDefense) {
        this(weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense, omittedPointDefense, false,
                List.of(), List.of(), 0, 0);
    }

    /**
     * The report for a hull with no armament at all.
     *
     * @return empty lists and no omissions
     */
    public static TacticalReadinessProjection unarmed() {
        return new TacticalReadinessProjection(List.of(), 0, List.of(), 0, List.of(), 0);
    }

    /**
     * This report with the hull's tractor rows in place of whatever it carried.
     *
     * @param rows the first emitters, slots 1 up
     * @param omitted emitters beyond them
     * @return the report
     */
    public TacticalReadinessProjection withTractors(List<TractorEmitterReadiness> rows, int omitted) {
        return withTractors(rows, omitted, 0);
    }

    /**
     * This report with the hull's tractor rows in place of whatever it carried.
     *
     * @param rows the first emitters, slots 1 up
     * @param omitted emitters beyond them
     * @param omittedHolding how many of those omitted emitters hold a hull
     * @return the report
     */
    public TacticalReadinessProjection withTractors(List<TractorEmitterReadiness> rows, int omitted,
            int omittedHolding) {
        return withTractors(rows, omitted, omittedHolding, tractorShip);
    }

    /**
     * This report with the hull's tractor rows and ship strip (tractor v2) in place of whatever it carried.
     *
     * @param rows the first emitters, slots 1 up
     * @param omitted emitters beyond them
     * @param omittedHolding how many of those omitted emitters hold a hull
     * @param ship her automatic level and auto catch list
     * @return the report
     */
    public TacticalReadinessProjection withTractors(List<TractorEmitterReadiness> rows, int omitted,
            int omittedHolding, TractorShipReadiness ship) {
        return new TacticalReadinessProjection(weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense,
                omittedPointDefense, targetKnown, banks, rows, omitted, omittedHolding, ship);
    }

    /**
     * A report as version 5 carried it: no ship strip.
     *
     * @param weapons the mounts
     * @param omittedWeapons mounts not carried
     * @param launchers the launchers
     * @param omittedLaunchers launchers not carried
     * @param pointDefense the point-defense mounts
     * @param omittedPointDefense point-defense mounts not carried
     * @param targetKnown whether the seat holds a target
     * @param banks the bank rows
     * @param tractors the tractor rows
     * @param omittedTractors emitters not carried
     * @param omittedTractorsHolding how many of those hold a hull
     */
    public TacticalReadinessProjection(List<WeaponMountReadiness> weapons, int omittedWeapons,
            List<LauncherReadiness> launchers, int omittedLaunchers, List<PointDefenseMountReadiness> pointDefense,
            int omittedPointDefense, boolean targetKnown, List<BankReadiness> banks,
            List<TractorEmitterReadiness> tractors, int omittedTractors, int omittedTractorsHolding) {
        this(weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense, omittedPointDefense, targetKnown,
                banks, tractors, omittedTractors, omittedTractorsHolding, TractorShipReadiness.NONE);
    }

    /**
     * One bank's row, when the hull has that bank.
     *
     * @param bank the bank
     * @return its row
     */
    public java.util.Optional<BankReadiness> bank(WeaponBank bank) {
        for (BankReadiness row : banks) {
            if (row.bank().equals(bank)) {
                return java.util.Optional.of(row);
            }
        }
        return java.util.Optional.empty();
    }

    private static void requireBearingFirst(int[] slots, List<Boolean> bearing, String what) {
        for (int index = 1; index < slots.length; index++) {
            boolean before = bearing.get(index - 1);
            boolean after = bearing.get(index);
            if (after && !before) {
                throw new IllegalArgumentException(what + " rows must list the bearing mounts first");
            }
            if (before == after && slots[index] <= slots[index - 1]) {
                throw new IllegalArgumentException(what + " slots must be unique and ascending within each group");
            }
        }
        if (java.util.Arrays.stream(slots).distinct().count() != slots.length) {
            throw new IllegalArgumentException(what + " slots must be unique");
        }
    }

    static void requireRange(int value, int minimum, int maximum, String name) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    name + " must be " + minimum + ".." + maximum + ", got " + value);
        }
    }

    static void requireSlot(int slot) {
        requireRange(slot, 1, MAXIMUM_SLOT, "slot");
    }

    static void requireHeat(int heatPermille) {
        requireRange(heatPermille, 0, MAXIMUM_HEAT_PERMILLE, "heatPermille");
    }

    static void requireSeconds(int seconds, String name) {
        requireRange(seconds, 0, MAXIMUM_SECONDS, name);
    }

    private static void requireAscending(int[] slots, String what) {
        for (int index = 1; index < slots.length; index++) {
            if (slots[index] <= slots[index - 1]) {
                throw new IllegalArgumentException(what + " slots must be unique and ascending");
            }
        }
    }
}

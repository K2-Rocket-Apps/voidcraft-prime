package dev.voidcraft.contract.tactical;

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
 * <p><b>It describes the observer's own hull and nothing else.</b> There is no field here an
 * enemy's hull could fill — no contact token, no target — and the projector reads only the ship the
 * seat is bound to. It is published only to a seat whose role holds the {@code WEAPONS} command
 * domain, which is the domain every fire, launch and point-defense command requires: what a seat
 * may read is what it may ask for, the rule {@code PointDefenseProjection} already follows.
 *
 * <p><b>It is bounded.</b> Each list has a ceiling, and a hull with more mounts than that reports
 * the excess as a count rather than growing the packet — the rule {@code BridgeReadoutProjection}
 * applies to its crew roster. The rows carried are the first in the hull's own mount order, so slot
 * one, the mount the console's fire control commands, is always among them.
 *
 * <p><b>It is display-quantised.</b> Heat and capacitor charge ride in the projector's own
 * {@link #DISPLAY_STEP_PERMILLE} steps and cooldowns in whole seconds, so a mount cooling at one
 * heat unit a tick is not a packet a tick: change-only delivery compares these values, and they
 * change at the rate a console can show a change.
 *
 * @param weapons this hull's energy-weapon mounts, in mount order, at most {@link #MAXIMUM_WEAPONS}
 * @param omittedWeapons mounts beyond {@link #MAXIMUM_WEAPONS} this report did not carry
 * @param launchers this hull's launchers, in mount order, at most {@link #MAXIMUM_LAUNCHERS}
 * @param omittedLaunchers launchers beyond {@link #MAXIMUM_LAUNCHERS} this report did not carry
 * @param pointDefense this hull's point-defense mounts, in mount order, at most
 *     {@link #MAXIMUM_POINT_DEFENSE}
 * @param omittedPointDefense point-defense mounts beyond {@link #MAXIMUM_POINT_DEFENSE} this report
 *     did not carry
 */
public record TacticalReadinessProjection(
        List<WeaponMountReadiness> weapons,
        int omittedWeapons,
        List<LauncherReadiness> launchers,
        int omittedLaunchers,
        List<PointDefenseMountReadiness> pointDefense,
        int omittedPointDefense) {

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

    public TacticalReadinessProjection {
        Objects.requireNonNull(weapons, "weapons");
        Objects.requireNonNull(launchers, "launchers");
        Objects.requireNonNull(pointDefense, "pointDefense");
        weapons = List.copyOf(weapons);
        launchers = List.copyOf(launchers);
        pointDefense = List.copyOf(pointDefense);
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
        requireAscending(weapons.stream().mapToInt(WeaponMountReadiness::slot).toArray(), "weapon");
        requireAscending(launchers.stream().mapToInt(LauncherReadiness::slot).toArray(), "launcher");
        requireAscending(
                pointDefense.stream().mapToInt(PointDefenseMountReadiness::slot).toArray(), "point-defense");
    }

    /**
     * The report for a hull with no armament at all.
     *
     * @return empty lists and no omissions
     */
    public static TacticalReadinessProjection unarmed() {
        return new TacticalReadinessProjection(List.of(), 0, List.of(), 0, List.of(), 0);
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

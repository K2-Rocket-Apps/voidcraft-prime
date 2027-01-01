package dev.voidcraft.engine.lab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What the judge found in one run. Shares are of 1, not of 100.
 *
 * @param table          the name and version of the material table
 * @param steps          how many steps were run
 * @param lost           the blocks each body lost, by name; pieces that broke off count for the body they came from
 * @param lostByStep     the blocks lost in each step, all bodies and the ground together
 * @param groundLost     the ground cells that are gone
 * @param worstOverlap   the deepest two blocks were in each other after a step, beyond what is visibly crushed
 * @param marked         the most cells that were marked as overlap no motion caused
 * @param atStake        reference for residuals, from relative motion at the planned meetings and outside work
 * @param damage         joules of damage, worked out from the material table
 * @param unpaidShare    the share of the damage that slowed nobody
 * @param debrisShare    cost of debris divided by the pair reference, which can be smaller
 * @param debrisJoules   energy lost with loose blocks, including losses while accelerating them
 * @param removedJoules  initial kinetic energy plus net work, less removed bodies and surviving motion
 * @param energyError    the most energy that was missing or too much after any step, as a share of what was at stake
 * @param momentumError  the same for momentum
 */
public record CrashReport(String title, String table, long steps, List<MeetingReport> meetings,
        SortedMap<String, Integer> lost, List<Integer> lostByStep, int groundLost, double worstOverlap, int marked,
        double atStake, double damage, double unpaidShare, double debrisShare, double debrisJoules,
        double removedJoules, double energyError, double momentumError, List<Fault> faults) {

    public CrashReport {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(table, "table");
        meetings = List.copyOf(meetings);
        lost = Collections.unmodifiableSortedMap(new TreeMap<>(lost));
        lostByStep = List.copyOf(lostByStep);
        faults = List.copyOf(faults);
    }

    /** The first meeting of the scene. */
    public MeetingReport meeting() {
        return meetings.get(0);
    }

    /** All blocks lost by bodies. */
    public int blocksLost() {
        return lost.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** The same report with one fault more. */
    public CrashReport with(Fault fault) {
        List<Fault> more = new ArrayList<>(faults);
        more.add(fault);
        return new CrashReport(title, table, steps, meetings, lost, lostByStep, groundLost, worstOverlap, marked,
                atStake, damage, unpaidShare, debrisShare, debrisJoules, removedJoules, energyError,
                momentumError, more);
    }

    public boolean has(Fault.Kind kind) {
        return faults.stream().anyMatch(fault -> fault.kind() == kind);
    }

    /** The whole report as a few lines of text. */
    public String text() {
        StringBuilder text = new StringBuilder(title).append(", table ").append(table).append(", ").append(steps)
                .append(" steps\n");
        meetings.forEach(meeting -> text.append("  ").append(meeting).append('\n'));
        text.append("  blocks lost ");
        for (Map.Entry<String, Integer> entry : lost.entrySet()) {
            text.append(entry.getKey()).append(' ').append(entry.getValue()).append(", ");
        }
        text.append("ground ").append(groundLost).append('\n');
        text.append(String.format(Locale.ROOT, "  at stake %.1f MJ, damage %.1f MJ, unpaid %.1f%%,"
                + " thrown blocks %.1f%% of pair reference, energy error %.2f%%, momentum error %.2f%%,"
                + " worst overlap %.2f, marked %d%n",
                atStake / 1e6, damage / 1e6, 100 * unpaidShare, 100 * debrisShare, 100 * energyError,
                100 * momentumError, worstOverlap, marked));
        text.append(String.format(Locale.ROOT, "  %.1f MJ charged to debris of %.1f MJ removed",
                debrisJoules / 1e6, removedJoules / 1e6));
        if (removedJoules > 0.0) {
            text.append(String.format(Locale.ROOT, " (%.1f%%)", 100.0 * debrisJoules / removedJoules));
        }
        text.append('\n');
        faults.forEach(fault -> text.append("  REFUSED ").append(fault).append('\n'));
        return text.toString();
    }
}

package dev.voidcraft.engine.lab;

import java.util.Locale;
import java.util.Objects;

/**
 * How one meeting went.
 *
 * @param touchedAt       the step they first touched in, or -1 when they never did
 * @param closingSpeed    metres a second along the line of flight just before they touched
 * @param hitSpeed        what they last closed with before they came apart. For two bodies it is the closing speed; a
 *                        body that falls on the ground more than once is measured by the fall before it
 * @param separationSpeed the most they came apart with afterwards, along the same line. A body has come apart from the
 *                        ground only while no block of hers touches it
 * @param centresApart    the same with nothing taken off for two that hang together and turn as one
 * @param depth           how far they drove into each other along the line of flight, both together, in blocks
 * @param damage          joules of damage done to the two
 * @param damageClosing   the part of it that was done while they were still closing
 */
public record MeetingReport(Meeting meeting, long touchedAt, double closingSpeed, double hitSpeed,
        double separationSpeed, double centresApart, double depth, double damage, double damageClosing) {

    public MeetingReport {
        Objects.requireNonNull(meeting, "meeting");
    }

    /** Separation speed as a share of the speed they had hit with. */
    public double separationShare() {
        return hitSpeed <= 0.0 ? 0.0 : separationSpeed / hitSpeed;
    }

    @Override
    public String toString() {
        String turning = centresApart <= separationSpeed + 0.005 ? ""
                : String.format(Locale.ROOT, ", %.2f m/s with what the two turned as one", centresApart);
        return touchedAt < 0 ? meeting + ": never touched"
                : String.format(Locale.ROOT, "%s: met at %.1f m/s, %.1f blocks deep, came apart at %.2f m/s (%.1f%%%s),"
                        + " %.0f%% of the damage while closing", meeting, closingSpeed, depth, separationSpeed,
                        100.0 * separationShare(), turning, damage > 0.0 ? 100.0 * damageClosing / damage : 0.0);
    }
}

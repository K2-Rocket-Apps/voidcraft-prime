package dev.voidcraft.engine.lab;

import java.util.Locale;
import java.util.Objects;

/**
 * How one meeting went.
 *
 * @param touchedAt       the step they first touched in, or -1 when they never did
 * @param closingSpeed    metres a second along the line of flight just before they touched
 * @param separationSpeed the most they came apart with afterwards, along the same line
 * @param depth           how far they drove into each other along the line of flight, both together, in blocks
 * @param damage          joules of damage done to the two
 * @param damageClosing   the part of it that was done while they were still closing
 */
public record MeetingReport(Meeting meeting, long touchedAt, double closingSpeed, double separationSpeed, double depth,
        double damage, double damageClosing) {

    public MeetingReport {
        Objects.requireNonNull(meeting, "meeting");
    }

    /** Separation speed as a share of the closing speed. */
    public double separationShare() {
        return closingSpeed <= 0.0 ? 0.0 : separationSpeed / closingSpeed;
    }

    @Override
    public String toString() {
        return touchedAt < 0 ? meeting + ": never touched"
                : String.format(Locale.ROOT, "%s: met at %.1f m/s, %.1f blocks deep, came apart at %.2f m/s (%.1f%%),"
                        + " %.0f%% of the damage while closing", meeting, closingSpeed, depth, separationSpeed,
                        100.0 * separationShare(), damage > 0.0 ? 100.0 * damageClosing / damage : 0.0);
    }
}

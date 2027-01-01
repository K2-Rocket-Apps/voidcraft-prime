package dev.voidcraft.engine.lab;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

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
 * @param firstOver       first over-limit step of the worst part, if any
 * @param peak            what else touched these bodies when their separation speed first peaked
 */
public record MeetingReport(Meeting meeting, long touchedAt, double closingSpeed, double hitSpeed,
        double separationSpeed, double centresApart, double depth, double damage, double damageClosing,
        Optional<Peak> peak, Optional<Peak> firstOver) {

    public MeetingReport(Meeting meeting, long touchedAt, double closingSpeed, double hitSpeed,
            double separationSpeed, double centresApart, double depth, double damage, double damageClosing,
            Optional<Peak> peak) {
        this(meeting, touchedAt, closingSpeed, hitSpeed, separationSpeed, centresApart, depth, damage, damageClosing,
                peak, Optional.empty());
    }

    /** One other contact's change to the pair's separation speed along the original line, in m/s. */
    public record Push(String by, String on, double apart) {
    }

    /** Observation only. A third ship's push counts in full and never changes the acceptance rule. */
    public record Peak(long step, Meeting pair, boolean direct, double before, double after, double turning,
            double directChange, double hitSpeed, List<Push> others) {
        public Peak {
            others = List.copyOf(others);
        }

        String detail(String label) {
            double other = others.stream().mapToDouble(Push::apart).sum();
            double rest = after - before - directChange - other;
            StringBuilder out = new StringBuilder(String.format(Locale.ROOT,
                    "%n    %s step %d, %s, %s, centres %+.3f to %+.3f m/s, shared turn %.3f m/s"
                            + ", direct change %+.3f m/s, other contacts %+.3f m/s, remainder %+.3f m/s"
                            + ", limit %.3f m/s", label, step, pair, direct ? "contact recorded" : "no direct push",
                    before, after, turning, directChange, other, rest, CrashJudge.SEPARATION * hitSpeed));
            for (Push push : others) {
                out.append(String.format(Locale.ROOT, ", %s on %s %+.2f m/s", push.by(), push.on(), push.apart()));
            }
            return out.toString();
        }
    }

    public MeetingReport {
        Objects.requireNonNull(meeting, "meeting");
        Objects.requireNonNull(peak, "peak");
        Objects.requireNonNull(firstOver, "firstOver");
    }

    /** Separation speed as a share of the speed they had hit with. */
    public double separationShare() {
        return hitSpeed <= 0.0 ? 0.0 : separationSpeed / hitSpeed;
    }

    @Override
    public String toString() {
        String turning = centresApart <= separationSpeed + 0.005 ? ""
                : String.format(Locale.ROOT, ", %.2f m/s with what the two turned as one", centresApart);
        String reference = hitSpeed == closingSpeed ? "" : String.format(Locale.ROOT, " of %.2f m/s", hitSpeed);
        return touchedAt < 0 ? meeting + ": never touched"
                : String.format(Locale.ROOT, "%s: met at %.1f m/s, %.1f blocks deep, came apart at %.2f m/s"
                        + " (%.1f%%%s%s),"
                        + " %.0f%% of the damage while closing", meeting, closingSpeed, depth, separationSpeed,
                        100.0 * separationShare(), reference, turning,
                        damage > 0.0 ? 100.0 * damageClosing / damage : 0.0)
                        + firstOver.map(sample -> sample.detail("first over limit")).orElse("")
                        + peak.map(sample -> sample.detail("peak")).orElse("");
    }
}

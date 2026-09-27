package dev.voidcraft.client.sensor;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure derivation behind the Science HUD: joining one observer's disclosed contacts with their own
 * scan progress, reading their own designated solution, and reading the locks, the interference
 * band and the point-defense array setting their own seat reported — nothing here touches
 * rendering, so it is exercised directly rather than through a real screen.
 */
public final class ScienceHudPresentation {

    private ScienceHudPresentation() {
    }

    /**
     * One contact's base picture, joined with its own scan progress.
     *
     * @param token the observer's opaque handle on the contact
     * @param confidencePermille how far the disclosed values may have drifted
     * @param ageTicks ticks since the observation these values came from
     * @param facts a short, human-readable description of every fact disclosed about this contact
     * @param tier the depth currently held
     * @param deepestReachable the deepest tier this observer's own arrays can ever earn
     * @param progressPermille how far towards the next tier this observer is, 0 to 1000
     * @param uncertaintyBand which band the plot's uncertainty falls in
     * @param uncertaintyBandCount how many bands the scale has
     * @param disclosed the disclosed facts themselves, for a surface that words each one for itself
     */
    public record ContactRow(
            ContactToken token,
            int confidencePermille,
            int ageTicks,
            List<String> facts,
            ScanTier tier,
            ScanTier deepestReachable,
            int progressPermille,
            int uncertaintyBand,
            int uncertaintyBandCount,
            List<DisclosedField> disclosed) {

        public ContactRow {
            facts = List.copyOf(facts);
            disclosed = List.copyOf(disclosed);
        }
    }

    /**
     * The observer's own designated firing solution.
     *
     * @param qualityPermille what guidance can do with it, 0 to 1000
     * @param ageTicks how old the observation behind it is
     * @param hasSubsystem whether a subsystem, rather than the whole hull, is designated
     * @param staleSubsystem whether the designated subsystem's analysis has aged past its window
     */
    public record SolutionRow(int qualityPermille, int ageTicks, boolean hasSubsystem, boolean staleSubsystem) {
    }

    /**
     * One of the observer's own locks.
     *
     * <p>Every field is one the seat already received, and the set is deliberately the whole of
     * {@link LockProjection}: there is nothing on a lock a console may be shown that it may not be
     * shown here, because the narrowing that matters already happened on the server.
     *
     * @param contact the observer's own opaque handle on the locked contact
     * @param state where the lock sits in its lifecycle
     * @param cause why it last moved, which is what tells a jammed crew apart from an unlucky one
     * @param qualityPermille what this lock delivers to guidance, 0 to 1000
     * @param progressPermille how far this acquisition has got, 0 to 1000
     * @param interference how hard this observer's own suite is being interfered with on this lock
     */
    public record LockRow(
            ContactToken contact,
            LockState state,
            LockCause cause,
            int qualityPermille,
            int progressPermille,
            InterferenceBand interference) {

        /**
         * Whether this lock may steer a weapon.
         *
         * @return true when the state guides
         */
        public boolean guiding() {
            return state.guiding();
        }
    }

    /**
     * How the observer's own hull's point-defense array is set.
     *
     * <p>A hull has any number of mounts and each holds its own mode, so the readout carries both
     * the one word a crew reads at a glance and the counts behind it. It names no mount: the seat was
     * never told where they are.
     *
     * @param headline the mode every mount shares, or {@link Headline#MIXED} when they disagree
     * @param mounts how many operational mounts the readout describes, at least one
     * @param auto mounts that engage qualifying threats without an order
     * @param manual mounts that engage only when ordered
     * @param off mounts that never engage
     */
    public record PointDefenseRow(Headline headline, int mounts, int auto, int manual, int off) {

        /** The one word a crew reads first: what the whole array is doing, or that it is not one thing. */
        public enum Headline {

            /** Every mount is switched off. */
            OFF,

            /** Every mount engages on its own. */
            AUTO,

            /** Every mount waits for an order. */
            MANUAL,

            /** The mounts are not all in the same mode. */
            MIXED
        }
    }

    /**
     * Every contact this observer holds, joined with its own scan progress.
     *
     * <p>A contact with no matching progress entry is omitted rather than shown with a guessed
     * progress — {@code ScienceProjector} produces one progress entry per projectable contact, so
     * a missing entry means the report itself is inconsistent, and the HUD is not the place to
     * paper over that.
     *
     * @param report the observer's whole Science picture
     * @return one row per contact that has a matching progress entry
     */
    public static List<ContactRow> rowsOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        List<ContactRow> rows = new ArrayList<>(report.knowledge().contacts().size());
        for (ContactProjection contact : report.knowledge().contacts()) {
            progressFor(report, contact.token()).ifPresent(progress -> rows.add(new ContactRow(
                    contact.token(),
                    contact.confidence().permille(),
                    contact.ageTicks(),
                    factsOf(contact),
                    progress.tier(),
                    progress.deepestReachable(),
                    progress.progressPermille(),
                    progress.uncertaintyBand(),
                    progress.uncertaintyBandCount(),
                    contact.fields())));
        }
        return List.copyOf(rows);
    }

    /**
     * Whether a report holds no picture at all: no contact, no scan, no solution, no lock, no
     * interference and no point-defense readout.
     *
     * <p>That is what the server sends a seat that stood up, as its last report, and what a seat that
     * sees nothing looks like. The corner HUD draws nothing for it, so a crew member who has left the
     * station is not left looking at the picture they had when they stood. The Tactical console's
     * plot view still draws an empty sky for it, because a player at that console is seated and "no
     * contacts held" is their answer.
     *
     * @param report the observer's whole Science picture
     * @return true when there is nothing in it to show
     */
    public static boolean vacant(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        return report.knowledge().contacts().isEmpty()
                && report.progress().isEmpty()
                && report.solution().isEmpty()
                && report.locks().isEmpty()
                && report.interference() == InterferenceBand.NONE
                && report.pointDefense().isEmpty();
    }

    /**
     * Issue #164's tactical plot of every contact this observer holds, decided from this report
     * alone. {@link ContactPlotPresentation#plotOf} has the rules; this is the HUD's one entry to it,
     * beside the rows the other surfaces read.
     *
     * @param report the observer's whole Science picture
     * @return the plot
     */
    public static ContactPlot plotOf(ScienceProjection report) {
        return ContactPlotPresentation.plotOf(report);
    }

    /**
     * A short, human-readable description of every fact this contact discloses.
     *
     * <p>Each shape {@link DisclosedValue} may take carries exactly the resolution the observer
     * earned and nothing finer — a bucket stays an index out of a bucket count, never the value it
     * stands for — so describing a fact here can never disclose more than the wire value already
     * did.
     */
    private static List<String> factsOf(ContactProjection contact) {
        List<String> facts = new ArrayList<>(contact.fields().size());
        for (DisclosedField field : contact.fields()) {
            facts.add(describe(field));
        }
        return List.copyOf(facts);
    }

    private static String describe(DisclosedField field) {
        String name = field.field().name();
        DisclosedValue value = field.value();
        if (value instanceof DisclosedValue.Existence) {
            return name;
        } else if (value instanceof DisclosedValue.Bucket bucket) {
            return name + "=" + bucket.index() + "/" + bucket.bucketCount();
        } else if (value instanceof DisclosedValue.Exact exact) {
            return name + "=" + exact.value();
        } else if (value instanceof DisclosedValue.Vector vector) {
            return name + "=(" + vector.x() + "," + vector.y() + "," + vector.z() + ")";
        }
        // Sealed to exactly these four shapes today. A fifth shape must be described here
        // deliberately rather than silently rendering as if it carried no value at all.
        throw new IllegalArgumentException(
                "unrenderable disclosed value shape: " + value.getClass().getSimpleName());
    }

    /**
     * This observer's own designated solution, if they hold one.
     *
     * @param report the observer's whole Science picture
     * @return the solution row, empty when nothing is designated
     */
    public static Optional<SolutionRow> solutionRowOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        return report.solution().map(solution -> new SolutionRow(
                solution.qualityPermille(),
                solution.ageTicks(),
                solution.subsystemIndex().isPresent(),
                solution.staleSubsystem()));
    }

    /**
     * Every lock this observer holds, in the order the report carries them.
     *
     * <p>The order is the server's, and deliberately so: {@code LockProjector} already sorts
     * guiding locks first and then by the observer's own contact token, which is both what a
     * console wants and what keeps the report equal to the last one when nothing changed. Re-sorting
     * here would only make the two disagree.
     *
     * @param report the observer's whole Science picture
     * @return one row per lock
     */
    public static List<LockRow> lockRowsOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        List<LockRow> rows = new ArrayList<>(report.locks().size());
        for (LockProjection lock : report.locks()) {
            rows.add(new LockRow(
                    lock.contact(),
                    lock.state(),
                    lock.cause(),
                    lock.deliveredQualityPermille(),
                    lock.progressPermille(),
                    lock.interference()));
        }
        return List.copyOf(rows);
    }

    /**
     * The band this observer's own suite reports, when there is something to report.
     *
     * <p>{@link InterferenceBand#NONE} produces no line at all. A readout that permanently says
     * "interference: none" is a readout a crew stops reading, and the whole value of this line is
     * that its appearance is itself the information — the band above it is the honest
     * self-observation a jammed suite is owed, and it says nothing about who is jamming.
     *
     * @param report the observer's whole Science picture
     * @return the band, empty when the suite measured nothing
     */
    public static Optional<InterferenceBand> interferenceRowOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        return report.interference() == InterferenceBand.NONE
                ? Optional.empty()
                : Optional.of(report.interference());
    }

    /**
     * How this observer's own point-defense array is set, when the seat was told.
     *
     * <p>The headline is derived here rather than sent: the wire carries the three counts, which is
     * the whole truth, and "AUTO" against "MIXED" is a presentation decision about how to say it.
     * Only a mode holding every mount earns its own word; one stray mount in another mode makes the
     * array {@code MIXED}, because a readout that said "AUTO" over an array with a mount off would
     * tell a crew under fire that something was armed when it was not.
     *
     * @param report the observer's whole Science picture
     * @return the row, empty when the seat is not entitled to it or the hull has no such mount
     */
    public static Optional<PointDefenseRow> pointDefenseRowOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        return report.pointDefense().map(projection -> new PointDefenseRow(
                headlineOf(projection),
                projection.total(),
                projection.auto(),
                projection.manual(),
                projection.off()));
    }

    private static PointDefenseRow.Headline headlineOf(PointDefenseProjection projection) {
        int total = projection.total();
        if (projection.auto() == total) {
            return PointDefenseRow.Headline.AUTO;
        }
        if (projection.manual() == total) {
            return PointDefenseRow.Headline.MANUAL;
        }
        if (projection.off() == total) {
            return PointDefenseRow.Headline.OFF;
        }
        return PointDefenseRow.Headline.MIXED;
    }

    private static Optional<ScanProgressProjection> progressFor(ScienceProjection report, ContactToken token) {
        for (ScanProgressProjection progress : report.progress()) {
            if (progress.contact().equals(token)) {
                return Optional.of(progress);
            }
        }
        return Optional.empty();
    }
}

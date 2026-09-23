package dev.voidcraft.client.sensor;

import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #164's tactical plot, decided: every contact this observer holds, placed where their own
 * disclosed bearing and range band put it, and the one thing their own suite reports about being
 * jammed.
 *
 * <p><b>This is what the observer knows, not what is there.</b> Every value below is read from one
 * {@code ScienceProjection} by {@link ContactPlotPresentation} and nothing else. A contact is never
 * drawn as a point: it is drawn as the region its disclosed buckets span — a bearing sector crossed
 * with a range band — because that region is exactly the resolution the observer earned, and a dot
 * anywhere inside it would claim a precision nobody sent. Where a field was not disclosed the region
 * spans the whole of that axis instead of guessing a value along it.
 *
 * <p><b>There is no field here that could tell a decoy from a ship.</b> A decoy arrives as a
 * contact and the plot is a function of what a contact discloses; nothing on {@link Contact}
 * names where a contact came from beyond the {@code Provenance} the wire already carries, which a
 * spoof imitates. {@code ContactPlotDecoyTest} proves two contacts with the same disclosed values
 * decide the same entry.
 *
 * @param contacts one entry per contact the report carries, in the report's order
 * @param jamming the observer's own suite's interference, which says nothing about where it comes
 *     from
 */
public record ContactPlot(List<Contact> contacts, Jamming jamming) {

    public ContactPlot {
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(jamming, "jamming");
        contacts = List.copyOf(contacts);
    }

    /** The plot before any report has arrived: no contacts and no interference. */
    public static final ContactPlot EMPTY = new ContactPlot(List.of(), Jamming.of(InterferenceBand.NONE));

    /**
     * How much of a contact's position the observer earned.
     *
     * <p>Only {@link #PLOTTED} has both a bearing and a range. The two one-axis cases exist because
     * the disclosure matrix could separate them one day and the plot must not invent the missing
     * axis when it does; today {@code BEARING} and {@code RANGE_BAND} are disclosed at the same
     * tier, so a real report produces {@link #PLOTTED} or {@link #UNPLOTTED}.
     */
    public enum Placement {

        /** Bearing and range both disclosed: the region is one sector of one band. */
        PLOTTED,

        /** Bearing only: the region is the sector across every range band. */
        BEARING_ONLY,

        /** Range only: the region is the whole ring of that band. */
        RANGE_ONLY,

        /**
         * No position at all: a contact at tier {@code NONE}, or a {@code LOST} one that is no
         * longer plotted. It is listed, never drawn on the plot.
         */
        UNPLOTTED
    }

    /**
     * How live a track is, from the contact's own authoritative lifecycle state.
     *
     * <p>The server decides when a track is degraded or stale ({@code ContactState}'s javadoc: "a
     * stale marker on a display is authoritative rather than a rendering guess"), so the plot reads
     * the state rather than inventing an age threshold. The age itself still fades the drawing —
     * see {@link Contact#fade} — so two stale contacts of different ages look different too.
     */
    public enum Freshness {

        /** Acquiring or tracked: a live return. */
        LIVE,

        /** Missed refreshes, still plotted with falling confidence. */
        DEGRADED,

        /** Long past refresh: plotted as a memory and marked so. */
        STALE,

        /** No longer plotted as a position; held only so reacquisition is cheaper. */
        LOST
    }

    /**
     * What the observer believes the contact is aligned with.
     *
     * @param relationBucket the disclosed {@code IFF_RELATION} bucket, empty when it was not
     *     disclosed — in which case the contact is unidentified and is drawn as unidentified,
     *     never as a default relation
     * @param relationBucketCount how many buckets that scale has, zero when unidentified
     */
    public record Identification(Optional<Integer> relationBucket, int relationBucketCount) {

        /** The identification a contact without a disclosed relation carries. */
        public static final Identification UNIDENTIFIED = new Identification(Optional.empty(), 0);

        public Identification {
            Objects.requireNonNull(relationBucket, "relationBucket");
            if (relationBucket.isEmpty() != (relationBucketCount == 0)) {
                throw new IllegalArgumentException("a relation needs a scale, and only a relation has one");
            }
        }

        /**
         * Whether the observer has earned any relation at all.
         *
         * @return false for an unidentified contact
         */
        public boolean identified() {
            return relationBucket.isPresent();
        }
    }

    /**
     * One contact, as the plot draws it.
     *
     * @param token the observer's opaque handle on it
     * @param placement how much of its position was disclosed
     * @param bearingFromDegrees the sector's clockwise-from-north start, 0 to 360
     * @param bearingToDegrees the sector's end, greater than the start, at most 360
     * @param rangeFrom the band's inner edge as a fraction of the plot's radius, 0 to 1
     * @param rangeTo the band's outer edge as a fraction of the plot's radius, 0 to 1
     * @param uncertaintyBand how loose the observer's own fix is, 0 the tightest
     * @param uncertaintyBandCount how many bands that scale has
     * @param confidencePermille how far the values may have drifted, 0 to 1000
     * @param ageTicks ticks since the observation the values came from
     * @param freshness how live the track is
     * @param fade how strongly to draw it, 1 for a fresh return down to {@link
     *     ContactPlotPresentation#FADE_FLOOR} for an old one
     * @param tier the depth currently held
     * @param deepestReachable the deepest tier this observer's own arrays can earn; the contact's own
     *     tier when {@code scanKnown} is false, and then not to be shown
     * @param progressPermille how far towards the next tier, 0 to 1000; zero and not to be shown when
     *     {@code scanKnown} is false
     * @param scanKnown whether the report carried this contact's scan progress at all; without it,
     *     what another scan would buy is unknown, and is shown as unknown rather than as "max"
     * @param identification what the observer believes it is aligned with
     * @param facts every other disclosed field, exactly as the report carried it, in the report's
     *     order — size, motion, shields, weapons and whatever deeper scans earned; the fields the plot
     *     draws as geometry or identity ({@code PRESENCE}, {@code BEARING}, {@code RANGE_BAND},
     *     {@code IFF_RELATION}) are not repeated here
     */
    public record Contact(
            ContactToken token,
            Placement placement,
            double bearingFromDegrees,
            double bearingToDegrees,
            double rangeFrom,
            double rangeTo,
            int uncertaintyBand,
            int uncertaintyBandCount,
            int confidencePermille,
            int ageTicks,
            Freshness freshness,
            double fade,
            ScanTier tier,
            ScanTier deepestReachable,
            int progressPermille,
            boolean scanKnown,
            Identification identification,
            List<DisclosedField> facts) {

        public Contact {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(placement, "placement");
            Objects.requireNonNull(freshness, "freshness");
            Objects.requireNonNull(tier, "tier");
            Objects.requireNonNull(deepestReachable, "deepestReachable");
            Objects.requireNonNull(identification, "identification");
            Objects.requireNonNull(facts, "facts");
            facts = List.copyOf(facts);
            if (!(bearingFromDegrees >= 0.0 && bearingFromDegrees < bearingToDegrees && bearingToDegrees <= 360.0)) {
                throw new IllegalArgumentException(
                        "bearing sector must be ordered inside 0..360, got "
                                + bearingFromDegrees + ".." + bearingToDegrees);
            }
            if (!(rangeFrom >= 0.0 && rangeFrom < rangeTo && rangeTo <= 1.0)) {
                throw new IllegalArgumentException(
                        "range band must be ordered inside 0..1, got " + rangeFrom + ".." + rangeTo);
            }
        }

        /**
         * The tier another scan would reach, when there is one this observer's arrays can earn.
         *
         * @return the next tier, empty when the contact is already as deep as this suite reaches or
         *     when the report did not say
         */
        public Optional<ScanTier> nextTier() {
            if (!scanKnown || tier.atLeast(deepestReachable)) {
                return Optional.empty();
            }
            return Optional.of(ScanTier.values()[tier.ordinal() + 1]);
        }

        /**
         * Whether the contact is drawn on the plot at all.
         *
         * @return false for an unplotted contact, which is only listed
         */
        public boolean drawn() {
            return placement != Placement.UNPLOTTED;
        }
    }

    /**
     * The observer's own suite's interference, as the plot shows it.
     *
     * <p>It is a function of the band and nothing else. The band names no emitter, no bearing, no
     * range and no count ({@code InterferenceBand}'s javadoc), so the plot cannot draw a jammed
     * sector: it degrades the whole picture evenly, which is the honest thing a suite whose noise
     * floor has risen can say. Being built from the band alone is also what guarantees the overlay
     * cannot reveal a contact the jamming suppressed — {@code ContactPlotJammingTest} proves two
     * reports with the same band and different contacts get the same overlay.
     *
     * @param band the band the suite reports
     * @param speckles how many noise speckles to scatter across the whole plot
     */
    public record Jamming(InterferenceBand band, int speckles) {

        /** Speckles per band, indexed by ordinal: none, light, moderate, severe. */
        private static final int[] SPECKLES = {0, 24, 64, 128};

        public Jamming {
            Objects.requireNonNull(band, "band");
            if (speckles < 0) {
                throw new IllegalArgumentException("speckles must not be negative, got " + speckles);
            }
        }

        /**
         * The overlay for one band.
         *
         * @param band the band the suite reports
         * @return its overlay
         */
        public static Jamming of(InterferenceBand band) {
            Objects.requireNonNull(band, "band");
            return new Jamming(band, SPECKLES[band.ordinal()]);
        }

        /**
         * Whether the suite is being interfered with at all.
         *
         * @return false for {@link InterferenceBand#NONE}
         */
        public boolean active() {
            return band != InterferenceBand.NONE;
        }

        /** The largest speckle count any band draws, which bounds the overlay's per-frame cost. */
        public static int maximumSpeckles() {
            return SPECKLES[SPECKLES.length - 1];
        }
    }
}

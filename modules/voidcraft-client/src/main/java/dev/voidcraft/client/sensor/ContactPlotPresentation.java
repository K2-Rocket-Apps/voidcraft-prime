package dev.voidcraft.client.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Issue #164: the pure derivation behind the tactical plot — one {@link ScienceProjection} in, one
 * {@link ContactPlot} out, and nothing else consulted.
 *
 * <p>The plot is north-up and centred on the observer's own ship. That is not a style choice: the
 * disclosed {@code BEARING} is a compass bearing from the observer ({@code SensorGeometry
 * .bearingDegrees}: clockwise from north, north being {@code -Z}), and the only way to turn it to
 * the ship's own heading would be to read the hull's orientation from somewhere other than this
 * report, which the issue forbids. So the plot says which way north is, and draws every sector
 * where the bearing puts it.
 *
 * <p>A bucket is turned into a region with exactly its own edges — bucket {@code i} of {@code n}
 * spans {@code [i, i + 1) / n} of its scale — which is the same reading the Tactical console's own
 * bearing sector already makes. Nothing finer is derived, because nothing finer was sent.
 */
public final class ContactPlotPresentation {

    /**
     * The faintest a contact is ever drawn, however old: dim enough that a memory reads as one,
     * never so dim that the crew loses a contact they still hold.
     */
    public static final double FADE_FLOOR = 0.35;

    /**
     * The age at which a contact reaches {@link #FADE_FLOOR}: fifteen seconds, where the default
     * decay policy loses a track. This is a presentation ramp, not the server's threshold — the
     * freshness word comes from the authoritative state, and only the fade reads the age.
     */
    public static final int FADE_FULL_TICKS = 300;

    private ContactPlotPresentation() {
    }

    /**
     * The plot for one report.
     *
     * <p>A contact whose progress entry is missing is still plotted, with what another scan would buy
     * marked unknown ({@link ContactPlot.Contact#scanKnown}) rather than guessed: unlike the corner
     * readout's scan line, the plot's job is to show every contact the observer holds, and a missing
     * progress row does not make a held contact disappear from the sky.
     *
     * @param report the observer's whole Science picture
     * @return the plot
     */
    public static ContactPlot plotOf(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        List<ContactProjection> contacts = report.knowledge().contacts();
        List<ContactPlot.Contact> plotted = new ArrayList<>(contacts.size());
        for (ContactProjection contact : contacts) {
            plotted.add(entryOf(contact, progressFor(report, contact)));
        }
        return new ContactPlot(plotted, ContactPlot.Jamming.of(report.interference()));
    }

    private static ContactPlot.Contact entryOf(ContactProjection contact, Optional<ScanProgressProjection> progress) {
        Optional<DisclosedValue.Bucket> bearing = bucketOf(contact, KnowledgeField.BEARING);
        Optional<DisclosedValue.Bucket> range = bucketOf(contact, KnowledgeField.RANGE_BAND);
        ContactPlot.Placement placement = placementOf(contact.state(), bearing.isPresent(), range.isPresent());
        boolean positioned = placement != ContactPlot.Placement.UNPLOTTED;
        double bearingFrom = 0.0;
        double bearingTo = 360.0;
        if (positioned && bearing.isPresent()) {
            bearingFrom = lowerEdge(bearing.get()) * 360.0;
            bearingTo = upperEdge(bearing.get()) * 360.0;
        }
        double rangeFrom = 0.0;
        double rangeTo = 1.0;
        if (positioned && range.isPresent()) {
            rangeFrom = lowerEdge(range.get());
            rangeTo = upperEdge(range.get());
        }
        int band = progress.map(ScanProgressProjection::uncertaintyBand).orElseGet(() ->
                ScanProgressProjection.uncertaintyBandOf(contact.tier(), contact.confidence(),
                        ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS));
        int bandCount = progress.map(ScanProgressProjection::uncertaintyBandCount)
                .orElse(ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS);
        return new ContactPlot.Contact(
                contact.token(),
                placement,
                bearingFrom,
                bearingTo,
                rangeFrom,
                rangeTo,
                band,
                bandCount,
                contact.confidence().permille(),
                contact.ageTicks(),
                freshnessOf(contact.state()),
                fadeOf(contact.ageTicks()),
                contact.tier(),
                progress.map(ScanProgressProjection::deepestReachable).orElse(contact.tier()),
                progress.map(ScanProgressProjection::progressPermille).orElse(0),
                progress.isPresent(),
                identificationOf(contact),
                factsOf(contact));
    }

    /**
     * Where a contact can be drawn: a {@code LOST} contact is held without a plotted position
     * ({@code ContactState#plotted}), so it is listed whatever fields it still carries.
     */
    static ContactPlot.Placement placementOf(ContactState state, boolean bearing, boolean range) {
        if (!state.plotted() || (!bearing && !range)) {
            return ContactPlot.Placement.UNPLOTTED;
        }
        if (bearing && range) {
            return ContactPlot.Placement.PLOTTED;
        }
        return bearing ? ContactPlot.Placement.BEARING_ONLY : ContactPlot.Placement.RANGE_ONLY;
    }

    static ContactPlot.Freshness freshnessOf(ContactState state) {
        return switch (state) {
            case ACQUIRING, TRACKED -> ContactPlot.Freshness.LIVE;
            case DEGRADED -> ContactPlot.Freshness.DEGRADED;
            case STALE -> ContactPlot.Freshness.STALE;
            case LOST -> ContactPlot.Freshness.LOST;
            // ContactProjection refuses both of these, so a report can never carry one.
            case UNDETECTED, DROPPED -> throw new IllegalArgumentException(state + " is never disclosed");
        };
    }

    /**
     * How strongly to draw a contact of a given age: full for a fresh return, falling linearly to
     * {@link #FADE_FLOOR} at {@link #FADE_FULL_TICKS} and staying there.
     *
     * @param ageTicks ticks since the observation, non-negative
     * @return the fade, in {@code [FADE_FLOOR, 1]}
     */
    public static double fadeOf(int ageTicks) {
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        double through = Math.min(1.0, ageTicks / (double) FADE_FULL_TICKS);
        return 1.0 - through * (1.0 - FADE_FLOOR);
    }

    /**
     * The contact's disclosed relation, or {@link ContactPlot.Identification#UNIDENTIFIED}. A
     * relation the observer did not earn is not replaced with a default one: unknown stays unknown.
     */
    private static ContactPlot.Identification identificationOf(ContactProjection contact) {
        return bucketOf(contact, KnowledgeField.IFF_RELATION)
                .map(bucket -> new ContactPlot.Identification(Optional.of(bucket.index()), bucket.bucketCount()))
                .orElse(ContactPlot.Identification.UNIDENTIFIED);
    }

    /** The fields the plot already draws as a region or an identity, which the fact line does not repeat. */
    private static final Set<KnowledgeField> DRAWN =
            EnumSet.of(KnowledgeField.PRESENCE, KnowledgeField.BEARING, KnowledgeField.RANGE_BAND,
                    KnowledgeField.IFF_RELATION);

    /**
     * Every other disclosed field, unchanged. Nothing is summarised or reinterpreted here: each entry
     * is the value the report carried, at the resolution it carried it.
     */
    private static List<DisclosedField> factsOf(ContactProjection contact) {
        List<DisclosedField> facts = new ArrayList<>(contact.fields().size());
        for (DisclosedField entry : contact.fields()) {
            if (!DRAWN.contains(entry.field())) {
                facts.add(entry);
            }
        }
        return facts;
    }

    private static Optional<DisclosedValue.Bucket> bucketOf(ContactProjection contact, KnowledgeField field) {
        for (DisclosedField entry : contact.fields()) {
            if (entry.field() == field && entry.value() instanceof DisclosedValue.Bucket bucket) {
                return Optional.of(bucket);
            }
        }
        return Optional.empty();
    }

    private static double lowerEdge(DisclosedValue.Bucket bucket) {
        return bucket.index() / (double) bucket.bucketCount();
    }

    private static double upperEdge(DisclosedValue.Bucket bucket) {
        return (bucket.index() + 1) / (double) bucket.bucketCount();
    }

    private static Optional<ScanProgressProjection> progressFor(ScienceProjection report, ContactProjection contact) {
        for (ScanProgressProjection progress : report.progress()) {
            if (progress.contact().equals(contact.token())) {
                return Optional.of(progress);
            }
        }
        return Optional.empty();
    }
}

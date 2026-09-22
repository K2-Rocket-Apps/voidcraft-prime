package dev.voidcraft.client.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Issue #164: per-observer Science reports for the tactical plot's tests, built as a projector would. */
public final class PlotFixtures {

    private PlotFixtures() {
    }

    /** A BASIC detection: presence, a coarse bearing, a coarse range, a size and a motion state. */
    public static ContactProjection basic(long token, int bearingBucket, int rangeBucket) {
        return contact(token, ContactState.TRACKED, ScanTier.BASIC, 900, 10, List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(bearingBucket, 4)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(rangeBucket, 4)),
                new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(1, 4)),
                new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(1, 2))));
    }

    /** A BETTER classification: banded bearing and range, and a disclosed relation. */
    public static ContactProjection classified(long token, int bearingBucket, int rangeBucket, int relation) {
        return contact(token, ContactState.TRACKED, ScanTier.BETTER, 800, 20, List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(bearingBucket, 16)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(rangeBucket, 16)),
                new DisclosedField(KnowledgeField.IFF_RELATION, new DisclosedValue.Bucket(relation, 4))));
    }

    /** A contact whose depth has decayed to nothing: it discloses no field at all. */
    public static ContactProjection unscanned(long token) {
        return contact(token, ContactState.DEGRADED, ScanTier.NONE, 200, 60, List.of());
    }

    public static ContactProjection contact(
            long token, ContactState state, ScanTier tier, int confidence, int age, List<DisclosedField> fields) {
        return new ContactProjection(new ContactToken(token), state, tier, new Confidence(confidence), age,
                Provenance.OWN_SENSORS, Set.of(), fields);
    }

    /** The same contact re-stated with a different lifecycle state and age. */
    public static ContactProjection aged(ContactProjection contact, ContactState state, int age) {
        return new ContactProjection(contact.token(), state, contact.tier(), contact.confidence(), age,
                contact.provenance(), contact.grants(), contact.fields());
    }

    /** The same contact under another observer-local token: what a second contact with equal values looks like. */
    public static ContactProjection retokened(ContactProjection contact, long token) {
        return new ContactProjection(new ContactToken(token), contact.state(), contact.tier(), contact.confidence(),
                contact.ageTicks(), contact.provenance(), contact.grants(), contact.fields());
    }

    /** One progress entry per contact, as {@code ScienceProjector} produces, reaching for DEEP. */
    public static ScienceProjection report(InterferenceBand band, ContactProjection... contacts) {
        List<ScanProgressProjection> progress = new ArrayList<>();
        for (ContactProjection contact : contacts) {
            progress.add(new ScanProgressProjection(contact.token(), contact.tier(), ScanTier.DEEP, 450,
                    ScanProgressProjection.uncertaintyBandOf(contact.tier(), contact.confidence(),
                            ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS),
                    ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS));
        }
        return new ScienceProjection(new KnowledgeProjection(1L, List.of(contacts)), progress, Optional.empty(),
                List.of(), band, Optional.empty());
    }

    public static ScienceProjection report(ContactProjection... contacts) {
        return report(InterferenceBand.NONE, contacts);
    }

    /** A plot entry with its token replaced, for comparing two entries that differ only in their handle. */
    public static ContactPlot.Contact withToken(ContactPlot.Contact entry, long token) {
        return new ContactPlot.Contact(new ContactToken(token), entry.placement(), entry.bearingFromDegrees(),
                entry.bearingToDegrees(), entry.rangeFrom(), entry.rangeTo(), entry.uncertaintyBand(),
                entry.uncertaintyBandCount(), entry.confidencePermille(), entry.ageTicks(), entry.freshness(),
                entry.fade(), entry.tier(), entry.deepestReachable(), entry.progressPermille(), entry.scanKnown(),
                entry.identification(), entry.facts());
    }
}

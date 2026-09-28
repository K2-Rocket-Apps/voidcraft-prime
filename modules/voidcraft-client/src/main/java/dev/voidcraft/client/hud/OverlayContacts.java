package dev.voidcraft.client.hud;

import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One Science report, decoded once for the conformal overlay: every contact it carries, ranked, and
 * the seat's own interference band.
 *
 * <p>This is the only place the overlay reads a {@link ScienceProjection}, and it reads nothing
 * else — no world, no player, no server object, even on an integrated server. What the overlay knows
 * about a contact is what this class copied out of the report's disclosed fields; the per-frame work
 * in {@link TacticalOverlay} only projects those values into a view.
 *
 * <p>It is rebuilt when a new report object arrives, a few times a second, so the allocation here is
 * per report rather than per frame.
 *
 * @param contacts every contact in the report, most important first ({@link OverlayContact.Priority}),
 *     the report's order within a rank
 * @param jamming this seat's own suite's interference band and the noise wash it earns — the same
 *     function of the band alone the tactical plot draws, which names no direction
 */
public record OverlayContacts(List<OverlayContact> contacts, ContactPlot.Jamming jamming) {

    /** The overlay before any report has arrived: nothing held, nothing jammed. */
    public static final OverlayContacts EMPTY =
            new OverlayContacts(List.of(), ContactPlot.Jamming.of(InterferenceBand.NONE));

    private static final double CENTIMETRES_PER_METRE = 100.0;

    public OverlayContacts {
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(jamming, "jamming");
        contacts = List.copyOf(contacts);
    }

    /**
     * Decodes one report.
     *
     * @param report the seat's whole Science picture
     * @return the overlay's reading of it
     */
    public static OverlayContacts of(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        Optional<ContactToken> designated = report.solution().map(TargetSolutionProjection::contact);
        List<OverlayContact> decoded = new ArrayList<>(report.knowledge().contacts().size());
        for (ContactProjection contact : report.knowledge().contacts()) {
            decoded.add(contactOf(contact, progressFor(report, contact.token()), lockFor(report, contact.token()),
                    designated.filter(contact.token()::equals).isPresent()));
        }
        // A stable sort: within a rank, the report's own order.
        decoded.sort(Comparator.comparing(OverlayContact::priority));
        return new OverlayContacts(decoded, ContactPlot.Jamming.of(report.interference()));
    }

    private static OverlayContact contactOf(
            ContactProjection contact,
            Optional<ScanProgressProjection> progress,
            Optional<LockProjection> lock,
            boolean selected) {
        Optional<DisclosedValue.Vector> position = vectorOf(contact, KnowledgeField.ESTIMATED_POSITION);
        Optional<DisclosedValue.Vector> velocity = vectorOf(contact, KnowledgeField.ESTIMATED_VELOCITY);
        Optional<DisclosedValue.Bucket> bearing = bucketOf(contact, KnowledgeField.BEARING);
        Optional<DisclosedValue.Bucket> range = bucketOf(contact, KnowledgeField.RANGE_BAND);
        Optional<DisclosedValue.Bucket> size = bucketOf(contact, KnowledgeField.SIZE_BAND);
        Optional<IffRelation> relation = bucketOf(contact, KnowledgeField.IFF_RELATION).flatMap(IffRelation::of);
        int band = progress.map(ScanProgressProjection::uncertaintyBand).orElseGet(() ->
                ScanProgressProjection.uncertaintyBandOf(contact.tier(), contact.confidence(),
                        ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS));
        int bandCount = progress.map(ScanProgressProjection::uncertaintyBandCount)
                .orElse(ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS);
        Optional<LockState> lockState = lock.map(LockProjection::state).filter(state -> state != LockState.RELEASED);
        return new OverlayContact(
                contact.token(),
                contact.state(),
                contact.ageTicks(),
                position.isPresent(),
                position.map(vector -> vector.x() / CENTIMETRES_PER_METRE).orElse(0.0),
                position.map(vector -> vector.y() / CENTIMETRES_PER_METRE).orElse(0.0),
                position.map(vector -> vector.z() / CENTIMETRES_PER_METRE).orElse(0.0),
                position.map(vector -> vector.quantum() / CENTIMETRES_PER_METRE).orElse(0.0),
                band,
                bandCount,
                bearing.isPresent(),
                bearing.map(bucket -> 360.0 * bucket.index() / bucket.bucketCount()).orElse(0.0),
                bearing.map(bucket -> 360.0 * (bucket.index() + 1) / bucket.bucketCount()).orElse(360.0),
                range.isPresent(),
                range.map(DisclosedValue.Bucket::index).orElse(0),
                range.map(DisclosedValue.Bucket::bucketCount).orElse(0),
                velocity.isPresent(),
                velocity.map(vector -> vector.x() / CENTIMETRES_PER_METRE).orElse(0.0),
                velocity.map(vector -> vector.y() / CENTIMETRES_PER_METRE).orElse(0.0),
                velocity.map(vector -> vector.z() / CENTIMETRES_PER_METRE).orElse(0.0),
                relation,
                lockState,
                lockState.isPresent() ? lock.get().progressPermille() : 0,
                selected,
                priorityOf(selected, lockState, relation),
                size.map(DisclosedValue.Bucket::index).orElse(0),
                size.map(DisclosedValue.Bucket::bucketCount).orElse(0));
    }

    /** The issue's order: selected, then locked, then hostile, then unknown, then the rest. */
    static OverlayContact.Priority priorityOf(
            boolean selected, Optional<LockState> lock, Optional<IffRelation> relation) {
        if (selected) {
            return OverlayContact.Priority.SELECTED;
        }
        if (lock.isPresent() && lock.get() != LockState.UNLOCKED) {
            return OverlayContact.Priority.LOCKED;
        }
        if (relation.isEmpty()) {
            return OverlayContact.Priority.UNKNOWN;
        }
        return switch (relation.get()) {
            case HOSTILE, SUSPECT -> OverlayContact.Priority.HOSTILE;
            case NEUTRAL, FRIENDLY -> OverlayContact.Priority.OTHER;
        };
    }

    private static Optional<DisclosedValue.Vector> vectorOf(ContactProjection contact, KnowledgeField field) {
        for (DisclosedField entry : contact.fields()) {
            if (entry.field() == field && entry.value() instanceof DisclosedValue.Vector vector) {
                return Optional.of(vector);
            }
        }
        return Optional.empty();
    }

    private static Optional<DisclosedValue.Bucket> bucketOf(ContactProjection contact, KnowledgeField field) {
        for (DisclosedField entry : contact.fields()) {
            if (entry.field() == field && entry.value() instanceof DisclosedValue.Bucket bucket) {
                return Optional.of(bucket);
            }
        }
        return Optional.empty();
    }

    private static Optional<ScanProgressProjection> progressFor(ScienceProjection report, ContactToken token) {
        for (ScanProgressProjection progress : report.progress()) {
            if (progress.contact().equals(token)) {
                return Optional.of(progress);
            }
        }
        return Optional.empty();
    }

    private static Optional<LockProjection> lockFor(ScienceProjection report, ContactToken token) {
        for (LockProjection lock : report.locks()) {
            if (lock.contact().equals(token)) {
                return Optional.of(lock);
            }
        }
        return Optional.empty();
    }
}

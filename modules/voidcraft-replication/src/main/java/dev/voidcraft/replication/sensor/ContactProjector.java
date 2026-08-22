package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeDelta;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds per-observer contact projections from authoritative knowledge.
 *
 * <p>The projector applies three filters and then hands the result to
 * {@link ContactProjection}, which applies them again. That is deliberate rather than redundant:
 * the projector decides <em>what to include</em>, and the projection refuses <em>anything it
 * should not have been given</em>. A future projector written by someone who has not read this
 * class still cannot ship a leak.
 *
 * <p>The third filter is the one that is easy to miss. A value earned at a deeper tier is dropped
 * when depth decays, rather than relabelled: a bearing earned as one of sixteen bands is still one
 * of sixteen bands after the contact falls back to a four-band tier, and sending it under the
 * shallower field would disclose the finer reading with a coarser label.
 */
public final class ContactProjector {

    private final DecayPolicy policy;

    /**
     * @param policy the decay policy the ledger ages by, used to report confidence and age
     */
    public ContactProjector(DecayPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Projects one observer's whole contact set.
     *
     * @param knowledge the observer's authoritative knowledge
     * @param now the current tick
     * @return the disclosed set at the knowledge's current version
     */
    public KnowledgeProjection project(ObserverKnowledge knowledge, TickStamp now) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(now, "now");
        List<ContactProjection> contacts = new ArrayList<>(knowledge.size());
        for (ContactRecord record : knowledge.contacts()) {
            projectContact(record, knowledge.context(), now).ifPresent(contacts::add);
        }
        return new KnowledgeProjection(knowledge.version(), contacts);
    }

    /**
     * Projects one contact.
     *
     * @param record the authoritative record
     * @param context who is being told
     * @param now the current tick
     * @return the disclosed contact, empty when this observer is told nothing about it
     */
    public Optional<ContactProjection> projectContact(
            ContactRecord record, ObserverContext context, TickStamp now) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(now, "now");
        if (!record.state().projectable()) {
            return Optional.empty();
        }
        int age = record.ageTicks(now);
        ScanTier tier = record.tier();
        Set<CommandDomain> grants = context.grants();
        List<DisclosedField> disclosed = new ArrayList<>(record.believed().size());
        for (BelievedField believed : record.believed()) {
            if (discloses(believed, tier, grants)) {
                disclosed.add(new DisclosedField(believed.field(), believed.value()));
            }
        }
        return Optional.of(new ContactProjection(
                record.token(),
                record.state(),
                tier,
                confidenceOf(record, age),
                age,
                record.provenance(),
                grants,
                disclosed));
    }

    /**
     * The change between what an observer last acknowledged and what it should hold now.
     *
     * <p>ADR-0003 puts sensor knowledge in a coalescing stream, so this is a whole-contact delta
     * rather than a per-field one: an observer that missed three updates to a contact is owed the
     * current value, not the three it missed.
     *
     * <p>A contact is in the delta because its authoritative record changed, not because its age
     * did. Age and confidence are derived from the current tick, so a projection-equality delta
     * would find every contact different on every tick and send a full snapshot twenty times a
     * second — the exact opposite of coalescing. The cost of that choice is that a client's
     * displayed age can lag by up to one {@code KnowledgeBudget} refresh window, which is what the
     * window is for.
     *
     * @param knowledge the observer's authoritative knowledge
     * @param acknowledged the projection the observer last applied
     * @param now the current tick
     * @return the delta, empty when the observer is already current
     */
    public Optional<KnowledgeDelta> delta(
            ObserverKnowledge knowledge, KnowledgeProjection acknowledged, TickStamp now) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(acknowledged, "acknowledged");
        Objects.requireNonNull(now, "now");
        KnowledgeProjection current = project(knowledge, now);
        if (current.version() <= acknowledged.version()) {
            return Optional.empty();
        }
        List<ContactProjection> changed = new ArrayList<>();
        for (ContactRecord record : knowledge.contacts()) {
            if (knowledge.versionOf(record.target()) <= acknowledged.version()) {
                continue;
            }
            projectContact(record, knowledge.context(), now).ifPresent(changed::add);
        }
        List<ContactToken> removed = new ArrayList<>();
        for (ContactProjection contact : acknowledged.contacts()) {
            if (find(current, contact.token()).isEmpty()) {
                removed.add(contact.token());
            }
        }
        if (changed.isEmpty() && removed.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(
                new KnowledgeDelta(acknowledged.version(), current.version(), changed, removed));
    }

    private boolean discloses(BelievedField believed, ScanTier tier, Set<CommandDomain> grants) {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(believed.field());
        if (!row.disclosedTo(tier, grants)) {
            return false;
        }
        return row.precisionAt(tier) == believed.precision();
    }

    private Confidence confidenceOf(ContactRecord record, int age) {
        return policy.confidenceAfter(record.confidence(), age);
    }

    private static Optional<ContactProjection> find(
            KnowledgeProjection projection, ContactToken token) {
        for (ContactProjection contact : projection.contacts()) {
            if (contact.token().equals(token)) {
                return Optional.of(contact);
            }
        }
        return Optional.empty();
    }

    /**
     * Every field one observer would receive for one contact.
     *
     * <p>Exposed for the payload tests, which assert the matrix's gates field by field at every
     * tier and role rather than trusting that a projection happened to come out right.
     *
     * @param record the authoritative record
     * @param context who is being told
     * @return the fields that would be disclosed
     */
    public List<KnowledgeField> disclosedFields(ContactRecord record, ObserverContext context) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(context, "context");
        List<KnowledgeField> fields = new ArrayList<>();
        for (BelievedField believed : record.believed()) {
            if (discloses(believed, record.tier(), context.grants())) {
                fields.add(believed.field());
            }
        }
        return List.copyOf(fields);
    }
}

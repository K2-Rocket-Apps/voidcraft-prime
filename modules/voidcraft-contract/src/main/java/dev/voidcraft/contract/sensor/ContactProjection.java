package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Everything one observer may see of one contact — and, by construction, nothing else.
 *
 * <p>This is the serialization boundary Issue #34 exists to establish. The constructor validates
 * every field against {@link DisclosureMatrix}: a field the tier does not disclose, a value whose
 * shape is finer than the tier's precision, a field whose role gate the observer's grants do not
 * satisfy, or more entries of a field than the matrix caps are all refused here. A projector
 * cannot ship a leak by forgetting a check, because there is no path that skips this one.
 *
 * <p>The type lives in {@code voidcraft-contract}, which ADR-0002's module graph allows to see
 * {@code voidcraft-model} and nothing else. The server's truth objects live in
 * {@code voidcraft-domain}. So the wire codec beside this record physically cannot name a truth
 * type: the compiler enforces the boundary before any test does.
 *
 * <p>{@code grants} travels with the projection deliberately. An observer already knows what
 * station they are sitting at, so it discloses nothing, and carrying it makes the projection
 * self-describing: the entitlement it was built under is checkable against the fields it carries
 * without consulting the server that built it.
 *
 * @param token the per-observer opaque contact identity
 * @param state where the contact sits in its lifecycle
 * @param tier the scan depth this observer has earned
 * @param confidence how far the values may have drifted
 * @param ageTicks ticks since the observation these values came from, non-negative
 * @param provenance where the knowledge came from
 * @param grants the command domains the observer's role holds
 * @param fields the disclosed values
 */
public record ContactProjection(
        ContactToken token,
        ContactState state,
        ScanTier tier,
        Confidence confidence,
        int ageTicks,
        Provenance provenance,
        Set<CommandDomain> grants,
        List<DisclosedField> fields) {

    public ContactProjection {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(grants, "grants");
        Objects.requireNonNull(fields, "fields");
        if (!state.projectable()) {
            throw new IllegalArgumentException(
                    "a " + state + " contact is not disclosed to anyone");
        }
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        grants = Set.copyOf(grants);
        fields = List.copyOf(fields);
        validate(tier, grants, fields);
    }

    /**
     * Whether this projection carries a field.
     *
     * @param field the datum
     * @return true when at least one entry of it is disclosed
     */
    public boolean carries(KnowledgeField field) {
        Objects.requireNonNull(field, "field");
        return fields.stream().anyMatch(entry -> entry.field() == field);
    }

    /**
     * The entries of one field.
     *
     * @param field the datum
     * @return the disclosed entries, empty when the field is not disclosed
     */
    public List<DisclosedField> entriesOf(KnowledgeField field) {
        Objects.requireNonNull(field, "field");
        return fields.stream().filter(entry -> entry.field() == field).toList();
    }

    private static void validate(
            ScanTier tier, Set<CommandDomain> grants, List<DisclosedField> fields) {
        Map<KnowledgeField, Integer> counts = new EnumMap<>(KnowledgeField.class);
        for (DisclosedField entry : fields) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(entry.field());
            DisclosurePrecision precision = row.precisionAt(tier);
            if (precision == DisclosurePrecision.ABSENT) {
                throw new IllegalArgumentException(
                        entry.field() + " is not disclosed at " + tier);
            }
            if (row.requiredDomain().isPresent()
                    && !grants.contains(row.requiredDomain().get())) {
                throw new IllegalArgumentException(
                        entry.field() + " requires the " + row.requiredDomain().get()
                                + " domain, which this observer does not hold");
            }
            DisclosureMatrix.requireCompatible(entry.field(), precision, entry.value());
            int count = counts.merge(entry.field(), 1, Integer::sum);
            if (count > row.maximumEntries()) {
                throw new IllegalArgumentException(
                        entry.field() + " permits " + row.maximumEntries()
                                + " entries, got " + count);
            }
        }
    }
}

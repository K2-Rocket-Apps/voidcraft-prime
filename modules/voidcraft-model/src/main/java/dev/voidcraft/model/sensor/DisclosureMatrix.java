package dev.voidcraft.model.sensor;

import dev.voidcraft.model.station.CommandDomain;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The approved field-level disclosure table: for every planned datum, what each scan tier
 * discloses, at what precision, under which role gate, and how many entries may be carried.
 *
 * <p>This table is the confidentiality boundary in executable form. Every projection validates
 * itself against it, so a projector cannot ship a field its observer has not earned even by
 * mistake, and a future sensor implementation inherits the rule rather than restating it.
 *
 * <p>Construction is total: a {@link KnowledgeField} with no row fails here, at class
 * initialisation, rather than defaulting to "not disclosed" — which would silently turn a
 * forgotten decision into a policy.
 *
 * <p>The per-field entry caps are a budget decision as much as a disclosure one. A subsystem
 * inventory is a list, and a list with no ceiling makes a deep contact's payload unboundable; the
 * caps here are what let {@link KnowledgeBudget} state a worst-case cost per deep contact that a
 * test can measure against the real wire format rather than assume.
 *
 * <p>Two properties are worth stating because they are the ones an attacker probes. Exact shield
 * frequency, subsystem inventory, subsystem health, subsystem cells, cargo, crew, power topology,
 * reactor output, structural weakness, and internal layout are {@link ScanTier#DEEP}-only
 * <em>and</em> role-gated, so a deep scan alone is not enough. And no field discloses an internal
 * component coordinate below {@code DEEP} at any precision, which is the issue's explicit
 * non-goal expressed as a table rather than as a review note.
 */
public final class DisclosureMatrix {

    /** The approved table. */
    public static final DisclosureMatrix INSTANCE = approved();

    private final Map<KnowledgeField, FieldDisclosure> rows;

    private DisclosureMatrix(Map<KnowledgeField, FieldDisclosure> rows) {
        EnumMap<KnowledgeField, FieldDisclosure> copy = new EnumMap<>(KnowledgeField.class);
        copy.putAll(rows);
        for (KnowledgeField field : KnowledgeField.values()) {
            if (!copy.containsKey(field)) {
                throw new IllegalArgumentException("no disclosure row for " + field);
            }
        }
        this.rows = copy;
    }

    /**
     * The row governing one field.
     *
     * @param field the datum
     * @return its row, never absent
     */
    public FieldDisclosure row(KnowledgeField field) {
        Objects.requireNonNull(field, "field");
        return rows.get(field);
    }

    /**
     * Every field an observer at {@code tier} holding {@code grants} may receive.
     *
     * @param tier the earned scan depth
     * @param grants the command domains the observer's role holds
     * @return the disclosed fields, in declaration order
     */
    public Set<KnowledgeField> disclosedAt(ScanTier tier, Set<CommandDomain> grants) {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(grants, "grants");
        Set<KnowledgeField> disclosed = EnumSet.noneOf(KnowledgeField.class);
        for (FieldDisclosure row : rows.values()) {
            if (row.disclosedTo(tier, grants)) {
                disclosed.add(row.field());
            }
        }
        return disclosed;
    }

    /**
     * Refuses a value whose shape does not match the precision it claims.
     *
     * <p>This is the bind between {@link DisclosurePrecision} and {@link DisclosedValue}: an
     * exact number may not travel under a banded field, and a quantised vector may not claim full
     * resolution unless the field is disclosed exactly.
     *
     * @param field the datum, for the message
     * @param precision the precision the tier grants
     * @param value the value a projector wants to ship
     */
    public static void requireCompatible(
            KnowledgeField field, DisclosurePrecision precision, DisclosedValue value) {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(precision, "precision");
        Objects.requireNonNull(value, "value");
        boolean compatible = switch (precision) {
            case ABSENT -> false;
            case EXISTENCE -> value instanceof DisclosedValue.Existence;
            case COARSE -> value instanceof DisclosedValue.Bucket;
            case BANDED -> value instanceof DisclosedValue.Bucket
                    || (value instanceof DisclosedValue.Vector vector && !vector.isFullResolution());
            case EXACT -> value instanceof DisclosedValue.Exact
                    || value instanceof DisclosedValue.Vector;
        };
        if (!compatible) {
            throw new IllegalArgumentException(
                    field + " disclosed at " + precision + " cannot carry a "
                            + value.getClass().getSimpleName());
        }
    }

    private static DisclosureMatrix approved() {
        EnumMap<KnowledgeField, FieldDisclosure> rows = new EnumMap<>(KnowledgeField.class);
        // Detection. What a contact is at all, and where to point a camera.
        put(rows, KnowledgeField.PRESENCE, existence(), existence(), existence(), none(), 1);
        put(rows, KnowledgeField.BEARING, coarse(), banded(), banded(), none(), 1);
        put(rows, KnowledgeField.RANGE_BAND, coarse(), banded(), banded(), none(), 1);
        put(rows, KnowledgeField.SIZE_BAND, coarse(), banded(), banded(), none(), 1);
        put(rows, KnowledgeField.MOTION_STATE, coarse(), coarse(), coarse(), none(), 1);

        // Classification. Kinematics an observer can plot, and which major systems exist.
        put(rows, KnowledgeField.ESTIMATED_POSITION, absent(), banded(), exact(), none(), 1);
        put(rows, KnowledgeField.ESTIMATED_VELOCITY, absent(), banded(), exact(), none(), 1);
        put(rows, KnowledgeField.IFF_RELATION, absent(), coarse(), coarse(), none(), 1);
        put(rows, KnowledgeField.HULL_INTEGRITY_BAND, absent(), banded(), banded(), none(), 1);
        put(rows, KnowledgeField.SHIELD_PRESENCE, absent(), existence(), existence(), none(), 1);
        put(rows, KnowledgeField.SHIELD_STRENGTH_BAND, absent(), banded(), banded(), none(), 1);
        put(rows, KnowledgeField.WEAPON_PRESENCE, absent(), existence(), existence(), none(), 1);
        put(rows, KnowledgeField.WEAPON_CLASS, absent(), coarse(), banded(), none(), 4);
        put(rows, KnowledgeField.ENGINE_PRESENCE, absent(), existence(), existence(), none(), 1);
        put(rows, KnowledgeField.ENGINE_OUTPUT_BAND, absent(), banded(), banded(), none(), 1);

        // Analysis. Everything below is DEEP-only and role-gated: the two gates are independent,
        // so a deep scan read by a role without the domain still discloses nothing here.
        put(rows, KnowledgeField.SHIELD_FREQUENCY_EXACT, absent(), absent(), exact(), sensors(), 1);
        put(rows, KnowledgeField.SHIELD_REGION_CHARGE, absent(), absent(), exact(), sensors(), 6);
        put(rows, KnowledgeField.WEAPON_MOUNT_CELLS, absent(), absent(), exact(), weapons(), 8);
        put(rows, KnowledgeField.SUBSYSTEM_INVENTORY, absent(), absent(), exact(), sensors(), 16);
        put(rows, KnowledgeField.SUBSYSTEM_HEALTH, absent(), absent(), exact(), sensors(), 16);
        put(rows, KnowledgeField.SUBSYSTEM_CELLS, absent(), absent(), exact(), sensors(), 16);
        put(rows, KnowledgeField.REACTOR_OUTPUT_EXACT, absent(), absent(), exact(), sensors(), 1);
        put(rows, KnowledgeField.POWER_TOPOLOGY, absent(), absent(), exact(), sensors(), 8);
        put(rows, KnowledgeField.CARGO_MANIFEST, absent(), absent(), exact(), sensors(), 8);
        put(rows, KnowledgeField.CREW_COUNT, absent(), absent(), exact(), sensors(), 1);
        put(rows, KnowledgeField.STRUCTURAL_WEAKNESS, absent(), absent(), exact(), weapons(), 4);
        put(rows, KnowledgeField.INTERNAL_LAYOUT, absent(), absent(), exact(), sensors(), 8);
        return new DisclosureMatrix(rows);
    }

    private static void put(
            EnumMap<KnowledgeField, FieldDisclosure> rows,
            KnowledgeField field,
            DisclosurePrecision atBasic,
            DisclosurePrecision atBetter,
            DisclosurePrecision atDeep,
            Optional<CommandDomain> requiredDomain,
            int maximumEntries) {
        rows.put(field, new FieldDisclosure(
                field,
                DisclosurePrecision.ABSENT,
                atBasic,
                atBetter,
                atDeep,
                requiredDomain,
                maximumEntries));
    }

    private static DisclosurePrecision absent() {
        return DisclosurePrecision.ABSENT;
    }

    private static DisclosurePrecision existence() {
        return DisclosurePrecision.EXISTENCE;
    }

    private static DisclosurePrecision coarse() {
        return DisclosurePrecision.COARSE;
    }

    private static DisclosurePrecision banded() {
        return DisclosurePrecision.BANDED;
    }

    private static DisclosurePrecision exact() {
        return DisclosurePrecision.EXACT;
    }

    private static Optional<CommandDomain> none() {
        return Optional.empty();
    }

    private static Optional<CommandDomain> sensors() {
        return Optional.of(CommandDomain.SENSORS);
    }

    private static Optional<CommandDomain> weapons() {
        return Optional.of(CommandDomain.WEAPONS);
    }
}

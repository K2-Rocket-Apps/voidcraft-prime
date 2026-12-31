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
     * Refuses a value whose shape or scale does not match the precision it claims.
     *
     * <p>This is the bind between {@link DisclosurePrecision} and {@link DisclosedValue}, and it
     * checks the scale as well as the shape. Shape alone is not enough: a sixteen-band bearing and
     * a four-band bearing are both {@code Bucket}s, so a check that only asked "is it a bucket"
     * would let a value earned at a deeper tier travel under a shallower field's label — which is
     * precisely the leak {@link dev.voidcraft.model.sensor.ScanTier} decay is supposed to prevent.
     * The scale belongs to the row, so the reduction cannot pick one and the validator another.
     *
     * @param field the datum
     * @param precision the precision the tier grants
     * @param value the value a projector wants to ship
     */
    public static void requireCompatible(
            KnowledgeField field, DisclosurePrecision precision, DisclosedValue value) {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(precision, "precision");
        Objects.requireNonNull(value, "value");
        FieldDisclosure row = INSTANCE.row(field);
        boolean compatible = switch (precision) {
            case ABSENT -> false;
            case EXISTENCE -> value instanceof DisclosedValue.Existence;
            case COARSE -> value instanceof DisclosedValue.Bucket bucket
                    && bucket.bucketCount() == row.coarseScale();
            case BANDED -> bandedFits(row, value);
            case EXACT -> exactFits(row, value);
        };
        if (!compatible) {
            throw new IllegalArgumentException(
                    field + " disclosed at " + precision + " cannot carry "
                            + describe(value) + "; the row declares coarse=" + row.coarseScale()
                            + " banded=" + row.bandedScale() + " quantum=" + row.vectorQuantum());
        }
    }

    private static boolean bandedFits(FieldDisclosure row, DisclosedValue value) {
        if (value instanceof DisclosedValue.Bucket bucket) {
            return bucket.bucketCount() == row.bandedScale();
        }
        return value instanceof DisclosedValue.Vector vector
                && row.vectorQuantum() >= 2
                && vector.quantum() == row.vectorQuantum();
    }

    private static boolean exactFits(FieldDisclosure row, DisclosedValue value) {
        if (value instanceof DisclosedValue.Vector vector) {
            return row.vectorQuantum() >= 1 && vector.isFullResolution();
        }
        return value instanceof DisclosedValue.Exact && row.vectorQuantum() == 0;
    }

    private static String describe(DisclosedValue value) {
        if (value instanceof DisclosedValue.Bucket bucket) {
            return "a " + bucket.bucketCount() + "-bucket value";
        }
        if (value instanceof DisclosedValue.Vector vector) {
            return "a vector at quantum " + vector.quantum();
        }
        return "a " + value.getClass().getSimpleName();
    }

    /**
     * The top of the scale {@link KnowledgeField#SIZE_BAND} is bucketed against, in metres of largest
     * hull dimension: bucket {@code b} of {@code n} is {@code [b, b + 1) × 512 / n} metres. Named here, in
     * the contract every reader shares, so a client that sizes a bracket from the band reads the same
     * scale the server bucketed with (ADR-0078 D5).
     */
    public static final double SIZE_SCALE_METRES = 512.0;

    /** Buckets a wide, sort-a-contact-list disclosure uses. */
    public static final int COARSE_BUCKETS = 4;

    /** Buckets a narrow, make-a-tactical-call disclosure uses. */
    public static final int BANDED_BUCKETS = 16;

    /** Grid a banded position or velocity is snapped to, in centimetres: 16 m. */
    public static final int BANDED_QUANTUM_CENTIMETRES = 1600;

    /** A field disclosed as a two-state coarse value: under way, or not. */
    private static final int MOTION_BUCKETS = 2;

    /** {@link KnowledgeField#COMBAT_STATUS}'s two states: in the fight (bucket 0), or out of it (bucket 1). */
    public static final int COMBAT_STATUS_BUCKETS = 2;

    private static DisclosureMatrix approved() {
        EnumMap<KnowledgeField, FieldDisclosure> rows = new EnumMap<>(KnowledgeField.class);
        // Detection. What a contact is at all, and where to point a camera.
        put(rows, KnowledgeField.PRESENCE, existence(), existence(), existence(), none(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.BEARING, coarse(), banded(), banded(), none(), 1,
                COARSE_BUCKETS, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.RANGE_BAND, coarse(), banded(), banded(), none(), 1,
                COARSE_BUCKETS, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.SIZE_BAND, coarse(), banded(), banded(), none(), 1,
                COARSE_BUCKETS, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.MOTION_STATE, coarse(), coarse(), coarse(), none(), 1,
                MOTION_BUCKETS, 0, 0);

        // Classification. Kinematics an observer can plot, and which major systems exist.
        put(rows, KnowledgeField.ESTIMATED_POSITION, absent(), banded(), exact(), none(), 1,
                0, 0, BANDED_QUANTUM_CENTIMETRES);
        put(rows, KnowledgeField.ESTIMATED_VELOCITY, absent(), banded(), exact(), none(), 1,
                0, 0, BANDED_QUANTUM_CENTIMETRES);
        put(rows, KnowledgeField.IFF_RELATION, absent(), coarse(), coarse(), none(), 1,
                COARSE_BUCKETS, 0, 0);
        put(rows, KnowledgeField.HULL_INTEGRITY_BAND, absent(), banded(), banded(), none(), 1,
                0, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.SHIELD_PRESENCE, absent(), existence(), existence(), none(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.SHIELD_STRENGTH_BAND, absent(), banded(), banded(), none(), 1,
                0, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.WEAPON_PRESENCE, absent(), existence(), existence(), none(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.WEAPON_CLASS, absent(), coarse(), banded(), none(), 4,
                COARSE_BUCKETS, BANDED_BUCKETS, 0);
        put(rows, KnowledgeField.ENGINE_PRESENCE, absent(), existence(), existence(), none(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.ENGINE_OUTPUT_BAND, absent(), banded(), banded(), none(), 1,
                0, BANDED_BUCKETS, 0);

        // Analysis. Everything below is DEEP-only and role-gated: the two gates are independent,
        // so a deep scan read by a role without the domain still discloses nothing here.
        put(rows, KnowledgeField.SHIELD_FREQUENCY_EXACT, absent(), absent(), exact(), sensors(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.SHIELD_REGION_CHARGE, absent(), absent(), exact(), sensors(), 6,
                0, 0, 0);
        put(rows, KnowledgeField.WEAPON_MOUNT_CELLS, absent(), absent(), exact(), weapons(), 8,
                0, 0, 1);
        put(rows, KnowledgeField.SUBSYSTEM_INVENTORY, absent(), absent(), exact(), sensors(), 16,
                0, 0, 0);
        put(rows, KnowledgeField.SUBSYSTEM_HEALTH, absent(), absent(), exact(), sensors(), 16,
                0, 0, 0);
        put(rows, KnowledgeField.SUBSYSTEM_CELLS, absent(), absent(), exact(), sensors(), 16,
                0, 0, 1);
        put(rows, KnowledgeField.REACTOR_OUTPUT_EXACT, absent(), absent(), exact(), sensors(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.POWER_TOPOLOGY, absent(), absent(), exact(), sensors(), 8,
                0, 0, 0);
        put(rows, KnowledgeField.CARGO_MANIFEST, absent(), absent(), exact(), sensors(), 8,
                0, 0, 0);
        put(rows, KnowledgeField.CREW_COUNT, absent(), absent(), exact(), sensors(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.STRUCTURAL_WEAKNESS, absent(), absent(), exact(), weapons(), 4,
                0, 0, 1);
        put(rows, KnowledgeField.INTERNAL_LAYOUT, absent(), absent(), exact(), sensors(), 8,
                0, 0, 1);

        // Issue #312: whether a contact is still in the fight, at the tier that tells whether it is
        // armed. Two buckets: in the fight, or out of it. Which state, and why, are never disclosed.
        put(rows, KnowledgeField.COMBAT_STATUS, absent(), coarse(), coarse(), none(), 1,
                COMBAT_STATUS_BUCKETS, 0, 0);

        // ADR-0134: whether the contact's exterior shell may be sent, from the tier that classifies it. No role
        // gate: it is what an optical and radar return resolves, like its size. The shell's resolution follows the
        // contact's tier (16 cells at BETTER, 32 at DEEP), and it travels on its own channel, never as this field.
        put(rows, KnowledgeField.HULL_SILHOUETTE, absent(), existence(), existence(), none(), 1,
                0, 0, 0);

        // ADR-0152 Amendment 9: personnel sensing, levels 1 and 2. Whether anyone is aboard from a classification
        // scan, how many in each sixth of the hull from a deep one, both for the SENSORS role. Where a person stands,
        // and who they are, are never a contact field.
        put(rows, KnowledgeField.LIFE_SIGNS_PRESENT, absent(), existence(), existence(), sensors(), 1,
                0, 0, 0);
        put(rows, KnowledgeField.LIFE_SIGN_REGIONS, absent(), absent(), banded(), sensors(), 6,
                0, BANDED_BUCKETS, 0);
        // ADR-0155 D2, level 3: tracks, from a deep scan only, for the TRANSPORTER role, on a 2-block grid. They are
        // built for the console's view alone (PersonnelSensing), never carried as a contact field, so the row is a
        // gate of one entry; the console view's own cap holds the tracks (TransporterConsoleView.MAX_TRACKS, 16).
        put(rows, KnowledgeField.PERSONNEL_TRACKS, absent(), absent(), exact(), transporter(), 1,
                0, 0, 2);
        // Observer-relative. No rotation, model coordinates or continuous angles leave the server.
        put(rows, KnowledgeField.SHIELD_ASPECT, absent(), absent(), banded(), weapons(), 1,
                0, 6, 0);
        put(rows, KnowledgeField.HULL_POLARIZATION, absent(), absent(), banded(), weapons(), 1,
                0, 2, 0);
        // ADR-0186: a forming warp field is read by a warp scanner, by its class, on voidcraft:warp_scan; no scan tier
        // earns it and no truth contributor fills it, so the row is a gate one entry wide that no contact carries.
        put(rows, KnowledgeField.WARP_FIELD, absent(), absent(), existence(), none(), 1,
                0, 0, 0);
        return new DisclosureMatrix(rows);
    }

    private static void put(
            EnumMap<KnowledgeField, FieldDisclosure> rows,
            KnowledgeField field,
            DisclosurePrecision atBasic,
            DisclosurePrecision atBetter,
            DisclosurePrecision atDeep,
            Optional<CommandDomain> requiredDomain,
            int maximumEntries,
            int coarseScale,
            int bandedScale,
            int vectorQuantum) {
        rows.put(field, new FieldDisclosure(
                field,
                DisclosurePrecision.ABSENT,
                atBasic,
                atBetter,
                atDeep,
                requiredDomain,
                maximumEntries,
                coarseScale,
                bandedScale,
                vectorQuantum));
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

    private static Optional<CommandDomain> transporter() {
        return Optional.of(CommandDomain.TRANSPORTER);
    }

    private static Optional<CommandDomain> weapons() {
        return Optional.of(CommandDomain.WEAPONS);
    }
}

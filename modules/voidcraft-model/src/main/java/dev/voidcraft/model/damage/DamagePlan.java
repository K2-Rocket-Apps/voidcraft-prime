package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded P7 damage plan. Mutation units are block mutations plus component health
 * changes. The plan is versioned and never contains a VS ship identity.
 *
 * @param schemaVersion plan schema (3)
 * @param ship the incarnation the plan was resolved against
 * @param hitId stable hit identity, equal to the hit sequence in the current schema
 * @param sequence per-ship hit sequence
 * @param kind ray, blast, secondary blast, or contact
 * @param causeRef the hit's provenance token, carried through to the causal record
 * @param mutations block mutations to apply atomically in P8
 * @param componentStrikes component health changes to apply atomically in P8
 * @param integrityChanges persistent per-cell integrity changes
 * @param affectedMaterials bounded distinct material identities encountered by the resolve
 * @param energy conservation account
 * @param split the connectivity observation taken for <em>this</em> plan's removals
 * @param dirtyCells cells whose topology must be invalidated after commit
 * @param secondaryProposals follow-up hits destroyed volatile cells propose for a later tick
 * @param truncated whether the resolve stopped early because the plan reached its unit ceiling
 */
public record DamagePlan(
        int schemaVersion,
        ShipHandle ship,
        long hitId,
        long sequence,
        DamageKind kind,
        String causeRef,
        List<BlockMutation> mutations,
        List<ComponentStrike> componentStrikes,
        List<BlockIntegrityChange> integrityChanges,
        List<MaterialId> affectedMaterials,
        EnergyAccount energy,
        SplitObservation split,
        List<BlockCell> dirtyCells,
        List<SecondaryProposal> secondaryProposals,
        boolean truncated) {

    public static final int SCHEMA_VERSION = 3;

    public DamagePlan {
        if (schemaVersion == 2 && kind != DamageKind.CONTACT) {
            schemaVersion = SCHEMA_VERSION;
        }
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported damage plan schema " + schemaVersion);
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(mutations, "mutations");
        Objects.requireNonNull(componentStrikes, "componentStrikes");
        Objects.requireNonNull(integrityChanges, "integrityChanges");
        Objects.requireNonNull(affectedMaterials, "affectedMaterials");
        Objects.requireNonNull(energy, "energy");
        Objects.requireNonNull(split, "split");
        Objects.requireNonNull(dirtyCells, "dirtyCells");
        Objects.requireNonNull(secondaryProposals, "secondaryProposals");
        if (hitId <= 0L || sequence <= 0L) {
            throw new IllegalArgumentException("hit id and sequence must be positive");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
        if (!kind.mayProposeSecondary() && !secondaryProposals.isEmpty()) {
            throw new IllegalArgumentException(
                    "a " + kind + " plan may not propose a further secondary blast");
        }
        mutations = List.copyOf(mutations);
        componentStrikes = List.copyOf(componentStrikes);
        integrityChanges = List.copyOf(integrityChanges);
        affectedMaterials = List.copyOf(affectedMaterials);
        dirtyCells = List.copyOf(dirtyCells);
        secondaryProposals = List.copyOf(secondaryProposals);
    }

    /** Schema-1 source constructor retained for the accepted Issue #23 fixtures. */
    public DamagePlan(
            int ignoredSchemaVersion,
            ShipHandle ship,
            long hitId,
            long sequence,
            DamageKind kind,
            String causeRef,
            List<BlockMutation> mutations,
            List<ComponentStrike> componentStrikes,
            EnergyAccount energy,
            SplitObservation split,
            List<BlockCell> dirtyCells,
            List<SecondaryProposal> secondaryProposals,
            boolean truncated) {
        this(
                legacySchema(kind),
                ship,
                hitId,
                sequence,
                kind,
                causeRef,
                mutations,
                componentStrikes,
                List.of(),
                List.of(),
                energy,
                split,
                dirtyCells,
                secondaryProposals,
                truncated);
    }

    private static int legacySchema(DamageKind kind) {
        if (kind == DamageKind.CONTACT) {
            throw new IllegalArgumentException("CONTACT requires the current damage plan schema");
        }
        return SCHEMA_VERSION;
    }

    /** Schema-2 constructor retained for callers that do not need diagnostic material names. */
    public DamagePlan(
            int schemaVersion,
            ShipHandle ship,
            long hitId,
            long sequence,
            DamageKind kind,
            String causeRef,
            List<BlockMutation> mutations,
            List<ComponentStrike> componentStrikes,
            List<BlockIntegrityChange> integrityChanges,
            EnergyAccount energy,
            SplitObservation split,
            List<BlockCell> dirtyCells,
            List<SecondaryProposal> secondaryProposals,
            boolean truncated) {
        this(
                schemaVersion,
                ship,
                hitId,
                sequence,
                kind,
                causeRef,
                mutations,
                componentStrikes,
                integrityChanges,
                List.of(),
                energy,
                split,
                dirtyCells,
                secondaryProposals,
                truncated);
    }

    /**
     * The connectivity verdict this plan observed.
     *
     * @return {@code split().verdict()}
     */
    public PartitionVerdict partition() {
        return split.verdict();
    }

    public int mutationUnits() {
        int blockUnits = integrityChanges.isEmpty() ? mutations.size() : integrityChanges.size();
        return blockUnits + componentStrikes.size();
    }

    /**
     * The smallest ship-local box containing every cell this plan dirties.
     *
     * <p>This is what makes the downstream obligation a <em>region</em> rather than a bare topic:
     * a consumer can rebuild the box instead of the ship. It is empty exactly when the plan
     * changed nothing.
     *
     * @return the bounding region, or empty for a plan with no dirty cells
     */
    public Optional<BlockRegion> dirtyRegion() {
        if (dirtyCells.isEmpty()) {
            return Optional.empty();
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : dirtyCells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return Optional.of(BlockRegion.between(
                new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
    }
}

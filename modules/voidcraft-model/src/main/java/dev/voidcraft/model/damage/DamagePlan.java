package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;

/**
 * Bounded P7 damage plan. Mutation units are block mutations plus component health
 * changes. The plan is versioned and never contains a VS ship identity.
 *
 * @param schemaVersion plan schema (1)
 * @param ship the incarnation the plan was resolved against
 * @param hitId stable hit identity, equal to the hit sequence in schema 1
 * @param sequence per-ship hit sequence
 * @param kind ray or blast that produced the plan
 * @param mutations block mutations to apply atomically in P8
 * @param componentStrikes component health changes to apply atomically in P8
 * @param energy conservation account
 * @param partition observed connectivity after the planned removals
 * @param dirtyCells cells whose topology must be invalidated after commit
 */
public record DamagePlan(
        int schemaVersion,
        ShipHandle ship,
        long hitId,
        long sequence,
        DamageKind kind,
        List<BlockMutation> mutations,
        List<ComponentStrike> componentStrikes,
        EnergyAccount energy,
        PartitionVerdict partition,
        List<BlockCell> dirtyCells) {

    public static final int SCHEMA_VERSION = 1;

    public DamagePlan {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported damage plan schema " + schemaVersion);
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(mutations, "mutations");
        Objects.requireNonNull(componentStrikes, "componentStrikes");
        Objects.requireNonNull(energy, "energy");
        Objects.requireNonNull(partition, "partition");
        Objects.requireNonNull(dirtyCells, "dirtyCells");
        if (hitId <= 0L || sequence <= 0L) {
            throw new IllegalArgumentException("hit id and sequence must be positive");
        }
        mutations = List.copyOf(mutations);
        componentStrikes = List.copyOf(componentStrikes);
        dirtyCells = List.copyOf(dirtyCells);
    }

    public int mutationUnits() {
        return mutations.size() + componentStrikes.size();
    }
}

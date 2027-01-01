package dev.voidcraft.adapter.engine.client.draw;

import dev.voidcraft.model.hull.FrozenSection;
import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipId;
import java.util.HashSet;
import java.util.Set;

/** Sections of one hull whose own cells or one-cell border changed since the last publication. */
public record HullMeshPlan(ShipId ship, Set<Integer> rebuild, Set<Integer> remove) {
    public HullMeshPlan {
        rebuild = Set.copyOf(rebuild);
        remove = Set.copyOf(remove);
    }

    public static HullMeshPlan between(HullView before, HullView after, int air) {
        return new HullMeshPlan(after.ship(), Set.of(), Set.of());
    }
}

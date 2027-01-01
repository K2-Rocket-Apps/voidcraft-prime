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

    // The 27 bits correspond to offsets in the surrounding 3x3x3 sections. A corner uses eight of them.
    private static final int[] BORDER = borders();

    private static int[] borders() {
        int[] result = new int[FrozenSection.CELLS];
        for (int i = 0; i < result.length; i++) {
            int x = i & 15;
            int z = (i >>> 4) & 15;
            int y = i >>> 8;
            for (int dy = y == 0 ? -1 : 0; dy <= (y == 15 ? 1 : 0); dy++) {
                for (int dz = z == 0 ? -1 : 0; dz <= (z == 15 ? 1 : 0); dz++) {
                    for (int dx = x == 0 ? -1 : 0; dx <= (x == 15 ? 1 : 0); dx++) {
                        result[i] |= 1 << (13 + 9 * dy + 3 * dz + dx);
                    }
                }
            }
        }
        return result;
    }

    /**
     * Compare the final immutable sections. This also sees lighting-only updates and a replacement
     * snapshot after a network gap. Missing sections contain unlit air in the current registry.
     */
    public static HullMeshPlan between(HullView before, HullView after, int air) {
        if (!after.ship().equals(before.ship()) || air < 0) {
            throw new IllegalArgumentException("mesh updates require one ship and a valid air state");
        }
        Set<Integer> rebuild = new HashSet<>();
        Set<Integer> removed = new HashSet<>();
        var present = after.sections().keySet();
        before.sections().forEach((number, old) -> {
            FrozenSection next = after.sections().get(number);
            if (old != next) {
                if (next == null) {
                    removed.add(number);
                }
                collect(number, changed(old, next, air), present, rebuild);
            }
        });
        after.sections().forEach((number, next) -> {
            if (!before.sections().containsKey(number)) {
                collect(number, changed(next, null, air), present, rebuild);
            }
        });
        return new HullMeshPlan(after.ship(), rebuild, removed);
    }

    private static int changed(FrozenSection section, FrozenSection other, int air) {
        int mask = 0;
        for (int i = 0; i < FrozenSection.CELLS; i++) {
            if ((mask & BORDER[i]) == BORDER[i]) {
                continue;
            }
            if (section.stateId(i) != (other == null ? air : other.stateId(i))
                    || section.light(i) != (other == null ? 0 : other.light(i))
                    || section.look(i) != (other == null ? 0 : other.look(i))) {
                mask |= BORDER[i];
            }
        }
        return mask;
    }

    private static void collect(int section, int mask, Set<Integer> present, Set<Integer> rebuild) {
        // The fixed grid is in Y, Z, X order. Check coordinates before packing to avoid row wrap.
        while (mask != 0) {
            int bit = Integer.numberOfTrailingZeros(mask);
            mask &= mask - 1;
            int x = (section & 255) + bit % 3 - 1;
            int z = ((section >>> 8) & 255) + bit / 3 % 3 - 1;
            int y = (section >>> 16) + bit / 9 - 1;
            if (x >= 0 && x < 256 && z >= 0 && z < 256 && y >= 0 && y < 32) {
                int neighbour = (y << 16) | (z << 8) | x;
                if (present.contains(neighbour)) {
                    rebuild.add(neighbour);
                }
            }
        }
    }
}

package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Keeps the part of a body's speed that others gave her. What slows her shrinks it as it shrinks her speed. What
 * another body adds counts for that body, and what gravity adds counts for those who pushed her, as long as anybody
 * did. The rest of her speed is her own.
 */
final class Given {

    /** A body slower than this lies still, and nobody gave her anything. */
    private static final double STILL = 0.01;

    private final SortedMap<BodyId, WorldVector> parts;
    private WorldVector speed;

    Given(SortedMap<BodyId, WorldVector> parts, WorldVector speed) {
        this.parts = new TreeMap<>(parts);
        this.speed = speed;
    }

    SortedMap<BodyId, WorldVector> parts() {
        return parts;
    }

    /** Her own engines change her speed. */
    void own(WorldVector change) {
        after(change);
    }

    /** A contact changes her speed. What stands still gives nobody anything. */
    void push(Mover other, WorldVector change) {
        if (other.still) {
            nature(change);
        } else {
            by(other.body.id(), change);
        }
    }

    private void by(BodyId other, WorldVector change) {
        WorldVector added = after(change);
        if (!lies()) {
            parts.merge(other, added, WorldVector::plus);
        }
    }

    /** Weight, air, water, the ground or a fixed body changes her speed. */
    void nature(WorldVector change) {
        WorldVector added = after(change);
        double all = 0.0;
        for (WorldVector part : sorted(parts)) {
            all += part.length();
        }
        if (all > 0.0) {
            double sum = all;
            parts.replaceAll((from, part) -> part.plus(added.scaled(part.length() / sum)));
        }
    }

    /** Shrinks every part as the speed shrinks and gives the change that is left. */
    private WorldVector after(WorldVector change) {
        WorldVector now = speed.plus(change);
        double before = speed.dot(speed);
        double share = before == 0.0 ? 0.0 : Math.min(1.0, Math.max(0.0, speed.dot(now) / before));
        WorldVector added = now.minus(speed.scaled(share));
        speed = now;
        if (lies()) {
            parts.clear();
        } else if (share < 1.0) {
            parts.replaceAll((from, part) -> part.scaled(share));
        }
        return added;
    }

    private boolean lies() {
        return speed.dot(speed) < STILL * STILL;
    }

    /** The sum of the parts. It does not depend on the numbers of the bodies, to the last bit. */
    static WorldVector sum(SortedMap<BodyId, WorldVector> parts) {
        WorldVector sum = WorldVector.ZERO;
        for (WorldVector part : sorted(parts)) {
            sum = sum.plus(part);
        }
        return sum;
    }

    private static List<WorldVector> sorted(SortedMap<BodyId, WorldVector> parts) {
        List<WorldVector> list = new ArrayList<>(parts.values());
        if (list.size() > 1) {
            list.sort(Comparator.comparingDouble(WorldVector::x).thenComparingDouble(WorldVector::y)
                    .thenComparingDouble(WorldVector::z));
        }
        return list;
    }
}

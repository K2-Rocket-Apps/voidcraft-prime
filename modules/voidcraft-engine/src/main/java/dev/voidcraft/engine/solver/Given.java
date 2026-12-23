package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.GivenSpeed;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Keeps the part of a body's speed and spin that others gave her. What slows her shrinks it as it shrinks her motion.
 * What another body adds counts for that body, and what gravity adds counts for those who pushed her, as long as
 * anybody did. The rest of her motion is her own.
 */
final class Given {

    /** A body slower than this lies still, and nobody gave her anything. The same number is used for her spin. */
    private static final double STILL = 0.01;

    private final SortedMap<BodyId, GivenSpeed> parts;
    private WorldVector speed;
    private WorldVector spin;

    Given(EngineBody body) {
        this.parts = new TreeMap<>(body.given());
        this.speed = body.motion().velocity();
        this.spin = body.motion().spin();
    }

    SortedMap<BodyId, GivenSpeed> parts() {
        return parts;
    }

    /** Her own engines change her motion. */
    void own(WorldVector faster, WorldVector turning) {
        after(faster, turning);
    }

    /** A contact changes her motion. What stands still gives nobody anything. */
    void push(Mover other, WorldVector faster, WorldVector turning) {
        if (other.still) {
            nature(faster, turning);
        } else {
            BodyId from = other.body.id();
            Added added = after(faster, turning);
            if (added.speed.dot(added.speed) > 0.0 || added.spin.dot(added.spin) > 0.0) {
                parts.merge(from, new GivenSpeed(from, added.speed, added.spin),
                        (was, more) -> new GivenSpeed(from, was.velocity().plus(more.velocity()),
                                was.spin().plus(more.spin())));
            }
        }
    }

    /** Weight, air, water, the ground or a fixed body changes her motion. */
    void nature(WorldVector faster, WorldVector turning) {
        Added added = after(faster, turning);
        double all = 0.0;
        for (GivenSpeed part : sorted(parts)) {
            all += size(part);
        }
        if (all > 0.0) {
            double sum = all;
            parts.replaceAll((from, part) -> new GivenSpeed(from,
                    part.velocity().plus(added.speed.scaled(size(part) / sum)),
                    part.spin().plus(added.spin.scaled(size(part) / sum))));
        }
    }

    /** How much somebody gave her. For two or more it says how they share what gravity adds. */
    private static double size(GivenSpeed part) {
        return part.velocity().length() + part.spin().length();
    }

    private record Added(WorldVector speed, WorldVector spin) {
    }

    /** Shrinks every part as the speed and the spin shrink, and gives the change that is left. */
    private Added after(WorldVector faster, WorldVector turning) {
        WorldVector speedNow = speed.plus(faster);
        WorldVector spinNow = spin.plus(turning);
        double speedShare = share(speed, speedNow);
        double spinShare = share(spin, spinNow);
        // What lies still or does not turn has nothing of anybody, and nothing is added to it either.
        boolean lies = speedNow.dot(speedNow) < STILL * STILL;
        boolean straight = spinNow.dot(spinNow) < STILL * STILL;
        Added added = new Added(lies ? WorldVector.ZERO : speedNow.minus(speed.scaled(speedShare)),
                straight ? WorldVector.ZERO : spinNow.minus(spin.scaled(spinShare)));
        speed = speedNow;
        spin = spinNow;
        if (lies || straight || speedShare < 1.0 || spinShare < 1.0) {
            parts.replaceAll((from, part) -> new GivenSpeed(from, part.velocity().scaled(lies ? 0.0 : speedShare),
                    part.spin().scaled(straight ? 0.0 : spinShare)));
            parts.values().removeIf(part -> size(part) == 0.0);
        }
        return added;
    }

    /** How much of a speed is left in its own direction. */
    private static double share(WorldVector before, WorldVector now) {
        double all = before.dot(before);
        return all == 0.0 ? 0.0 : Math.min(1.0, Math.max(0.0, before.dot(now) / all));
    }

    /** The sum of the parts, speed and then spin. It does not depend on the numbers of the bodies, to the last bit. */
    static WorldVector[] sum(SortedMap<BodyId, GivenSpeed> parts) {
        WorldVector speed = WorldVector.ZERO;
        WorldVector spin = WorldVector.ZERO;
        for (GivenSpeed part : sorted(parts)) {
            speed = speed.plus(part.velocity());
            spin = spin.plus(part.spin());
        }
        return new WorldVector[] {speed, spin};
    }

    private static List<GivenSpeed> sorted(SortedMap<BodyId, GivenSpeed> parts) {
        List<GivenSpeed> list = new ArrayList<>(parts.values());
        if (list.size() > 1) {
            Comparator<WorldVector> order = Comparator.comparingDouble(WorldVector::x)
                    .thenComparingDouble(WorldVector::y).thenComparingDouble(WorldVector::z);
            list.sort(Comparator.comparing(GivenSpeed::velocity, order).thenComparing(GivenSpeed::spin, order));
        }
        return list;
    }
}

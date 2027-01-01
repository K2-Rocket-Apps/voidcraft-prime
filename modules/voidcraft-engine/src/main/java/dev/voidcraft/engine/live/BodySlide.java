package dev.voidcraft.engine.live;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Entity travel relative to one hull during a fixed-pose sweep. Both sides use the same nearby shapes. */
public final class BodySlide {
    public record Shape(BlockCell cell, BlockCollisionBox box) {
    }

    public record Contact(BlockCell cell, WorldVector normal) {
    }

    /** An embedded start needs a separate search for free space. No motion is accepted from it. */
    public record Result(WorldVector travelled, List<Contact> contacts, boolean embedded) {
        public Result {
            contacts = List.copyOf(contacts);
        }
    }

    private BodySlide() {
    }

    private record Impact(Shape shape, BodySweep.Hit hit) {
    }

    private static final Comparator<Impact> ORDER = Comparator.comparingInt((Impact h) -> h.shape().cell().x())
            .thenComparingInt(h -> h.shape().cell().y())
            .thenComparingInt(h -> h.shape().cell().z())
            .thenComparingDouble(h -> h.hit().normal().x())
            .thenComparingDouble(h -> h.hit().normal().y())
            .thenComparingDouble(h -> h.hit().normal().z());

    // A wedge can alternate normals indefinitely. Return only the part already proven clear.
    private static final int MAX_CONTACTS = 8;

    /** All shapes are in the same hull. Supply the whole area reachable by the move, including any slide. */
    public static Result resolve(WorldAabb body, WorldVector move, ShipFrame ship, List<Shape> nearby) {
        if (nearby.isEmpty()) {
            return new Result(move, List.of(), false);
        }
        List<Contact> contacts = new ArrayList<>();
        WorldVector travelled = WorldVector.ZERO;
        WorldVector left = move;
        while (contacts.size() < MAX_CONTACTS) {
            var sweep = new BodySweep(shift(body, travelled), left, ship);
            List<Impact> first = new ArrayList<>();
            double fraction = 1;
            for (Shape shape : nearby) {
                var candidate = sweep.hit(shape.cell(), shape.box());
                if (candidate.isEmpty()) {
                    continue;
                }
                var hit = candidate.orElseThrow();
                if (hit.penetration() > 0) {
                    return new Result(travelled, contacts, true);
                }
                if (hit.fraction() < fraction) {
                    first.clear();
                    fraction = hit.fraction();
                }
                if (hit.fraction() == fraction) {
                    first.add(new Impact(shape, hit));
                }
            }
            if (first.isEmpty()) {
                return new Result(travelled.plus(left), contacts, false);
            }
            travelled = travelled.plus(left.scaled(fraction));
            left = left.scaled(1 - fraction);
            Impact surface = select(first, shift(body, travelled), left, ship);
            var normal = surface.hit().normal();
            contacts.add(new Contact(surface.shape().cell(), normal));
            left = project(left, normal);
            if (left.length() == 0) {
                break;
            }
        }
        return new Result(travelled, contacts, false);
    }

    private static WorldAabb shift(WorldAabb box, WorldVector moved) {
        return new WorldAabb(box.dimension(), box.min().plus(moved), box.max().plus(moved));
    }

    /** Remove the rounding residue too, or an almost head-on hit can snag on its own face at time zero. */
    private static WorldVector project(WorldVector move, WorldVector normal) {
        var slide = move.minus(normal.scaled(move.dot(normal)));
        return slide.minus(normal.scaled(slide.dot(normal)));
    }

    /**
     * At a seam one block may report the side of its neighbour. Try each slide against the other
     * touching boxes. A real corner blocks both options and will be clipped again on the next sweep.
     */
    private static Impact select(List<Impact> hits, WorldAabb body, WorldVector left, ShipFrame ship) {
        if (hits.size() == 1) {
            return hits.get(0);
        }
        hits.sort(ORDER);
        for (Impact impact : hits) {
            var slide = project(left, impact.hit().normal());
            var sweep = new BodySweep(body, slide, ship);
            boolean stopped = false;
            for (Impact other : hits) {
                Shape shape = other.shape();
                var contact = sweep.hit(shape.cell(), shape.box());
                if (contact.isPresent() && contact.orElseThrow().fraction() == 0) {
                    stopped = true;
                    break;
                }
            }
            if (!stopped) {
                return impact;
            }
        }
        return hits.get(0);
    }
}

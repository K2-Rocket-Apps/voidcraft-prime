package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Independent reference for crossings from disjoint starts, using vertices, faces and pairs of edges.
 * Incidence alone cannot distinguish a pure graze. BodySweepTest covers exact tangencies analytically.
 */
final class BodySweepOracleTest {
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private static final int CASES = 100_000;
    private static final int[] BITS = {1, 2, 4};

    @Test
    void matchTheFirstFeatureToTouchForOneHundredThousandMoves() {
        var random = new Random(0x73576565704cL);
        int hits = 0;
        for (int i = 0; i < CASES; i++) {
            var rotation = Rotation.ofAxisAngle(signed(random), signed(random), signed(random),
                    signed(random) * Math.PI);
            var cell = new BlockCell(random.nextInt(41) - 20, random.nextInt(41) - 20, random.nextInt(41) - 20);
            var ship = new ShipFrame(WORLD, new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                    WorldPoint.ORIGIN, rotation, 1);
            var shape = new BlockCollisionBox(random.nextDouble() * 0.45, random.nextDouble() * 0.45,
                    random.nextDouble() * 0.45, 0.55 + random.nextDouble() * 0.45, 0.55 + random.nextDouble(),
                    0.55 + random.nextDouble() * 0.45);
            // Always start disjoint. Aim through the hull or past it, from either side of each world axis.
            double far = Math.copySign(5 + random.nextDouble() * 10, signed(random));
            double a = signed(random) * 5;
            double b = signed(random) * 5;
            WorldPoint from = switch (i % 3) {
                case 0 -> new WorldPoint(far, a, b);
                case 1 -> new WorldPoint(a, far, b);
                default -> new WorldPoint(a, b, far);
            };
            var half = new WorldVector(0.02 + random.nextDouble(), 0.02 + random.nextDouble(),
                    0.02 + random.nextDouble());
            var box = new WorldAabb(WORLD, from.plus(half.scaled(-1)), from.plus(half));
            double spread = i % 2 == 0 ? 0.4 : 3.5;
            var aim = new WorldPoint(spread * signed(random), spread * signed(random), spread * signed(random));
            var move = aim.minus(from).scaled(0.75 + random.nextDouble() * 1.5);
            double expected = firstContact(bodyCorners(box), hullCorners(ship, cell, shape), move);
            var result = new BodySweep(box, move, ship).hit(cell, shape);
            String label = "move " + i;
            assertEquals(expected <= 1, result.isPresent(), label);
            if (result.isPresent()) {
                hits++;
                var hit = result.orElseThrow();
                assertEquals(expected, hit.fraction(), 1e-8, label);
                assertEquals(1, hit.normal().length(), 1e-12, label);
                assertTrue(hit.normal().dot(move) < 0, label);
                assertEquals(0, hit.penetration(), label);
            }
        }
        assertTrue(hits > 0 && hits < CASES);
        System.out.println("sweeps: " + CASES + " checked, " + hits + " hit, " + (CASES - hits) + " clear");
    }

    private static double signed(Random random) {
        return random.nextDouble() * 2 - 1;
    }

    private static WorldPoint[] bodyCorners(WorldAabb box) {
        var corners = new WorldPoint[8];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = new WorldPoint(((i & 1) == 0 ? box.min() : box.max()).x(),
                    ((i & 2) == 0 ? box.min() : box.max()).y(), ((i & 4) == 0 ? box.min() : box.max()).z());
        }
        return corners;
    }

    private static WorldPoint[] hullCorners(ShipFrame ship, BlockCell cell, BlockCollisionBox shape) {
        var corners = new WorldPoint[8];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = ship.toWorld(new ModelPoint(cell.x() + ((i & 1) == 0 ? shape.minX() : shape.maxX()),
                    cell.y() + ((i & 2) == 0 ? shape.minY() : shape.maxY()),
                    cell.z() + ((i & 4) == 0 ? shape.minZ() : shape.maxZ())));
        }
        return corners;
    }

    private static double firstContact(WorldPoint[] moving, WorldPoint[] fixed, WorldVector move) {
        WorldVector reverse = move.scaled(-1);
        double first = Math.min(vertices(moving, fixed, move), vertices(fixed, moving, reverse));
        // A moving edge and a fixed edge can meet with neither endpoint inside the opposite box.
        for (int i = 0; i < 8; i++) {
            for (int u : BITS) {
                if ((i & u) != 0) {
                    continue;
                }
                WorldVector e = moving[i | u].minus(moving[i]);
                for (int j = 0; j < 8; j++) {
                    for (int v : BITS) {
                        if ((j & v) == 0) {
                            WorldVector minusF = fixed[j].minus(fixed[j | v]);
                            first = Math.min(first, cast(fixed[j], reverse, moving[i], e, minusF));
                        }
                    }
                }
            }
        }
        return first;
    }

    private static double vertices(WorldPoint[] points, WorldPoint[] box, WorldVector move) {
        double first = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 3; i++) {
            int u = BITS[(i + 1) % 3];
            int v = BITS[(i + 2) % 3];
            for (int face = 0; face <= BITS[i]; face += BITS[i]) {
                var base = box[face];
                var e = box[face | u].minus(base);
                var f = box[face | v].minus(base);
                for (var point : points) {
                    first = Math.min(first, cast(point, move, base, e, f));
                }
            }
        }
        return first;
    }

    // Solve point + t * move = base + u * e + v * f. The edge-pair case uses a parallelogram too.
    private static double cast(WorldPoint point, WorldVector move, WorldPoint base, WorldVector e, WorldVector f) {
        WorldVector n = e.cross(f);
        double determinant = move.dot(n);
        if (determinant == 0) {
            return Double.POSITIVE_INFINITY;
        }
        var delta = point.minus(base);
        double t = -delta.dot(n) / determinant;
        if (t < 0 || t > 1) {
            return Double.POSITIVE_INFINITY;
        }
        double u = delta.cross(f).dot(move) / determinant;
        double v = e.cross(delta).dot(move) / determinant;
        return u >= 0 && u <= 1 && v >= 0 && v <= 1 ? t : Double.POSITIVE_INFINITY;
    }
}

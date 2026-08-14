package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldClassificationBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);
    private static final int HITS = 100_000;

    @Test
    @DisplayName("100k classifications stay inside the instrument-mode ceiling")
    void highRateClassification() {
        ShieldFieldGeometry geometry = ShieldFieldGeometry.unitBox();
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                new WorldPoint(128, 64, -256),
                Rotation.ofAxisAngle(0, 1, 0, 0.35),
                1.0);
        WorldPoint[] impacts = new WorldPoint[6];
        int index = 0;
        for (ShieldRegion region : ShieldRegion.values()) {
            impacts[index++] = frame.toWorld(geometry.origin().plus(new ModelVector(
                    region.outwardAxis().x() * geometry.halfExtents().x(),
                    region.outwardAxis().y() * geometry.halfExtents().y(),
                    region.outwardAxis().z() * geometry.halfExtents().z())));
        }
        for (int warmup = 0; warmup < 1_000; warmup++) {
            ShieldClassifier.classify(
                    geometry, frame, impacts[warmup % 6], Optional.empty(), Optional.empty());
        }
        long start = System.nanoTime();
        int ok = 0;
        java.util.EnumSet<ShieldRegion> seen = java.util.EnumSet.noneOf(ShieldRegion.class);
        for (int i = 0; i < HITS; i++) {
            ShieldResult<ShieldClassification> hit = ShieldClassifier.classify(
                    geometry, frame, impacts[i % 6], Optional.empty(), Optional.empty());
            if (hit.isAvailable()) {
                ok++;
                seen.add(hit.orElseThrow().region());
            }
        }
        long elapsed = System.nanoTime() - start;
        System.out.println("issue-20 classification hits=" + HITS + " ok=" + ok + " ns=" + elapsed
                + " nsPerHit=" + (elapsed / (double) HITS));
        assertTrue(ok == HITS, "expected " + HITS + " successes, got " + ok);
        assertTrue(seen.size() == 6, "benchmark must exercise every region, saw " + seen);
        assertTrue(elapsed < CEILING_NS, "100k classifications took " + elapsed + " ns");
    }
}

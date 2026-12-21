package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #683 (E1): each event's burst is bounded, placed on the hull, and the same on every client. */
class CollisionEffectPlanTest {
    private static final ModelPoint ANCHOR = new ModelPoint(-28665856.5, 128.5, 12290047.5);
    private static final ModelVector DOWN = new ModelVector(0, -1, 0);

    @Test
    void shardsRequireFracturesAndUseTheExistingGrant() {
        for (Fracture fracture : Fracture.values()) {
            var burst = CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR,
                    DOWN, Optional.empty(), 5, 3, fracture, CollisionCue.Against.GROUND);
            assertEquals(5, burst.size());
            assertEquals(fracture != Fracture.NONE,
                    burst.stream().anyMatch(p -> p.particle() == CollisionEffectPlan.Particle.SHARD));
            burst.stream().filter(p -> p.particle() == CollisionEffectPlan.Particle.SHARD).forEach(shard -> {
                assertEquals(ANCHOR, shard.at());
                assertTrue(shard.velocity().dot(DOWN) > 0);
            });
            if (fracture == Fracture.STONE || fracture == Fracture.GLASS) {
                assertTrue(burst.stream().noneMatch(p -> p.particle() == CollisionEffectPlan.Particle.SPARK));
            }
        }
    }

    @Test
    void aSevereGroundCrashBlowsDustBackFromTheGround() {
        var burst = CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR,
                DOWN, Optional.empty(), 16, 3, Fracture.PLATING, CollisionCue.Against.GROUND);
        assertTrue(burst.stream().filter(p -> p.particle() == CollisionEffectPlan.Particle.PLUME
                && p.velocity().dot(DOWN) < 0).count() >= 5);
    }

    @Test
    void scrapingSparksFollowTheSlideAndStillLeaveTheFace() {
        for (double speed : new double[]{-4, 4}) {
            var end = ANCHOR.plus(new ModelVector(speed, 0, 0));
            var sparks = CollisionEffectPlan.plan(CollisionCue.Kind.SCRAPE, CollisionCue.Band.HEAVY,
                    ANCHOR, DOWN, Optional.of(end), 12, 3);
            for (var spark : sparks) {
                assertTrue(spark.velocity().dot(DOWN) > 0);
                assertTrue(spark.velocity().x() * Math.signum(speed) > CollisionEffectPlan.SPEED,
                        "the sign of the slide must control the wake " + spark.velocity());
            }
        }
    }

    @Test
    void everySparkLeavesAnObliqueFace() {
        var normal = new ModelVector(1, 1, 1).scaled(1 / Math.sqrt(3));
        for (int seed = 0; seed < 50; seed++) {
            CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR, normal,
                    Optional.empty(), 16, seed).forEach(spawn -> assertTrue(spawn.velocity().dot(normal) > 0));
        }
    }

    @Test
    void reducedFlashReplacesOnlySparks() {
        for (var particle : CollisionEffectPlan.Particle.values()) {
            assertEquals(particle, CollisionEffectPlan.visible(particle, false));
            assertEquals(particle == CollisionEffectPlan.Particle.SPARK ? CollisionEffectPlan.Particle.DUST : particle,
                    CollisionEffectPlan.visible(particle, true));
        }
    }

    @Test
    void noKindAndNoBandAsksForMoreThanTheCap() {
        for (CollisionCue.Kind kind : CollisionCue.Kind.values()) {
            for (CollisionCue.Band band : CollisionCue.Band.values()) {
                int asked = CollisionEffectPlan.requested(kind, band);
                assertTrue(asked >= 0 && asked <= CollisionEffectPlan.MAX_PER_EVENT, kind + " " + band);
                Optional<ModelPoint> end = kind == CollisionCue.Kind.SCRAPE ? Optional.of(ANCHOR) : Optional.empty();
                assertEquals(asked, CollisionEffectPlan.plan(kind, band, ANCHOR, DOWN, end, 1000, 1).size());
            }
        }
    }

    @Test
    void aCrushGetsOnlyWhatTheBudgetGrantedAndBurstsOutOfTheHull() {
        var spawns = CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR, DOWN,
                Optional.empty(), 5, 7);
        assertEquals(5, spawns.size());
        double mean = spawns.stream().mapToDouble(spawn -> spawn.velocity().y()).average().orElseThrow();
        assertTrue(mean < 0, "the burst leaves through the struck face: " + mean);
        spawns.forEach(spawn -> assertEquals(ANCHOR, spawn.at()));
        assertEquals(spawns, CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR,
                DOWN, Optional.empty(), 5, 7), "seeded by the event: every client draws the same burst");
    }

    @Test
    void aScrapeTrailRunsFromItsAnchorToItsEnd() {
        ModelPoint end = new ModelPoint(ANCHOR.x() + 4, ANCHOR.y(), ANCHOR.z());
        var spawns = CollisionEffectPlan.plan(CollisionCue.Kind.SCRAPE, CollisionCue.Band.HEAVY, ANCHOR, DOWN,
                Optional.of(end), 100, 3);
        assertEquals(CollisionEffectPlan.requested(CollisionCue.Kind.SCRAPE, CollisionCue.Band.HEAVY),
                spawns.size());
        double min = spawns.stream().mapToDouble(spawn -> spawn.at().x()).min().orElseThrow();
        double max = spawns.stream().mapToDouble(spawn -> spawn.at().x()).max().orElseThrow();
        assertEquals(ANCHOR.x(), min, 1e-9);
        assertEquals(end.x(), max, 1e-9);
        assertEquals(CollisionEffectPlan.SCRAPE_SAMPLES,
                spawns.stream().map(spawn -> spawn.at().x()).distinct().count());
    }

    @Test
    void aShieldContactIsDrawnByTheShieldAndAZeroGrantByNobody() {
        assertTrue(CollisionEffectPlan.plan(CollisionCue.Kind.SHIELD_CONTACT, CollisionCue.Band.SEVERE, ANCHOR,
                DOWN, Optional.empty(), 100, 1).isEmpty());
        assertTrue(CollisionEffectPlan.plan(CollisionCue.Kind.CRUSH, CollisionCue.Band.SEVERE, ANCHOR, DOWN,
                Optional.empty(), 0, 1).isEmpty());
    }
}

package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.vs.client.shield.ShieldRippleGeometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Render-side performance budget for Issue #22's exterior feedback, in the instrument-mode style
 * every prior Voidcraft benchmark uses: it asserts <b>bounded work</b>, not a wall-clock figure,
 * because no reference server is registered and an absolute timing gate on unknown hardware is a
 * number nobody can act on.
 *
 * <p>What it does pin is the claim the issue actually makes — "rendering is profiled by visible
 * impacts, not ship block count". The driver hits every region of many ships at a sustained combat
 * rate and asserts that the per-frame geometry work converges to a constant that depends only on
 * the effect caps and the segment count.
 */
class ShieldImpactRenderBenchmarkTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();
    private static final AccessibilityConfig VIEWER = AccessibilityConfig.defaults();
    private static final int SEGMENTS = 32;

    /** Vertices a renderer emits per band: four per segment quad. */
    private static final int VERTICES_PER_BAND = SEGMENTS * 4;

    private static ShieldSurfaceAnchor anchor(ShieldRegion region) {
        return ShieldImpactSurface.faceCentre(ShieldFieldGeometry.standard(), region, TUNING);
    }

    private static Matrix4d transformFor(long shipId, long tick) {
        return new Matrix4d()
                .translation(shipId * 100.0 + tick, 80.0 + tick * 0.25, -shipId * 250.0)
                .rotate(new Quaterniond().rotateY(tick * 0.07).rotateX(shipId * 0.013));
    }

    @Test
    @DisplayName("sustained fire on many ships stays inside the effect caps every single frame")
    void sustainedFireStaysInsideTheEffectCaps() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        int ships = 12;
        int ticks = 400;
        long peak = 0L;
        for (long tick = 0; tick < ticks; tick++) {
            for (int ship = 1; ship <= ships; ship++) {
                for (ShieldRegion region : ShieldRegion.values()) {
                    effects.accept(ship, anchor(region), ShieldImpactSeverity.HEAVY, false, tick,
                            VIEWER);
                }
            }
            long live = effects.activeCount(tick);
            assertTrue(live <= TUNING.maxActiveTotal(),
                    "tick " + tick + " held " + live + " effects, above the cap "
                            + TUNING.maxActiveTotal());
            peak = Math.max(peak, live);
        }
        assertEquals((long) TUNING.maxActiveTotal(), peak,
                "the driver must actually reach the cap, or the benchmark proves nothing");
    }

    @Test
    @DisplayName("per-frame vertex work is a constant of the caps, not of hit rate or ship count")
    void perFrameVertexWorkIsBounded() {
        int maxVerticesPerFrame = TUNING.maxActiveTotal() * VERTICES_PER_BAND;
        long worstFrameVertices = 0L;
        for (int ships : new int[] {1, 4, 12, 64}) {
            ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
            for (long tick = 0; tick < 120; tick++) {
                // Ten impacts per ship per tick: far above anything six independent quadrant
                // simulations can commit, and precisely the case coalescing exists for.
                for (int ship = 1; ship <= ships; ship++) {
                    for (int burst = 0; burst < 10; burst++) {
                        effects.accept(ship, anchor(ShieldRegion.values()[burst % 6]),
                                ShieldImpactSeverity.OVERLOAD, false, tick, VIEWER);
                    }
                }
                long vertices = 0L;
                for (ShieldImpactEffects.ShipRipples ship : effects.ripples(tick, 0.5f)) {
                    Matrix4d shipToWorld = transformFor(ship.shipId(), tick);
                    for (ShieldRippleSpec spec : ship.ripples()) {
                        ShieldRippleGeometry.Band band =
                                ShieldRippleGeometry.build(shipToWorld, spec, 0.08, SEGMENTS);
                        assertEquals(SEGMENTS, band.segments());
                        vertices += VERTICES_PER_BAND;
                    }
                }
                assertTrue(vertices <= maxVerticesPerFrame,
                        ships + " ships at tick " + tick + " needed " + vertices
                                + " vertices, above the bound " + maxVerticesPerFrame);
                worstFrameVertices = Math.max(worstFrameVertices, vertices);
            }
        }
        assertTrue(worstFrameVertices > 0L, "the driver must have drawn something");
        assertEquals((long) maxVerticesPerFrame, worstFrameVertices,
                "the bound is reached, so it is a real ceiling rather than an unexercised one");
    }

    @Test
    @DisplayName("one ship's cost never exceeds one band per region however hard it is hit")
    void oneShipCostsAtMostOneBandPerRegion() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        for (long tick = 0; tick < 200; tick++) {
            for (int burst = 0; burst < 64; burst++) {
                effects.accept(1L, anchor(ShieldRegion.values()[burst % 6]),
                        ShieldImpactSeverity.COLLAPSE, true, tick, VIEWER);
            }
            int bands = effects.ripples(tick, 0.0).stream()
                    .mapToInt(ship -> ship.ripples().size())
                    .sum();
            assertTrue(bands <= ShieldRegion.values().length,
                    "tick " + tick + " drew " + bands + " bands for one ship");
        }
    }
}

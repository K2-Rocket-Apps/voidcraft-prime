package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.shield.ShieldBubbleGeometry;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Render-side performance budget for the exterior shield presentation, in the instrument-mode style
 * every prior Voidcraft benchmark uses: it asserts <b>bounded work</b>, not a wall-clock figure,
 * because no reference machine is registered and an absolute timing gate on unknown hardware is a
 * number nobody can act on.
 *
 * <p>What it pins is the claim Issue #22 made and ADR-0060 D10 keeps — "rendering is profiled by
 * visible impacts, not ship block count". The flat face patches Issues #22 and #150 budgeted are
 * gone; since D10 a ship's shield is one bubble mesh of at most {@link ShieldBubbleGeometry#MAX_QUADS}
 * quads plus {@link ShieldBubbleGeometry#FLARE_QUADS} quads a live hit, for at most
 * {@link ShieldFieldRenderer#MAX_BUBBLES_PER_FRAME} ships a frame. The drivers below hit every region
 * of many ships at a sustained combat rate and assert that the work converges to that constant.
 */
class ShieldImpactRenderBenchmarkTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();
    private static final AccessibilityConfig VIEWER = AccessibilityConfig.defaults();


    private static ShieldSurfaceAnchor anchor(ShieldRegion region) {
        return ShieldImpactSurface.faceCentre(ShieldFieldGeometry.standard(), region, TUNING);
    }

    private static Matrix4d transformFor(long shipId, long tick) {
        return new Matrix4d()
                .translation(shipId * 100.0 + tick, 80.0 + tick * 0.25, -shipId * 250.0)
                .rotate(new Quaterniond().rotateY(tick * 0.07).rotateX(shipId * 0.013));
    }

    @Test
    @DisplayName("a region in its residual-glow tail still holds its slot, so the tail cannot "
            + "raise the per-frame ceiling")
    void glowTailStaysInsideTheCaps() {
        // The tail makes an effect live longer than the band; if it were a second entry the
        // total could exceed the cap while band and tail overlapped. It is the same entry.
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        long ticks = TUNING.lifetimeTicks() * 3L;
        for (long tick = 0; tick < ticks; tick++) {
            for (int ship = 1; ship <= 8; ship++) {
                effects.accept(ship, anchor(ShieldRegion.values()[(int) (tick % 6)]),
                        ShieldImpactSeverity.COLLAPSE, true, tick, VIEWER);
            }
            int live = effects.activeCount(tick);
            assertTrue(live <= TUNING.maxActiveTotal(), "tick " + tick + " held " + live);
            int drawn = effects.ripples(tick, 0.0).stream()
                    .mapToInt(ship -> ship.ripples().size()).sum();
            assertTrue(drawn <= TUNING.maxActiveTotal(), "tick " + tick + " drew " + drawn);
        }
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
    @DisplayName("per-frame bubble and flare work is a constant of the caps, not of hit rate or ship count")
    void perFrameVertexWorkIsBounded() {
        long ceiling = 4L * ShieldFieldRenderer.MAX_BUBBLES_PER_FRAME
                * (ShieldBubbleGeometry.MAX_QUADS + ShieldRegion.values().length * ShieldBubbleGeometry.FLARE_QUADS);
        assertEquals(14_688L, ceiling, "the per-frame ceiling is the number ADR-0060 D10 records");
        ShieldBubbleShape shape = ShieldBubbleShape.around(ShieldFieldGeometry.standard());
        Vector3d right = new Vector3d(1.0, 0.0, 0.0);
        Vector3d up = new Vector3d(0.0, 1.0, 0.0);
        long worstShip = 0L;
        for (int ships : new int[] {1, 4, 12, 64}) {
            ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
            for (long tick = 0; tick < 120; tick++) {
                // Ten impacts per ship per tick: far above anything six independent quadrant
                // simulations can commit, and precisely the case coalescing exists for.
                for (int ship = 1; ship <= ships; ship++) {
                    for (int burst = 0; burst < 10; burst++) {
                        boolean falls = tick % 50 == 0 && burst == 0;
                        effects.accept(ship, anchor(ShieldRegion.values()[burst % 6]),
                                falls ? ShieldImpactSeverity.COLLAPSE : ShieldImpactSeverity.HEAVY, falls, tick,
                                VIEWER);
                    }
                }
                for (ShieldImpactEffects.ShipRipples ship : effects.ripples(tick, 0.5f)) {
                    Matrix4d shipToWorld = transformFor(ship.shipId(), tick);
                    Vector3d camera = new Vector3d(0.0, 80.0, 0.0);
                    long vertices = ShieldBubbleGeometry.build(shipToWorld, shape, ship.bubbles(), camera).size()
                            + ShieldBubbleGeometry.flares(shipToWorld, shape, ship.bubbles(), camera, right, up)
                                    .size();
                    assertTrue(vertices * ShieldFieldRenderer.MAX_BUBBLES_PER_FRAME <= ceiling,
                            ships + " ships at tick " + tick + ": one ship needed " + vertices + " vertices");
                    worstShip = Math.max(worstShip, vertices);
                }
            }
        }
        assertTrue(worstShip > 4L * ShieldBubbleGeometry.MAX_QUADS,
                "a collapse lit the whole bubble with flares on top, so the bound is exercised: " + worstShip);
    }

    @Test
    @DisplayName("one ship's cost never exceeds one patch per region however hard it is hit")
    void oneShipCostsAtMostOnePatchPerRegion() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        for (long tick = 0; tick < 200; tick++) {
            for (int burst = 0; burst < 64; burst++) {
                effects.accept(1L, anchor(ShieldRegion.values()[burst % 6]),
                        ShieldImpactSeverity.COLLAPSE, true, tick, VIEWER);
            }
            int patches = effects.ripples(tick, 0.0).stream()
                    .mapToInt(ship -> ship.ripples().size())
                    .sum();
            assertTrue(patches <= ShieldRegion.values().length,
                    "tick " + tick + " drew " + patches + " patches for one ship");
        }
    }

    @Test
    @DisplayName("the bubble costs at most one shell a ship, for a bounded number of ships a frame")
    void bubbleWorkIsBounded() {
        assertEquals(14_400, ShieldFieldRenderer.MAX_BUBBLES_PER_FRAME * ShieldBubbleGeometry.MAX_QUADS * 4,
                "the bubble's per-frame ceiling is the number ADR-0060 D10 records");
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldBubbleShape shape = ShieldBubbleShape.around(ShieldFieldGeometry.standard());
        long worstVertices = 0L;
        List<Long> nanos = new java.util.ArrayList<>();
        for (long tick = 0; tick < 200; tick++) {
            for (int ship = 1; ship <= 12; ship++) {
                for (ShieldRegion region : ShieldRegion.values()) {
                    effects.accept(ship, anchor(region), tick % 40 == 0 ? ShieldImpactSeverity.COLLAPSE
                            : ShieldImpactSeverity.HEAVY, tick % 40 == 0, tick, VIEWER);
                }
            }
            for (ShieldImpactEffects.ShipRipples ship : effects.ripples(tick, 0.5)) {
                assertTrue(ship.bubbles().size() <= ShieldRegion.values().length,
                        "at most one bubble event a region, tick " + tick);
                long started = System.nanoTime();
                List<ShieldBubbleGeometry.Vertex> vertices = ShieldBubbleGeometry.build(
                        transformFor(ship.shipId(), tick), shape, ship.bubbles(), new Vector3d(0.0, 80.0, 0.0));
                if (tick >= 100) {
                    // The first hundred ticks warm the JIT; only the rest are timed.
                    nanos.add(System.nanoTime() - started);
                }
                assertTrue(vertices.size() <= 4 * ShieldBubbleGeometry.MAX_QUADS);
                worstVertices = Math.max(worstVertices, vertices.size());
            }
        }
        assertEquals(4L * ShieldBubbleGeometry.MAX_QUADS, worstVertices,
                "a collapse reaches the full shell, or the budget proves nothing");
        // Instrument output, not a gate: shell build times on this machine, after warm-up.
        java.util.Collections.sort(nanos);
        System.out.printf("bubble: worst shell %d vertices; build p50 %.3f ms, p99 %.3f ms, max %.3f ms over %d%n",
                worstVertices, nanos.get(nanos.size() / 2) / 1.0e6, nanos.get(nanos.size() * 99 / 100) / 1.0e6,
                nanos.get(nanos.size() - 1) / 1.0e6, nanos.size());
    }
}

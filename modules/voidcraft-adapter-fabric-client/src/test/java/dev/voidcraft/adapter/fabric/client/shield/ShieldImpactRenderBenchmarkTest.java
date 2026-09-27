package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.shield.ShieldRippleGeometry;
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
 *
 * <p><b>Re-measured for Issue #150.</b> The flat annulus cost {@code 32 segments × 4 = 128}
 * vertices per effect, {@code 24 × 128 = 3072} per frame at the total cap. The bowed, layered
 * patch needs {@link ShieldRippleGeometry#BAND_RINGS} radial rows plus a core and a glow square,
 * and the issue directed that any extra vertices come out of the segment count, not the caps:
 * {@link ShieldFieldRenderer#SEGMENTS} is now 15, so a patch is
 * {@code 4 × (2 × 15 + 2) = 128} vertices — the Issue #22 budget held exactly, and the per-frame
 * ceiling is unchanged at 3072. {@link #issue22BudgetStillHolds} pins that arithmetic against the
 * renderer's real constant rather than a copy of it.
 *
 * <p><b>Re-measured for the shield presentation upgrade.</b> The patch gained a lit shell of lattice
 * ({@link ShieldRippleGeometry#SHELL_RINGS} rows) and a trailing ring ({@code BAND_RINGS} rows), and
 * the segment count went to 20 so the leading edge of a nine-metre band is not a visible polygon:
 * {@code 4 × (2 × 20 + 2 × 20 + 3 × 20 + 2) = 568} vertices a patch, {@code 13 632} a frame at the
 * 24-effect cap. That is the owner's call to spend for a look, recorded here rather than hidden, and
 * the property Issue #22 cares about is unchanged: the ceiling is a constant of the caps and the
 * segment count, never of ship block count or hit rate, and the benchmark still reaches it.
 */
class ShieldImpactRenderBenchmarkTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();
    private static final AccessibilityConfig VIEWER = AccessibilityConfig.defaults();

    /** The renderer's own segment count, so the budget below is the one it actually spends. */
    private static final int SEGMENTS = ShieldFieldRenderer.SEGMENTS;

    /** Vertices a renderer emits per patch, every layer as quads. */
    private static final int VERTICES_PER_PATCH = ShieldRippleGeometry.verticesPerPatch(SEGMENTS);

    /**
     * What one patch costs since the presentation upgrade: two banded rings and the shell at 20
     * segments, plus two squares.
     */
    private static final int UPGRADED_VERTICES_PER_EFFECT = 4 * (2 * 2 * 20 + 3 * 20 + 2);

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
    @DisplayName("the upgraded patch costs exactly its recorded budget, a constant of the caps")
    void issue22BudgetStillHolds() {
        assertTrue(SEGMENTS >= ShieldRippleGeometry.MIN_SEGMENTS
                && SEGMENTS <= ShieldRippleGeometry.MAX_SEGMENTS,
                "the renderer's segment count stays inside the geometry's bounded range");
        assertEquals(UPGRADED_VERTICES_PER_EFFECT, VERTICES_PER_PATCH,
                "the shell, both rings and the two squares at " + SEGMENTS + " segments must cost "
                        + "the recorded budget; a change here is a budget change, not a detail");
        assertEquals(13_632, VERTICES_PER_PATCH * TUNING.maxActiveTotal(),
                "the per-frame ceiling at the total cap is the number this class records");
    }

    @Test
    @DisplayName("per-frame vertex work is a constant of the caps, not of hit rate or ship count")
    void perFrameVertexWorkIsBounded() {
        int maxVerticesPerFrame = TUNING.maxActiveTotal() * VERTICES_PER_PATCH;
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
                        ShieldRippleGeometry.Patch patch =
                                ShieldRippleGeometry.build(shipToWorld, spec, 0.08, SEGMENTS);
                        assertEquals(SEGMENTS, patch.segments());
                        // Count what a renderer that draws every layer as quads would emit, from
                        // the geometry itself rather than from the formula, so the two cannot
                        // drift apart unnoticed.
                        vertices += 4L * ((patch.rings() - 1) * patch.segments()
                                + (patch.trail().count() - 1) * patch.segments()
                                + (patch.shell().count() - 1) * patch.segments() + 2);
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
}

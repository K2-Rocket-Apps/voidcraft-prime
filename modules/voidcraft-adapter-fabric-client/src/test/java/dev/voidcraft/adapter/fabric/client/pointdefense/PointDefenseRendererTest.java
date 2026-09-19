package dev.voidcraft.adapter.fabric.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.pointdefense.PointDefenseGeometry;
import dev.voidcraft.client.pointdefense.InterceptFlashEffects;
import dev.voidcraft.client.pointdefense.PointDefenseTracerEffects;
import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongFunction;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What one frame draws, decided with no graphics pipeline running: which bursts and flashes, in which
 * colours, at which level of detail, and — the part a comment cannot enforce — how much it can ever
 * cost. {@code PointDefenseRenderer.prepare} is the whole per-frame decision; the buffer code after
 * it needs a live {@code RenderSystem} and is not driven here, for the reason {@code
 * ProjectileRendererTest} and {@code WeaponBeamRenderer}'s own tests give.
 */
class PointDefenseRendererTest {

    private static final Vector3d CAMERA = new Vector3d(0.0, 0.0, 0.0);
    private static final ModelPoint MOUNT = new ModelPoint(0.0, 0.0, 10.0);

    /** Every ship is at the world origin, unrotated. */
    private static final LongFunction<Optional<Matrix4dc>> IDENTITY = ship -> Optional.of(new Matrix4d());

    private static List<PointDefenseRenderer.Prepared> prepare(
            PointDefenseTracerEffects tracers, InterceptFlashEffects flashes, long tick, double partial,
            Vector3d camera, LongFunction<Optional<Matrix4dc>> transforms) {
        List<PointDefenseRenderer.Prepared> out = new ArrayList<>();
        PointDefenseRenderer.prepare(tracers, flashes, tick, tick, partial, camera, transforms, out);
        return out;
    }

    private static List<PointDefenseRenderer.Prepared> layer(
            List<PointDefenseRenderer.Prepared> all, PointDefenseGeometry.Layer layer) {
        return all.stream().filter(p -> p.quad().layer() == layer).toList();
    }

    @Test
    @DisplayName("empty stores draw nothing")
    void emptyStoresDrawNothing() {
        assertTrue(prepare(new PointDefenseTracerEffects(), new InterceptFlashEffects(), 0L, 0.0, CAMERA, IDENTITY)
                .isEmpty());
    }

    @Test
    @DisplayName("a burst is a muzzle flash and a glow and a core per streak in the air")
    void aBurstDrawsItsMuzzleFlashAndItsStreaks() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);

        // A quarter of a tick in: the first streak has left the muzzle and the second has not.
        List<PointDefenseRenderer.Prepared> drawn =
                prepare(tracers, new InterceptFlashEffects(), 0L, 0.25, CAMERA, IDENTITY);

        assertEquals(1, layer(drawn, PointDefenseGeometry.Layer.MUZZLE_FLASH).size());
        assertEquals(1, layer(drawn, PointDefenseGeometry.Layer.STREAK_GLOW).size());
        assertEquals(1, layer(drawn, PointDefenseGeometry.Layer.STREAK_CORE).size());
        assertEquals(3, drawn.size());
    }

    @Test
    @DisplayName("burst quads are the point-defense colours and no beam's")
    void burstQuadsAreThePointDefenseColours() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);

        List<PointDefenseRenderer.Prepared> drawn =
                prepare(tracers, new InterceptFlashEffects(), 0L, 0.25, CAMERA, IDENTITY);

        assertEquals(PointDefenseTracerStyle.GLOW_COLOR_ARGB,
                layer(drawn, PointDefenseGeometry.Layer.STREAK_GLOW).get(0).argb());
        assertEquals(PointDefenseTracerStyle.CORE_COLOR_ARGB,
                layer(drawn, PointDefenseGeometry.Layer.STREAK_CORE).get(0).argb());
        for (WeaponKind kind : WeaponKind.values()) {
            for (PointDefenseRenderer.Prepared quad : drawn) {
                assertTrue(quad.argb() != WeaponTracerStyle.forKind(kind).glowColorArgb(),
                        "no point-defense quad may be drawn in " + kind + "'s glow colour");
            }
        }
    }

    @Test
    @DisplayName("the glow is dimmer than the core, so the core reads as the hot part")
    void theGlowIsDimmerThanTheCore() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);

        List<PointDefenseRenderer.Prepared> drawn =
                prepare(tracers, new InterceptFlashEffects(), 0L, 0.25, CAMERA, IDENTITY);

        assertTrue(layer(drawn, PointDefenseGeometry.Layer.STREAK_GLOW).get(0).alpha()
                < layer(drawn, PointDefenseGeometry.Layer.STREAK_CORE).get(0).alpha());
    }

    @Test
    @DisplayName("a ship whose render transform is unavailable this frame is skipped, and others still draw")
    void aShipWithNoTransformIsSkippedForTheFrame() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);
        tracers.accept(2L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);
        LongFunction<Optional<Matrix4dc>> onlyShipTwo =
                ship -> ship == 2L ? Optional.of(new Matrix4d()) : Optional.empty();

        List<PointDefenseRenderer.Prepared> drawn =
                prepare(tracers, new InterceptFlashEffects(), 0L, 0.25, CAMERA, onlyShipTwo);

        assertEquals(1, layer(drawn, PointDefenseGeometry.Layer.MUZZLE_FLASH).size(),
                "ship 1 is not loaded this frame, so only ship 2's burst is drawn; "
                        + "ship 1's keeps expiring on its own clock");
    }

    @Test
    @DisplayName("a burst is drawn where the ship's transform puts it, measured from the camera")
    void aBurstIsDrawnWhereTheTransformPutsIt() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);
        Matrix4d moved = new Matrix4d().translate(100.0, 0.0, 0.0);

        List<PointDefenseRenderer.Prepared> drawn = prepare(
                tracers, new InterceptFlashEffects(), 0L, 0.25, new Vector3d(90.0, 0.0, 0.0),
                ship -> Optional.of(moved));

        PointDefenseGeometry.Quad muzzle = layer(drawn, PointDefenseGeometry.Layer.MUZZLE_FLASH).get(0).quad();
        Vector3d centre = new Vector3d(muzzle.a()).add(muzzle.c()).mul(0.5);
        assertEquals(10.0, centre.x, 1e-9, "mount at model x=0, ship at world x=100, camera at 90");
        assertEquals(10.0, centre.z, 1e-9);
    }

    @Test
    @DisplayName("a streak far from the camera degrades to one ribbon, and past the interest radius is not drawn")
    void distantStreaksDegradeAndThenVanish() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        tracers.accept(1L, MOUNT, new ModelPoint(0.0, 0.0, 60.0), true, 0L);
        double lod = PointDefenseTracerStyle.LOD_CORE_ONLY_METRES;

        List<PointDefenseRenderer.Prepared> near = prepare(
                tracers, new InterceptFlashEffects(), 0L, 0.25, new Vector3d(0.0, 0.0, 0.0), IDENTITY);
        List<PointDefenseRenderer.Prepared> far = prepare(
                tracers, new InterceptFlashEffects(), 0L, 0.25, new Vector3d(lod + 10.0, 0.0, 0.0), IDENTITY);
        List<PointDefenseRenderer.Prepared> gone = prepare(
                tracers, new InterceptFlashEffects(), 0L, 0.25, new Vector3d(500.0, 0.0, 0.0), IDENTITY);

        assertEquals(2, near.stream().filter(p -> p.quad().layer() != PointDefenseGeometry.Layer.MUZZLE_FLASH).count());
        assertEquals(1, far.stream().filter(p -> p.quad().layer() != PointDefenseGeometry.Layer.MUZZLE_FLASH).count());
        assertTrue(gone.isEmpty());
    }

    @Test
    @DisplayName("a kill flash is four quads in the flash colours, at the committed position from the camera")
    void aKillFlashIsFourQuadsAtTheCommittedPosition() {
        InterceptFlashEffects flashes = new InterceptFlashEffects();
        flashes.accept(9L, 30.0, 4.0, -12.0, 0L);

        List<PointDefenseRenderer.Prepared> drawn = prepare(
                new PointDefenseTracerEffects(), flashes, 0L, 0.0, new Vector3d(10.0, 4.0, -12.0), IDENTITY);

        assertEquals(InterceptFlashStyle.QUADS_PER_FLASH, drawn.size());
        assertEquals(InterceptFlashStyle.CORE_COLOR_ARGB,
                layer(drawn, PointDefenseGeometry.Layer.FLASH_CORE).get(0).argb());
        assertEquals(InterceptFlashStyle.GLOW_COLOR_ARGB,
                layer(drawn, PointDefenseGeometry.Layer.FLASH_GLOW).get(0).argb());
        PointDefenseGeometry.Quad core = layer(drawn, PointDefenseGeometry.Layer.FLASH_CORE).get(0).quad();
        Vector3d centre = new Vector3d(core.a()).add(core.c()).mul(0.5);
        assertEquals(20.0, centre.x, 1e-9, "the flash is 20 m from the camera along x");
        assertEquals(0.0, centre.y, 1e-9);
        assertEquals(0.0, centre.z, 1e-9);
    }

    @Test
    @DisplayName("a kill flash fades out over its life and is not drawn once it is over")
    void aKillFlashFades() {
        InterceptFlashEffects flashes = new InterceptFlashEffects();
        flashes.accept(9L, 30.0, 0.0, 0.0, 0L);
        PointDefenseTracerEffects none = new PointDefenseTracerEffects();

        double fresh = layer(prepare(none, flashes, 0L, 0.0, CAMERA, IDENTITY), PointDefenseGeometry.Layer.FLASH_CORE)
                .get(0).alpha();
        double half = layer(
                prepare(none, flashes, InterceptFlashStyle.LIFETIME_TICKS / 2, 0.0, CAMERA, IDENTITY),
                PointDefenseGeometry.Layer.FLASH_CORE).get(0).alpha();

        assertEquals(1.0, fresh, 1e-9);
        assertEquals(0.5, half, 1e-9);
        assertTrue(prepare(none, flashes, InterceptFlashStyle.LIFETIME_TICKS, 0.0, CAMERA, IDENTITY).isEmpty());
    }

    @Test
    @DisplayName("a kill flash past the interest radius is not drawn")
    void aFarKillFlashIsNotDrawn() {
        InterceptFlashEffects flashes = new InterceptFlashEffects();
        flashes.accept(9L, 500.0, 0.0, 0.0, 0L);

        assertTrue(prepare(new PointDefenseTracerEffects(), flashes, 0L, 0.0, CAMERA, IDENTITY).isEmpty());
    }

    @Test
    @DisplayName("a full store of bursts and flashes never costs a frame more than the derived quad budget")
    void aFullFrameStaysInsideTheBudget() {
        PointDefenseTracerEffects tracers = new PointDefenseTracerEffects();
        InterceptFlashEffects flashes = new InterceptFlashEffects();
        // Far more than either cap, all live at the same instant, and all in range and in full detail.
        for (int shot = 0; shot < PointDefenseTracerStyle.MAX_ACTIVE_BURSTS * 3; shot++) {
            tracers.accept(shot, MOUNT, new ModelPoint(0.0, 0.0, 60.0), shot % 2 == 0, 0L);
            flashes.accept(shot, 5.0, 0.0, 5.0, 0L);
        }
        int budget = PointDefenseTracerStyle.MAX_QUADS_PER_FRAME + InterceptFlashStyle.MAX_QUADS_PER_FRAME;

        int worst = 0;
        for (long tick = 0; tick < 12; tick++) {
            for (int step = 0; step < 10; step++) {
                worst = Math.max(worst, prepare(tracers, flashes, tick, step / 10.0, CAMERA, IDENTITY).size());
            }
        }

        assertTrue(worst > 0, "the fixture must actually draw something");
        assertTrue(worst <= budget, "a frame drew " + worst + " quads against a budget of " + budget);
    }
}

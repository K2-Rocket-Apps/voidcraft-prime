package dev.voidcraft.adapter.vs.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry.Layer;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry.Look;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry.Quad;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamGeometryTest {

    /** The source hull sits at the origin; its emitter is at model (0.5, 1.5, 3.5). */
    private static final Matrix4d SOURCE = new Matrix4d();

    /** The held hull is 40 m north, turned a quarter about +Y. */
    private static final Matrix4d TARGET = new Matrix4d().translation(0.0, 0.0, -40.0).rotateY(Math.PI / 2.0);

    private static TractorBeamSample sample(TractorMode mode, int band) {
        return new TractorBeamSample(new ModelPoint(0.5, 1.5, 3.5), 22L, new ModelPoint(0.5, 2.5, 0.5), mode, band,
                TractorBeamPhase.HELD);
    }

    private static List<Quad> build(TractorMode mode, Look look, Vector3d viewpoint) {
        return TractorBeamGeometry.build(SOURCE, TARGET, sample(mode, 1), 1.0, 1.25, look, viewpoint);
    }

    @Test
    @DisplayName("each end goes through its own hull's transform, once")
    void endsAreWeldedToTheirOwnHulls() {
        Vector3d[] ends = TractorBeamGeometry.worldEnds(SOURCE, TARGET, sample(TractorMode.PULL, 0));

        assertEquals(new Vector3d(0.5, 1.5, 3.5), ends[0]);
        Vector3d latch = TARGET.transformPosition(new Vector3d(0.5, 2.5, 0.5));
        assertEquals(latch.x, ends[1].x, 1e-9);
        assertEquals(latch.y, ends[1].y, 1e-9);
        assertEquals(latch.z, ends[1].z, 1e-9);
        assertEquals(0.5, ends[1].x, 1e-9, "rotated a quarter about +Y, model +Z lands on world +X");
        assertEquals(-40.5, ends[1].z, 1e-9);
    }

    @Test
    @DisplayName("a pull draws its six layers, measured from the viewpoint, half a block off each end")
    void pullDrawsAllSixLayers() {
        Vector3d viewpoint = new Vector3d(10.0, 5.0, -15.0);
        List<Quad> quads = build(TractorMode.PULL, Look.DEFAULT, viewpoint);

        assertEquals(TractorBeamStyle.QUADS_PER_BEAM, quads.size());
        assertEquals(List.of(Layer.GLOW, Layer.GLOW, Layer.CORE, Layer.CHEVRON, Layer.EMITTER_DISC, Layer.GRIP_HALO),
                quads.stream().map(Quad::layer).toList());
        Quad core = quads.get(2);
        Vector3d start = new Vector3d(core.a()).add(core.d()).mul(0.5).add(viewpoint);
        Vector3d end = new Vector3d(core.b()).add(core.c()).mul(0.5).add(viewpoint);
        Vector3d[] ends = TractorBeamGeometry.worldEnds(SOURCE, TARGET, sample(TractorMode.PULL, 1));
        assertEquals(TractorBeamStyle.SURFACE_OFFSET_METRES, start.distance(ends[0]), 1e-9);
        assertEquals(TractorBeamStyle.SURFACE_OFFSET_METRES, end.distance(ends[1]), 1e-9);
    }

    @Test
    @DisplayName("a hold draws no chevron")
    void holdHasNoChevron() {
        List<Quad> quads = build(TractorMode.HOLD, Look.DEFAULT, new Vector3d());

        assertEquals(TractorBeamStyle.QUADS_PER_BEAM - 1, quads.size());
        assertTrue(quads.stream().noneMatch(quad -> quad.layer() == Layer.CHEVRON));
    }

    @Test
    @DisplayName("the chevron points at the emitter while pulling and at the target while pushing")
    void chevronCarriesTheMode() {
        Vector3d[] ends = TractorBeamGeometry.worldEnds(SOURCE, TARGET, sample(TractorMode.PULL, 0));
        Vector3d towardTarget = new Vector3d(ends[1]).sub(ends[0]).normalize();
        Look still = new Look(true, false, false);

        Quad pull = chevronOf(build(TractorMode.PULL, still, new Vector3d()));
        Quad push = chevronOf(build(TractorMode.PUSH, still, new Vector3d()));

        assertTrue(new Vector3d(pull.a()).sub(pull.c()).dot(towardTarget) < 0.0, "pull tip points home");
        assertTrue(new Vector3d(push.a()).sub(push.c()).dot(towardTarget) > 0.0, "push tip points out");
    }

    @Test
    @DisplayName("a tow carries a bar across the beam and a dock a diamond, each told apart by shape (ADR-0081)")
    void towAndDockMarkersAreShapes() {
        Vector3d[] ends = TractorBeamGeometry.worldEnds(SOURCE, TARGET, sample(TractorMode.TOW, 0));
        Vector3d along = new Vector3d(ends[1]).sub(ends[0]).normalize();
        Look still = new Look(true, false, false);

        Quad bar = chevronOf(build(TractorMode.TOW, still, new Vector3d()));
        double barLength = new Vector3d(bar.a()).sub(bar.b()).length();
        double barWidth = new Vector3d(bar.b()).sub(bar.c()).length();
        assertTrue(barWidth > 4.0 * barLength, "a tow bar is wide across the beam and thin along it");
        assertTrue(Math.abs(new Vector3d(bar.b()).sub(bar.c()).normalize().dot(along)) < 1e-9,
                "and lies across it");

        Quad diamond = chevronOf(build(TractorMode.DOCK, still, new Vector3d()));
        Vector3d tipToBack = new Vector3d(diamond.a()).sub(diamond.c());
        Vector3d wingToWing = new Vector3d(diamond.b()).sub(diamond.d());
        assertTrue(Math.abs(tipToBack.normalize().dot(along)) > 1.0 - 1e-9, "its points lie along the beam");
        assertTrue(Math.abs(wingToWing.normalize().dot(along)) < 1e-9, "and its wings across it");
        assertTrue(new Vector3d(diamond.a()).sub(diamond.c()).dot(along) < 0.0, "a dock points home");
    }

    @Test
    @DisplayName("reduced motion parks the chevron at the middle and draws a static gradient")
    void reducedMotionIsStatic() {
        Look still = new Look(true, false, false);
        List<Quad> early = TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.PULL, 1), 1.0, 0.0, still,
                new Vector3d());
        List<Quad> late = TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.PULL, 1), 1.0, 7.3, still,
                new Vector3d());

        assertEquals(early, late, "nothing about a beam may move with reduced motion");
        Quad core = early.get(2);
        assertTrue(alpha(core.argbA()) > alpha(core.argbB()), "brightest at the emitter");
    }

    @Test
    @DisplayName("without reduced motion the chevron travels and the brightness sweeps")
    void motionAnimates() {
        List<Quad> early = TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.PULL, 1), 1.0, 0.1,
                Look.DEFAULT, new Vector3d());
        List<Quad> late = TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.PULL, 1), 1.0, 0.6,
                Look.DEFAULT, new Vector3d());

        assertTrue(chevronOf(early).a().distance(chevronOf(late).a()) > 1.0);
        assertTrue(early.get(2).argbA() != late.get(2).argbA());
    }

    @Test
    @DisplayName("the colour-safe palette draws the Okabe-Ito sky blue")
    void colourSafe() {
        Quad core = build(TractorMode.PULL, new Look(false, false, true), new Vector3d()).get(2);

        assertEquals(TractorBeamStyle.COLOR_SAFE_CORE_ARGB & 0xFFFFFF, core.argbA() & 0xFFFFFF);
    }

    @Test
    @DisplayName("a near-breaking beam flickers, and reduced flash holds it steady")
    void flickerRespectsReducedFlash() {
        List<Integer> flicker = new ArrayList<>();
        List<Integer> steady = new ArrayList<>();
        for (int step = 0; step < 16; step++) {
            double seconds = step / 32.0;
            flicker.add(TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.HOLD, 3), 1.0, seconds,
                    new Look(true, false, false), new Vector3d()).get(4).argbA());
            steady.add(TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.HOLD, 3), 1.0, seconds,
                    new Look(true, true, false), new Vector3d()).get(4).argbA());
        }

        assertTrue(flicker.stream().distinct().count() > 1);
        assertEquals(1, steady.stream().distinct().count());
    }

    @Test
    @DisplayName("beyond 96 m a beam is one ribbon")
    void farBeamIsOneRibbon() {
        List<Quad> quads = build(TractorMode.PULL, Look.DEFAULT, new Vector3d(300.0, 0.0, 0.0));

        assertEquals(1, quads.size());
    }

    @Test
    @DisplayName("the frame's worst case is eight beams of six quads")
    void budget() {
        int quads = 0;
        for (int beam = 0; beam < TractorBeamStyle.MAX_BEAMS_DRAWN; beam++) {
            quads += build(TractorMode.values()[beam % 3], Look.DEFAULT, new Vector3d(beam, 0.0, 0.0)).size();
        }

        assertTrue(quads <= TractorBeamStyle.MAX_QUADS_PER_FRAME);
        assertEquals(48, TractorBeamStyle.MAX_QUADS_PER_FRAME);
    }

    @Test
    @DisplayName("a faded-out or degenerate beam draws nothing")
    void nothingToDraw() {
        assertTrue(TractorBeamGeometry.build(SOURCE, TARGET, sample(TractorMode.PULL, 0), 0.0, 0.0, Look.DEFAULT,
                new Vector3d()).isEmpty());
        assertTrue(TractorBeamGeometry.build(SOURCE, SOURCE, new TractorBeamSample(new ModelPoint(0.5, 1.5, 3.5), 22L,
                new ModelPoint(0.5, 1.5, 3.5), TractorMode.PULL, 0, TractorBeamPhase.HELD), 1.0, 0.0, Look.DEFAULT,
                new Vector3d()).isEmpty());
    }

    @Test
    @DisplayName("a sound is placed at the point on the beam nearest the listener")
    void nearestPoint() {
        Vector3d emitter = new Vector3d(0.0, 0.0, 0.0);
        Vector3d latch = new Vector3d(0.0, 0.0, -40.0);

        assertEquals(new Vector3d(0.0, 0.0, -10.0),
                TractorBeamGeometry.nearestPointOnBeam(emitter, latch, new Vector3d(30.0, 4.0, -10.0)));
        assertEquals(emitter, TractorBeamGeometry.nearestPointOnBeam(emitter, latch, new Vector3d(0.0, 0.0, 20.0)));
        assertEquals(latch, TractorBeamGeometry.nearestPointOnBeam(emitter, latch, new Vector3d(0.0, 0.0, -90.0)));
    }

    private static Quad chevronOf(List<Quad> quads) {
        return quads.stream().filter(quad -> quad.layer() == Layer.CHEVRON).findFirst().orElseThrow();
    }

    private static int alpha(int argb) {
        return (argb >>> 24) & 0xFF;
    }
}

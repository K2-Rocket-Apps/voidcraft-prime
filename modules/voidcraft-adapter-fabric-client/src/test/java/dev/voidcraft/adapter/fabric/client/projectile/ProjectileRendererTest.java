package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.client.projectile.ProjectileTracks;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What one frame draws, decided with no graphics pipeline running: which rounds, at which level of
 * detail, oriented which way, and — the part a comment cannot enforce — how much it can ever cost.
 *
 * <p>{@code ProjectileRenderer.prepare} is the whole per-frame decision. The buffer code after it
 * needs a live {@code RenderSystem} and is not driven here, for the same reason {@code
 * WeaponBeamRenderer}'s is not.
 */
class ProjectileRendererTest {

    private static final int LAUNCH = 0;
    private static final Vector3d CAMERA = new Vector3d(0.0, 64.0, 0.0);

    /**
     * One round at an exact distance along +x from the camera.
     *
     * <p>Deliberately stationary. A round with a velocity is drawn one cadence <em>behind</em> its
     * latest sample — Issue #152's policy, tested where it lives — and these cases are about range
     * thresholds, so a round whose drawn position is its sampled position is what makes a distance
     * in the assertion mean the distance the renderer actually measures.
     */
    private static void roundAt(ProjectileTracks tracks, long id, double distanceMetres) {
        assertTrue(tracks.observeSnapshot(
                id, CAMERA.x + distanceMetres, CAMERA.y, CAMERA.z, 0.0f, 0.0f, 0.0f, 0L));
    }

    private static List<ProjectileRenderer.Prepared> prepared(ProjectileTracks tracks, long clientTick) {
        List<ProjectileRenderer.Prepared> out = new ArrayList<>();
        ProjectileRenderer.prepare(tracks, clientTick, 0.0, CAMERA, out);
        return out;
    }

    private static int quadCount(List<ProjectileRenderer.Prepared> prepared) {
        return prepared.stream().mapToInt(round -> round.quads().size()).sum();
    }

    @Test
    @DisplayName("a live round near the camera is drawn in full")
    void aNearRoundIsDrawnInFull() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, 10.0);

        List<ProjectileRenderer.Prepared> prepared = prepared(tracks, 0L);

        assertEquals(1, prepared.size());
        assertEquals(MunitionVisualStyle.QUADS_PER_ROUND, prepared.get(0).quads().size());
    }

    @Test
    @DisplayName("past its family's level of detail a round degrades to its engine glow")
    void aDistantRoundDegradesToItsGlow() {
        MunitionVisualStyle style = MunitionVisualStyle.of(MunitionVisualStyle.DEFAULT_KIND);
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, style.lodGlowOnlyMetres() + 1.0);

        List<ProjectileRenderer.Prepared> prepared = prepared(tracks, 0L);

        assertEquals(1, prepared.size());
        assertEquals(MunitionVisualStyle.QUADS_PER_DISTANT_ROUND, prepared.get(0).quads().size());
    }

    @Test
    @DisplayName("past the interest radius nothing is drawn, because nothing was ever broadcast")
    void aRoundPastTheInterestRadiusIsNotDrawn() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, ProjectileBroadcast.INTEREST_RADIUS_METRES);

        assertTrue(prepared(tracks, 0L).isEmpty());
    }

    @Test
    @DisplayName("the cull threshold is the broadcast interest radius itself, not a copy of it")
    void theCullThresholdIsTheBroadcastRadius() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, ProjectileBroadcast.INTEREST_RADIUS_METRES - 0.5);
        roundAt(tracks, 2L, ProjectileBroadcast.INTEREST_RADIUS_METRES + 0.5);

        assertEquals(1, prepared(tracks, 0L).size(),
                "just inside the radius draws, just outside does not");
        assertTrue(ProjectileBroadcast.INTEREST_RADIUS_METRES
                        <= MunitionVisualStyle.MAX_LOD_GLOW_ONLY_METRES,
                "every style degrades inside the radius the server actually broadcasts within");
    }

    @Test
    @DisplayName("a stale round is not drawn frozen while it waits to be expired")
    void aStaleRoundIsNotDrawn() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, 10.0);

        assertTrue(prepared(tracks, ProjectileTracks.STALE_AFTER_TICKS).isEmpty(),
                "expire() runs on the client tick, not on the frame, so the frame must check too");
    }

    @Test
    @DisplayName("a round is drawn oriented along the velocity the server gave it")
    void roundsAreOrientedAlongTheirAuthoritativeVelocity() {
        ProjectileTracks tracks = new ProjectileTracks();
        assertTrue(tracks.observeSnapshot(
                1L, CAMERA.x + 10.0, CAMERA.y, CAMERA.z, 0.0f, 0.0f, -3.0f, 0L));

        ProjectileBodyGeometry.Quad slab = prepared(tracks, 0L).get(0).quads().stream()
                .filter(quad -> quad.layer() == ProjectileBodyGeometry.Layer.BODY)
                .findFirst()
                .orElseThrow();

        Vector3d alongBody = new Vector3d(slab.a()).sub(slab.d()).normalize();
        assertEquals(-1.0, alongBody.z(), 1e-9, "the round flies along -z, so its body must too");
    }

    @Test
    @DisplayName("a round is drawn as the family its launch named, not as the default")
    void roundsAreDrawnAsTheFamilyTheyWereLaunchedAs() {
        ProjectileTracks tracks = new ProjectileTracks();
        assertTrue(tracks.observeEvent(1L, LAUNCH, MunitionKind.TORPEDO.ordinal(),
                CAMERA.x + 10.0, CAMERA.y, CAMERA.z));
        roundAt(tracks, 1L, 10.0);

        assertEquals(MunitionVisualStyle.of(MunitionKind.TORPEDO), prepared(tracks, 0L).get(0).style());
    }

    @Test
    @DisplayName("a round whose launch was never heard is drawn as the default family")
    void unidentifiedRoundsFallBackToTheDefaultFamily() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, 10.0);

        assertEquals(MunitionVisualStyle.of(MunitionVisualStyle.DEFAULT_KIND),
                prepared(tracks, 0L).get(0).style());
    }

    @Test
    @DisplayName("a full store of rounds at point-blank range still costs no more than the budget")
    void theWorstCaseFrameStaysInsideTheBudget() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long id = 0; id < ProjectileTracks.MAX_TRACKS; id++) {
            assertTrue(tracks.observeEvent(id, LAUNCH, MunitionKind.TORPEDO.ordinal(),
                    CAMERA.x, CAMERA.y, CAMERA.z));
            roundAt(tracks, id, 1.0);
        }
        assertEquals(ProjectileTracks.MAX_TRACKS, tracks.trackCount());

        int quads = quadCount(prepared(tracks, 0L));

        assertEquals(ProjectileRenderer.MAX_QUADS_PER_FRAME, quads,
                "every live track drawn in full is exactly the worst case the budget states");
    }

    @Test
    @DisplayName("firing far more rounds than the cap does not cost more than the cap")
    void costFollowsLiveTracksNotRoundsFired() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long id = 0; id < ProjectileTracks.MAX_TRACKS * 4L; id++) {
            roundAt(tracks, id, 1.0);
        }

        assertTrue(quadCount(prepared(tracks, 0L)) <= ProjectileRenderer.MAX_QUADS_PER_FRAME,
                "the store's cap is what bounds the frame, whatever the fire rate was");
    }

    @Test
    @DisplayName("preparing a frame clears whatever the last frame left, so nothing is drawn twice")
    void preparingReusesTheCallersList() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, 10.0);
        List<ProjectileRenderer.Prepared> out = new ArrayList<>();

        ProjectileRenderer.prepare(tracks, 0L, 0.0, CAMERA, out);
        ProjectileRenderer.prepare(tracks, 0L, 0.0, CAMERA, out);

        assertEquals(1, out.size());
    }

    @Test
    @DisplayName("an emptied store draws nothing, so a terminal event removes the visual at once")
    void aForgottenRoundLeavesNothingToDraw() {
        ProjectileTracks tracks = new ProjectileTracks();
        roundAt(tracks, 1L, 10.0);
        assertEquals(1, prepared(tracks, 0L).size());

        tracks.forget(1L);

        assertTrue(prepared(tracks, 0L).isEmpty(), "no orphan may outlive the track by a frame");
    }
}

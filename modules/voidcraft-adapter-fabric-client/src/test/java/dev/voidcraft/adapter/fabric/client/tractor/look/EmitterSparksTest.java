package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Kind;
import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Sprite;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The small lights round an emitter: the page's lightning, falling gravitons, ripples, shock ring and hot sparks. */
class EmitterSparksTest {

    private static GravitonPose.State state(boolean charging, double charge, boolean beam, double heat,
            double tripped) {
        return new GravitonPose.State(1.0, 9.0, false, charging, charge, beam, false, 0.0, heat, tripped, false, 1.0);
    }

    private static List<Sprite> at(GravitonPose.State state, double t) {
        return EmitterSparks.of(GravitonPose.of(state, t, 0.0), state, t);
    }

    private static long count(List<Sprite> sprites, Kind kind) {
        return sprites.stream().filter(sprite -> sprite.kind() == kind).count();
    }

    @Test
    void nothingRoundAnEmitterThatRests() {
        assertTrue(at(GravitonPose.State.SHUT, 3.0).isEmpty());
        assertTrue(at(state(false, 0.0, false, 0.0, -1.0), 3.0).isEmpty());
    }

    @Test
    void gravitonsFallInFasterAndThickerAsItCharges() {
        assertEquals(20 + 3 + 1, count(at(state(true, 0.1, false, 0.0, -1.0), 3.0), Kind.GLOW));
        assertEquals(20 + 32 + 1, count(at(state(true, 0.9, false, 0.0, -1.0), 3.0), Kind.GLOW));
        assertEquals(1, count(at(state(true, 0.5, false, 0.0, -1.0), 3.0), Kind.RING));
        GravitonPose pose = GravitonPose.of(state(true, 0.5, false, 0.0, -1.0), 3.0, 0.0);
        for (Sprite sprite : at(state(true, 0.5, false, 0.0, -1.0), 3.0)) {
            double far = sprite.at().distance(pose.core());
            assertTrue(far <= pose.radius() + 0.77, "a mote " + far + " away");
            assertTrue(sprite.strength() >= 0.0);
        }
    }

    @Test
    void lightningRunsFromTheArmsTipsToTheField() {
        List<double[]> ends = new ArrayList<>();
        int[] bolts = new int[2];
        for (int i = 0; i < 400; i++) {
            double t = i / 30.0;
            for (int k = 0; k < 2; k++) {
                GravitonPose.State state = k == 0 ? state(false, 0.0, true, 0.0, -1.0)
                        : state(true, 0.95, false, 0.0, -1.0);
                GravitonPose pose = GravitonPose.of(state, t, 0.0);
                List<Sprite> streaks = at(state, t).stream().filter(s -> s.kind() == Kind.STREAK).toList();
                assertEquals(0, streaks.size() % 4, "four pieces a bolt");
                bolts[k] += streaks.size() / 4;
                for (int n = 0; n < streaks.size(); n += 4) {
                    Vector3d start = streaks.get(n).at();
                    assertTrue(pose.tips().stream().anyMatch(tip -> tip.distance(start) < 1e-9),
                            "it starts at a tip");
                    for (int j = 1; j < 4; j++) {
                        assertEquals(0.0, streaks.get(n + j).at().distance(streaks.get(n + j - 1).to()), 1e-9);
                    }
                    ends.add(new double[] {streaks.get(n + 3).to().distance(pose.core()), pose.radius()});
                }
            }
        }
        for (double[] end : ends) {
            assertEquals(end[1], end[0], 1e-6, "it ends on the field");
        }
        assertTrue(bolts[0] > 100, "now and then while it holds: " + bolts[0]);
        assertTrue(bolts[1] > bolts[0] * 3, "far more often near full charge: " + bolts[1]);
    }

    @Test
    void aTripSendsOneShockRingAndThenNothing() {
        assertEquals(1, count(at(state(false, 0.0, false, 300.0, 0.2), 3.0), Kind.WAVE));
        assertEquals(0, count(at(state(false, 0.0, false, 300.0, 0.7), 3.0), Kind.WAVE));
        double early = at(state(false, 0.0, false, 300.0, 0.1), 3.0).get(0).size();
        assertTrue(at(state(false, 0.0, false, 300.0, 0.4), 3.0).get(0).size() > early);
    }

    @Test
    void pastEightHundredItThrowsSparks() {
        int cool = 0;
        int hot = 0;
        for (int i = 0; i < 60; i++) {
            cool += (int) count(at(state(false, 0.0, false, 790.0, -1.0), i / 12.0), Kind.STREAK);
            hot += (int) count(at(state(false, 0.0, false, 820.0, -1.0), i / 12.0), Kind.STREAK);
        }
        assertEquals(0, cool);
        assertTrue(hot > 50, "" + hot);
    }

    @Test
    void theMeshHasOneSquareASpriteAndKeepsItsStrength() {
        Sprite glow = new Sprite(Kind.GLOW, new Vector3d(1, 2, 3), null, 0.5, 0.2, 0.4, 1.0, 2.0);
        Sprite streak = new Sprite(Kind.STREAK, new Vector3d(0, 0, -5), new Vector3d(0, 2, -5), 0.1, 1, 1, 1, 1.0);
        float[] mesh = EmitterSparks.mesh(List.of(glow, streak), new Vector3d(1, 0, 0), new Vector3d(0, 1, 0));
        assertEquals(2 * 4 * EmitterSparks.FLOATS, mesh.length);
        assertEquals(0.5, mesh[0], 1e-6);
        assertEquals(1.5, mesh[1], 1e-6);
        assertEquals(1.5, mesh[EmitterSparks.FLOATS], 1e-6);
        assertEquals(2.0, mesh[8] * mesh[8] * EmitterSparks.STRONGEST, 1e-5);
        int second = 4 * EmitterSparks.FLOATS;
        assertEquals(0.1, Math.abs(mesh[second]), 1e-6, "a streak is as wide as it says, across the view");
        assertEquals(0.0, mesh[second + 1], 1e-6);
        assertEquals(2.0, mesh[second + EmitterSparks.FLOATS + 1], 1e-6);
        assertEquals(1 + 4 * Kind.STREAK.ordinal(), mesh[second + EmitterSparks.FLOATS + 3], 1e-6);
    }

    @Test
    void aRingRoundABeamLiesAcrossItAndAFlareAlongTheScreen() {
        Vector3d right = new Vector3d(1.0, 0.0, 0.0);
        Vector3d up = new Vector3d(0.0, 1.0, 0.0);
        Vector3d axis = new Vector3d(1.0, 2.0, 0.5).normalize();
        float[] ring = EmitterSparks.mesh(List.of(new Sprite(Kind.RING, new Vector3d(0.0, 0.0, -9.0), null, 3.0, 1.0,
                1.0, 1.0, 1.0, axis, 1.0)), right, up);
        for (int i = 0; i < ring.length; i += EmitterSparks.FLOATS) {
            Vector3d arm = new Vector3d(ring[i], ring[i + 1], ring[i + 2] + 9.0);
            assertEquals(0.0, arm.dot(axis), 1e-5, "every corner lies in the plane across the beam");
            assertEquals(3.0 * Math.sqrt(2.0), arm.length(), 1e-5);
        }
        float[] flare = EmitterSparks.mesh(List.of(new Sprite(Kind.FLARE, new Vector3d(0.0, 0.0, -9.0), null, 0.5, 1.0,
                1.0, 1.0, 1.0, null, 14.0)), right, up);
        assertEquals(-7.0f, flare[0], 1e-5f);
        assertEquals(-0.5f, flare[1], 1e-5f);
        assertEquals(4.0f * Kind.FLARE.ordinal() - 1.0f, flare[3], 1e-5f);
    }
}

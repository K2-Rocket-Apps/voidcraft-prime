package dev.voidcraft.adapter.fabric.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.PoseStack;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

class AnnihilatorRigTest {
    private static byte[] resource(String location) throws IOException {
        String path = "/assets/" + location.replace(':', '/');
        try (var stream = AnnihilatorRigTest.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IOException(path);
            }
            return stream.readAllBytes();
        }
    }

    private static Map<String, Matrix4f> sample(AnnihilatorRig rig, String clip, float time) {
        PoseStack stack = new PoseStack();
        Map<String, Matrix4f> parts = new HashMap<>();
        int[] totals = new int[4];
        rig.sample(stack, clip, time, (name, mesh) -> {
            Matrix4f transform = new Matrix4f(stack.last().pose());
            assertTrue(transform.isFinite());
            parts.put(name, transform);
            totals[0] += mesh.full().triangles();
            totals[1] += mesh.reduced().triangles();
            totals[2] += mesh.full().emissiveTriangles();
            totals[3] += mesh.reduced().emissiveTriangles();
        });
        assertTrue(stack.clear());
        assertTrue(totals[0] <= 32000 && totals[0] > totals[1] && totals[1] > 0);
        assertTrue(totals[2] > 0 && totals[3] > 0);
        return parts;
    }

    @Test
    void fourDistinctModesAndSeamlessLoops() throws IOException {
        AnnihilatorRig rig = new AnnihilatorRig(AnnihilatorRigTest::resource);
        String[] inserts = {"Lance", "Scatter_0", "Lens", "Super_Torpedo"};
        for (var mode : AnnihilatorRenderer.Mode.values()) {
            var start = sample(rig, mode.idle, 0);
            var end = sample(rig, mode.idle, rig.duration(mode.idle));
            var turn = sample(rig, mode.idle, 0.31f);
            for (int i = 0; i < inserts.length; i++) {
                assertEquals(mode.ordinal() == i, start.containsKey(inserts[i]));
            }
            start.forEach((name, matrix) -> assertTrue(matrix.equals(end.get(name), 0.0001f), name));
            assertFalse(start.get("Rotor_0").equals(turn.get("Rotor_0"), 0.001f));
            assertFalse(start.get("Pulse").equals(turn.get("Pulse"), 0.001f));
            var changed = sample(rig, mode.change, rig.duration(mode.change));
            assertEquals(start.keySet(), changed.keySet());
            var press = sample(rig, mode.charge, rig.duration(mode.charge));
            assertFalse(start.get("Vent_1_0").equals(press.get("Vent_1_0"), 0.001f));
            var kick = sample(rig, mode.discharge, 0.1f);
            assertFalse(start.get("Carriage").equals(kick.get("Carriage"), 0.001f));
            assertEquals(mode.discharge, AnnihilatorRenderer.preview(rig, mode, 1.3f).clip());
            assertEquals(mode.cooldown, AnnihilatorRenderer.preview(rig, mode, 2.4f).clip());
            assertEquals(mode.idle, AnnihilatorRenderer.preview(rig, mode, 5).clip());
        }
        assertFalse(sample(rig, "AN_Launch", 1).containsKey("Super_Torpedo"));
    }

    @Test
    void aClipTakesOverFromWhereTheLastOneWas() throws IOException {
        var rig = new AnnihilatorRig(AnnihilatorRigTest::resource);
        for (var mode : AnnihilatorRenderer.Mode.values()) {
            float idling = rig.duration(mode.idle) / 2;
            var before = sample(rig, mode.idle, idling);
            var after = sample(rig, mode.discharge, 0);
            Map<String, Matrix4f> earlier = null;
            for (int i = 20; i >= 0; i--) {
                PoseStack poses = new PoseStack();
                Map<String, Matrix4f> now = new HashMap<>();
                rig.sample(poses, mode.discharge, 0, new AnnihilatorRig.Leaving(mode.idle, idling, i / 20f, null),
                        0,
                        (name, mesh) -> now.put(name, new Matrix4f(poses.last().pose())));
                if (i == 20) {
                    before.forEach((name, at) -> assertTrue(at.equals(now.get(name), .0001f), "starts at " + name));
                }
                if (i == 0) {
                    after.forEach((name, at) -> assertTrue(at.equals(now.get(name), .0001f), "ends at " + name));
                }
                if (earlier != null) {
                    // The vents have 68 degrees to open and the rotors half a turn to make.
                    earlier.forEach((name, at) -> assertTrue(at.equals(now.get(name), .2f), "jumps at " + name));
                }
                earlier = now;
            }
        }
    }

    @Test
    void aFadeThatIsInterruptedGoesOnFromWhatItShowed() throws IOException {
        var rig = new AnnihilatorRig(AnnihilatorRigTest::resource);
        var mode = AnnihilatorRenderer.Mode.PENETRATOR;
        var playing = new AnnihilatorRenderer.Playing();
        var idle = new AnnihilatorRenderer.Frame(mode.idle, rig.duration(mode.idle) / 2, 200);
        var fired = new AnnihilatorRenderer.Frame(mode.discharge, 0, 255);
        var changing = new AnnihilatorRenderer.Frame(mode.change, 0, 225);
        assertNull(playing.play("idle", false, idle, 10), "nothing to take over from");
        assertEquals(1, playing.play("fire", true, fired, 11).weight(), 1e-6);
        // Asked where the muzzle will be at the end of the tick, before the next frame is drawn.
        assertNull(playing.leaving(13));
        var fading = playing.play("fire", true, fired, 11.8);
        assertEquals(.5f, fading.weight(), 1e-6, "looking ahead did not end it");
        var before = shown(rig, fired, fading);
        var after = shown(rig, changing, playing.play("switch", false, changing, 11.8));
        before.forEach((name, at) -> assertTrue(at.equals(after.get(name), .0001f), "jumps at " + name));
        for (int i = 0; i < 50; i++) {
            playing.play("again " + i, false, changing, 12 + i);
        }
        int depth = 0;
        for (var fade = playing.leaving(61); fade != null; fade = fade.before()) {
            depth++;
        }
        assertTrue(depth <= 5, "what no longer shows is dropped: " + depth);
    }

    private static Map<String, Matrix4f> shown(AnnihilatorRig rig, AnnihilatorRenderer.Frame frame,
            AnnihilatorRig.Leaving fade) {
        PoseStack poses = new PoseStack();
        Map<String, Matrix4f> parts = new HashMap<>();
        rig.sample(poses, frame.clip(), frame.seconds(), fade, 0,
                (name, mesh) -> parts.put(name, new Matrix4f(poses.last().pose())));
        return parts;
    }

    @Test
    void ventOpeningUsesHeatAndBeamSocketFollowsCarriage() throws IOException {
        var rig = new AnnihilatorRig(AnnihilatorRigTest::resource);
        PoseStack poses = new PoseStack();
        Map<String, Matrix4f> hot = new HashMap<>();
        rig.sample(poses, "AN_Idle", 0, 1, (name, mesh) -> hot.put(name, new Matrix4f(poses.last().pose())));
        assertTrue(sample(rig, "AN_Vent_Open", rig.duration("AN_Vent_Open")).get("Vent_1_0")
                .equals(hot.get("Vent_1_0"), .001f));
        assertEquals(-15.64, rig.tip("AN_Idle", 0).z(), .001);
        assertEquals(-13.58, rig.tip("AN_Launch", 0).z(), .001);
        assertFalse(rig.tip("AN_Fire_Penetrator", .1f).equals(rig.tip("AN_Idle", 0)));
    }

    @Test
    void activeDischargesSurviveScarAndVentPressure() {
        for (int active : new int[] {1, 2, 3, 4, 5, 7, 11}) {
            assertTrue(AxEffects.priority(active) > AxEffects.priority(6));
            assertTrue(AxEffects.priority(active) > AxEffects.priority(12));
        }
        assertTrue(AxEffects.priority(10) > AxEffects.priority(6));
    }

    @Test
    void rejectsBrokenPartsAsAUnit() {
        assertThrows(IOException.class, () -> new AnnihilatorRig(path ->
                path.endsWith("pulse.vmesh") ? new byte[8] : resource(path)));
    }
}

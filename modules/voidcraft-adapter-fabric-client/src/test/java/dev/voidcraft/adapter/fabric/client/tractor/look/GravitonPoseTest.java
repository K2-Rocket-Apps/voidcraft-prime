package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The Graviton emitter's pose against the approved page: {@code graviton-poses.json} is what the page's own
 * {@code emitterE} drew at 40 moments of booting, charging, holding, tripping and losing power.
 */
class GravitonPoseTest {

    private static JsonArray moments() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(
                GravitonPoseTest.class.getResourceAsStream("/tractor/graviton-poses.json"), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonArray();
        }
    }

    private static GravitonPose.State state(JsonObject s) {
        return new GravitonPose.State(s.get("open").getAsDouble(), s.get("engq").getAsDouble(),
                s.get("quick").getAsInt() == 1, s.get("charging").getAsInt() == 1, s.get("c").getAsDouble(),
                s.get("beam").getAsInt() == 1, s.get("warm").getAsInt() == 1, s.get("strain").getAsDouble(),
                s.get("heat").getAsDouble(), s.get("tripq").getAsDouble(), s.get("nopow").getAsInt() == 1,
                s.get("flick").getAsDouble());
    }

    @Test
    void everyPartIsWhereThePageHasIt() throws IOException {
        int checked = 0;
        for (JsonElement element : moments()) {
            JsonObject moment = element.getAsJsonObject();
            double t = moment.get("t").getAsDouble();
            GravitonPose.State state = state(moment.getAsJsonObject("s"));
            GravitonPose pose = GravitonPose.of(state, t, t * GravitonPose.spin(state));
            List<GravitonPose.Part> parts = pose.parts().stream().filter(part -> !part.name().equals("E_inner"))
                    .toList();
            JsonArray page = moment.getAsJsonArray("parts");
            assertEquals(page.size(), parts.size(), "parts at " + t);
            for (int i = 0; i < parts.size(); i++) {
                JsonObject theirs = page.get(i).getAsJsonObject();
                GravitonPose.Part ours = parts.get(i);
                String where = ours.name() + " " + i + " at " + t;
                assertEquals(theirs.get("id").getAsString(), ours.name(), where);
                assertEquals(theirs.get("g").getAsDouble(), ours.light(), 2e-4, where + " light");
                float[] placed = ours.at().get(new float[16]);
                for (int k = 0; k < 16; k++) {
                    assertEquals(theirs.getAsJsonArray("m").get(k).getAsDouble(), placed[k], 2e-4, where + " " + k);
                }
                checked++;
            }
            JsonArray tips = moment.getAsJsonArray("tips");
            for (int i = 0; i < tips.size(); i++) {
                org.joml.Vector3d tip = pose.tips().get(i);
                double[] ours = {tip.x, tip.y, tip.z};
                for (int k = 0; k < 3; k++) {
                    assertEquals(tips.get(i).getAsJsonArray().get(k).getAsDouble(), ours[k], 2e-4,
                            "tip " + i + " at " + t);
                }
            }
        }
        assertTrue(checked > 500, checked + " parts");
    }

    @Test
    void theFieldSwellsFlickersAndPopsAsThePageHasIt() throws IOException {
        for (JsonElement element : moments()) {
            JsonObject moment = element.getAsJsonObject();
            double t = moment.get("t").getAsDouble();
            GravitonPose.State state = state(moment.getAsJsonObject("s"));
            GravitonPose.Field field = GravitonPose.of(state, t, 0.0).field();
            if (moment.get("wall").isJsonNull()) {
                assertNull(field, "no field at " + t);
                continue;
            }
            assertNotNull(field, "a field at " + t);
            JsonObject wall = moment.getAsJsonObject("wall");
            assertEquals(wall.get("al").getAsDouble(), field.strength(), 2e-4, "strength at " + t);
            double[] ours = {field.centre().x, field.centre().y, field.centre().z, field.radii().x, field.radii().y,
                field.radii().z, field.colour().x, field.colour().y, field.colour().z};
            String[] names = {"at", "rad", "col"};
            for (int k = 0; k < 9; k++) {
                assertEquals(wall.getAsJsonArray(names[k / 3]).get(k % 3).getAsDouble(), ours[k], 2e-4,
                        names[k / 3] + " " + k % 3 + " at " + t);
            }
        }
    }

    /** What the block looks like when nobody uses it. */
    @Test
    void shutItIsFoldedAndDark() {
        GravitonPose pose = GravitonPose.of(GravitonPose.State.SHUT, 5.0, 0.0);
        assertNull(pose.field());
        assertTrue(pose.parts().stream().noneMatch(part -> part.name().equals("E_disk")));
        assertEquals(14, pose.parts().size());
        for (GravitonPose.Part part : pose.parts()) {
            if (part.name().equals("E_fore") || part.name().equals("E_tip")) {
                assertEquals(0.0, part.light(), 1e-9, part.name());
            }
        }
    }
}

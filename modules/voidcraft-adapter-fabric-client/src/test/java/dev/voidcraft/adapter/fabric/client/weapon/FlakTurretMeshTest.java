package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.voidcraft.adapter.fabric.client.weapon.FlakTurretMesh.Glow;
import dev.voidcraft.adapter.fabric.client.weapon.FlakTurretMesh.Part;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The two big flak turrets as they ship, and what the reader does with a file that is not one. */
class FlakTurretMeshTest {

    private static final List<ComponentGrade> BIG = List.of(ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);

    static FlakTurretMesh shipped(ComponentGrade grade) throws IOException {
        try (Reader in = file(grade)) {
            return FlakTurretMesh.read(in);
        }
    }

    private static Reader file(ComponentGrade grade) throws IOException {
        String name = "/assets/voidcraft/turret/flak_cannon_" + grade.name().toLowerCase(Locale.ROOT) + ".json";
        InputStream in = FlakTurretMeshTest.class.getResourceAsStream(name);
        if (in == null) {
            throw new IOException(name + " is missing");
        }
        return new InputStreamReader(in, StandardCharsets.UTF_8);
    }

    @Test
    void eachHasTheBarrelsItsClassFiresAndEveryPartThatMoves() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = shipped(grade);
            assertEquals(FlakTurretMotion.spec(grade).barrels(), mesh.barrels().size(), grade + "'s barrels");
            assertEquals(mesh.barrels().size(), mesh.barrels().stream().distinct().count(), "no two in one place");
            for (Part part : List.of(Part.HOUSE, Part.CRADLE, Part.BARREL)) {
                assertTrue(!mesh.faces().get(part).isEmpty(), grade + " has a " + part);
            }
            assertTrue(mesh.lights().get(Part.HOUSE).stream().anyMatch(light -> light.glow() == Glow.CHARGE));
            assertTrue(mesh.lights().get(Part.BARREL).stream().anyMatch(light -> light.glow() == Glow.HEAT));
            assertTrue(mesh.lights().values().stream().flatMap(List::stream)
                    .anyMatch(light -> light.glow() == Glow.TRACK), grade + " shows that it is following a target");
        }
        assertTrue(shipped(ComponentGrade.STRATEGIC).dish() != null, "the strategic cannon has a tracking dish");
    }

    @Test
    void eachStaysInsideItsBudgetAndThinsOutWithDistance() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = shipped(grade);
            assertTrue(mesh.faceCount(FlakTurretLod.NEAR) <= 260, grade + " up close");
            assertTrue(mesh.faceCount(FlakTurretLod.MID) <= 150, grade + " at 32 to 96 m");
            assertTrue(mesh.faceCount(FlakTurretLod.FAR) <= 80, grade + " past 96 m");
            for (FlakTurretLod lod : FlakTurretLod.values()) {
                for (Part part : List.of(Part.HOUSE, Part.CRADLE, Part.BARREL)) {
                    assertTrue(mesh.faces().get(part).stream().anyMatch(face -> face.drawnAt(lod)),
                            grade + " keeps its " + part + " at " + lod);
                }
            }
        }
    }

    @Test
    void everyFaceHasItsDirectionAndStaysInItsSprite() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = shipped(grade);
            for (Part part : mesh.faces().keySet()) {
                for (FlakTurretMesh.Face face : mesh.faces().get(part)) {
                    FlakTurretMesh.Point n = face.normal();
                    assertEquals(1.0, Math.sqrt(n.x() * n.x() + n.y() * n.y() + n.z() * n.z()), 1e-4);
                    for (int i = 0; i < 20; i += 5) {
                        assertTrue(face.corners()[i + 3] >= 0f && face.corners()[i + 3] <= 1f);
                        assertTrue(face.corners()[i + 4] >= 0f && face.corners()[i + 4] <= 1f);
                    }
                }
            }
        }
    }

    @Test
    void theMuzzleIsWhereTheBarrelsEnd() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = shipped(grade);
            float end = 0f;
            for (FlakTurretMesh.Face face : mesh.faces().get(Part.BARREL)) {
                for (int i = 2; i < 20; i += 5) {
                    end = Math.max(end, face.corners()[i]);
                }
            }
            assertEquals(end, mesh.muzzle(), 1e-4, "the flash starts at the bore of the " + grade);
            assertTrue(mesh.ports() < mesh.muzzle() / 2, "the ports are in the brake");
        }
    }

    @Test
    void aFaceTurnedRoundFacesTheOtherWay() throws IOException {
        FlakTurretMesh.Face face = read(changed(root -> { })).faces().get(Part.HOUSE).get(0);
        FlakTurretMesh.Face back = read(changed(root -> {
            JsonArray values = house(root);
            JsonArray turned = new JsonArray();
            turned.add(values.get(0));
            for (int corner = 3; corner >= 0; corner--) {
                for (int i = 0; i < 5; i++) {
                    turned.add(values.get(1 + corner * 5 + i));
                }
            }
            root.getAsJsonObject("parts").getAsJsonArray("house").set(0, turned);
        })).faces().get(Part.HOUSE).get(0);
        assertEquals(-face.normal().x(), back.normal().x(), 1e-5);
        assertEquals(-face.normal().y(), back.normal().y(), 1e-5);
        assertEquals(-face.normal().z(), back.normal().z(), 1e-5);
    }

    @Test
    void aFileThatIsNoWholeTurretIsRefusedWithItsReason() throws IOException {
        assertRefused("not a turret", "{ \"version\": 1, ");
        assertRefused("not a turret", "[]");
        assertRefused("not a turret", "");
        assertRefused("no \"version\"", "{}");
        assertRefused("version 2", changed(root -> root.addProperty("version", 2)));
        for (String needed : List.of("texture", "trunnion", "muzzle", "ports", "barrels", "parts", "lights")) {
            assertRefused("no \"" + needed + "\"", changed(root -> root.remove(needed)));
            assertRefused("not a turret", changed(root -> root.add(needed, JsonNull.INSTANCE)));
        }
        assertRefused("not a turret", changed(root -> root.addProperty("texture", "voidcraft:Block/Flak Cannon")));
        assertRefused("no barrels", changed(root -> root.add("barrels", new JsonArray())));
        assertRefused("a barrel has 3 values", changed(root ->
                root.getAsJsonArray("barrels").get(0).getAsJsonArray().add(1)));
        assertRefused("muzzle at 0", changed(root -> root.addProperty("muzzle", 0)));
        assertRefused("no CRADLE", changed(root -> root.getAsJsonObject("parts").remove("cradle")));
        assertRefused("no Part is called hull", changed(root ->
                root.getAsJsonObject("parts").add("hull", new JsonArray())));
        assertRefused("no DISH", changed(root -> root.getAsJsonObject("parts").remove("dish")));
        assertRefused("a DISH with no pivot", changed(root -> root.remove("dish")));
        assertRefused("a face of the house has 20 values", changed(root -> house(root).remove(3)));
        assertRefused("no number", changed(root -> house(root).set(3, new JsonPrimitive("NaN"))));
        assertRefused("levels of detail 0", changed(root -> house(root).set(0, new JsonPrimitive(0))));
        assertRefused("levels of detail 8", changed(root -> house(root).set(0, new JsonPrimitive(8))));
        assertRefused("no area", changed(root -> {
            for (int i = 1; i < 21; i++) {
                house(root).set(i, new JsonPrimitive(0));
            }
        }));
        assertRefused("no Glow is called warp", changed(root -> light(root).addProperty("kind", "warp")));
        assertRefused("a light that starts at 1", changed(root -> light(root).addProperty("step", 1)));
        assertRefused("a light has 15 values", changed(root -> light(root).getAsJsonArray("corners").remove(0)));
    }

    private static JsonArray house(JsonObject root) {
        return root.getAsJsonObject("parts").getAsJsonArray("house").get(0).getAsJsonArray();
    }

    private static JsonObject light(JsonObject root) {
        return root.getAsJsonArray("lights").get(0).getAsJsonObject();
    }

    /** The shipped strategic turret with one thing changed. */
    private static String changed(Consumer<JsonObject> change) throws IOException {
        try (Reader in = file(ComponentGrade.STRATEGIC)) {
            JsonElement root = JsonParser.parseReader(in);
            change.accept(root.getAsJsonObject());
            return root.toString();
        }
    }

    private static FlakTurretMesh read(String json) throws IOException {
        return FlakTurretMesh.read(new StringReader(json));
    }

    private static void assertRefused(String reason, String json) {
        IOException refused = assertThrows(IOException.class, () -> read(json), reason);
        assertTrue(refused.getMessage().contains(reason), refused.getMessage() + " should say " + reason);
    }
}

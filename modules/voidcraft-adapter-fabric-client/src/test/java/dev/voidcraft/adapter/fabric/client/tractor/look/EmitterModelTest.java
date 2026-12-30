package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

/** The baked Graviton as packed (tools/tractor/bake_emitter.py). */
class EmitterModelTest {

    private static EmitterModel graviton() throws IOException {
        try (InputStream stream = EmitterModelTest.class.getResourceAsStream(
                "/assets/voidcraft/tractor/graviton.emitter")) {
            return EmitterModel.read(stream);
        }
    }

    @Test
    void theClosestLookIsTheWholeModelAsItWasMade() throws IOException {
        EmitterModel model = graviton();
        assertEquals(List.of("E_body", "E_core", "E_disk", "E_fore", "E_inner", "E_tip", "E_upper"),
                model.parts().keySet().stream().sorted().toList());
        assertEquals(10228, model.parts().get("E_body")[0].indices().length / 3);
        assertEquals(3832, model.parts().get("E_fore")[0].indices().length / 3);
        assertEquals(10, model.materials().size());
    }

    /**
     * The file is byte for byte what {@code tools/tractor/bake_emitter.py} makes of the approved
     * {@code emitter3d/models/graviton.glb}, whose SHA-256 is
     * 49f6801f6c4b55bb1203412ad690dd61c5070d46bd8a5f5330c48e7507a7d6cf. The model itself is not in this repository.
     */
    @Test
    void itIsTheApprovedModel() throws Exception {
        try (InputStream in = EmitterModelTest.class.getResourceAsStream(
                "/assets/voidcraft/tractor/graviton.emitter")) {
            assertEquals("a73c348f3675b422f5cd5d9abcee7ac3b833e51bfb3195c61286416717f8544f",
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())));
        }
    }

    /** Its light is laid over the picture by itself: only its lamps have to be drawn for that. */
    @Test
    void theLampsAreASmallPartOfIt() throws IOException {
        EmitterModel model = graviton();
        IntPredicate lamp = of -> EmitterMesh.of(model.materials().get(of)).lamp() > 0.0f;
        int all = 0;
        int lamps = 0;
        for (EmitterModel.Mesh[] levels : model.parts().values()) {
            for (EmitterModel.Mesh mesh : levels) {
                int[] few = mesh.only(lamp);
                assertEquals(0, few.length % 3);
                for (int index : few) {
                    assertTrue(lamp.test(mesh.materials()[index]));
                }
                int[] rest = mesh.only(lamp.negate());
                assertEquals(mesh.indices().length, few.length + rest.length, "no triangle is half a lamp");
                all += mesh.indices().length;
                lamps += few.length;
            }
        }
        assertTrue(lamps > 0 && lamps < all / 2, lamps + " of " + all);
    }

    @Test
    void furtherOffItIsLighter() throws IOException {
        for (EmitterModel.Mesh[] levels : graviton().parts().values()) {
            assertEquals(3, levels.length);
            assertTrue(levels[1].indices().length <= levels[0].indices().length);
            assertTrue(levels[2].indices().length <= levels[1].indices().length && levels[2].indices().length > 0);
        }
        assertTrue(graviton().parts().get("E_body")[2].indices().length / 3 < 4000);
    }

    @Test
    void everyCornerIsOnTheEmitterAndFacesSomewhere() throws IOException {
        EmitterModel model = graviton();
        model.parts().forEach((name, levels) -> {
            for (EmitterModel.Mesh mesh : levels) {
                int corners = mesh.places().length / 3;
                for (float place : mesh.places()) {
                    assertTrue(Math.abs(place) <= 1.001f, name + " " + place);
                }
                for (int i = 0; i < corners; i++) {
                    float x = mesh.normals()[i * 3];
                    float y = mesh.normals()[i * 3 + 1];
                    float z = mesh.normals()[i * 3 + 2];
                    assertEquals(1.0, Math.sqrt(x * x + y * y + z * z), 0.03, name + " normal " + i);
                    assertTrue(mesh.materials()[i] >= 0 && mesh.materials()[i] < model.materials().size());
                }
                for (int index : mesh.indices()) {
                    assertTrue(index >= 0 && index < corners, name);
                }
            }
        });
    }

    @Test
    void itsFootStaysInsideTheBlockItStandsOn() throws IOException {
        for (EmitterModel.Mesh[] levels : graviton().parts().values()) {
            for (EmitterModel.Mesh mesh : levels) {
                for (int i = 1; i < mesh.places().length; i += 3) {
                    assertTrue(mesh.places()[i] * 7.0f > -0.9f, "the widest would reach through a one block hull");
                }
            }
        }
    }

    @Test
    void lampsSayWhetherTheyTakeTheColourOfTheMomentAndPaintKeepsItsShade() throws IOException {
        List<EmitterModel.Material> materials = graviton().materials();
        EmitterMesh paint = EmitterMesh.of(materials.get(0));
        assertEquals(0.0f, paint.lamp());
        assertEquals(0.0185f, paint.red() * paint.red(), 1e-4f);
        assertEquals(0.0f, paint.fourth());
        EmitterMesh field = EmitterMesh.of(materials.get(3));
        assertEquals(5.0f, field.lamp(), 1e-4f);
        assertEquals(1.0f, field.fourth());
        EmitterMesh warning = EmitterMesh.of(materials.get(4));
        assertEquals(4.0f, warning.lamp(), 1e-4f);
        assertEquals(0.0f, warning.fourth());
        assertEquals(0.55f, warning.green(), 1e-4f);
    }

    @Test
    void aFileThatIsNotOneIsRefused() {
        assertThrows(IOException.class, () -> EmitterModel.read(new ByteArrayInputStream(new byte[] {1, 2, 3, 4, 5})));
        assertThrows(IOException.class, () -> EmitterModel.read(new ByteArrayInputStream(new byte[0])));
    }
}

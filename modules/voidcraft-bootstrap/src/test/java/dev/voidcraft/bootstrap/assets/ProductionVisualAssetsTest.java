package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #139: production textures stay on the 16x16 atlas budget, materials are not flat
 * placeholders, and the shapes a cube cannot carry are real models.
 */
class ProductionVisualAssetsTest {

    @Test
    @DisplayName("hull plating is a panel, not a flat placeholder, and stays 16 by 16")
    void hullPlatingIsAProductionTexture() throws IOException {
        BufferedImage image = texture("hull_plating");
        assertTrue(image.getWidth() == 16 && image.getHeight() == 16);
        assertTrue(distinctColours(image) >= 6, "distinct colours " + distinctColours(image));
    }

    @Test
    @DisplayName("power reads amber and coolant reads cyan")
    void powerAndCoolantAreDistinctMaterials() throws IOException {
        assertTrue(hasPixel(texture("power_conduit"), (r, g, b) -> r > 180 && g > 100 && g < 210 && b < 90),
                "power conduit has no amber");
        assertTrue(hasPixel(texture("coolant_conduit"), (r, g, b) -> b > 150 && g > 120 && r < 120),
                "coolant conduit has no cyan");
        assertTrue(hasPixel(texture("life_support_unit"), (r, g, b) -> b > 150 && g > 120 && r < 120),
                "life support has no cyan");
        assertTrue(hasPixel(texture("atmosphere_vent"), (r, g, b) -> b > 150 && g > 120 && r < 120),
                "atmosphere vent has no cyan");
    }

    @Test
    @DisplayName("grate, catwalk, rib, pipes, nozzles, and consoles are element models")
    void cubesThatFailAreModels() throws IOException {
        for (String model : new String[] {
                "grate", "catwalk", "structural_rib", "power_conduit", "coolant_conduit",
                "thruster", "main_engine", "lift_engine", "helm_console"}) {
            String json = resource("models/block/" + model + ".json");
            // Not a plain cube: vanilla elements, or (since #460's bridge monitors, exported by Issue #424's
            // Blockbench pipeline) a Voidcraft mesh, whose parent names vanilla's block model with its namespace.
            assertTrue(json.contains("\"elements\"") || json.contains("\"voidcraft_mesh_v1\""), model);
            assertTrue(json.contains("\"parent\": \"block/block\"")
                    || json.contains("\"parent\": \"minecraft:block/block\""), model);
        }
        JsonObject grate = JsonParser.parseString(resource("models/block/grate.json")).getAsJsonObject();
        for (JsonElement element : grate.getAsJsonArray("elements")) {
            int fromY = element.getAsJsonObject().getAsJsonArray("from").get(1).getAsInt();
            int toY = element.getAsJsonObject().getAsJsonArray("to").get(1).getAsInt();
            assertTrue(toY - fromY < 16, "grate element fills the block vertically");
        }
        String console = resource("models/block/helm_console.json");
        // The interim element console (Issue #139) has its own top face; #460's exported mesh carries one texture.
        assertTrue(console.contains("\"#top\"") || console.contains("\"voidcraft:block/helm_console\""),
                "console top texture is unused");
        String life = resource("models/block/life_support_unit.json");
        assertTrue(life.contains("life_support_unit"), life);
        assertTrue(!life.contains("power_conduit"), life);
        String vent = resource("models/block/atmosphere_vent.json");
        assertTrue(vent.contains("atmosphere_vent"), vent);
        assertTrue(!vent.contains("power_conduit"), vent);
    }

    @Test
    @DisplayName("reactor heat and conduit load each have a blockstate the model can resolve")
    void stateDrivenBlockstatesResolve() throws IOException {
        assertResolves("blockstates/reactor_core.json", "heat=0", "heat=1", "heat=3");
        assertResolves("blockstates/reactor_core_light.json", "heat=0", "heat=1", "heat=3");
        assertResolves("blockstates/power_conduit.json", "load=0", "load=1", "load=2", "load=3");
    }

    private static void assertResolves(String blockstate, String... keys) throws IOException {
        JsonObject variants = JsonParser.parseString(resource(blockstate))
                .getAsJsonObject().getAsJsonObject("variants");
        for (String key : keys) {
            JsonElement variant = variants.get(key);
            if (variant == null) {
                fail(blockstate + " has no " + key);
            }
            String model = variant.getAsJsonObject().get("model").getAsString();
            String path = "models/" + model.substring("voidcraft:".length()) + ".json";
            assertTrue(ProductionVisualAssetsTest.class.getClassLoader().getResource("assets/voidcraft/" + path)
                    != null, path);
        }
    }

    private static BufferedImage texture(String name) throws IOException {
        try (InputStream in = ProductionVisualAssetsTest.class.getClassLoader()
                .getResourceAsStream("assets/voidcraft/textures/block/" + name + ".png")) {
            if (in == null) {
                fail("missing texture " + name);
            }
            return ImageIO.read(in);
        }
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = ProductionVisualAssetsTest.class.getClassLoader()
                .getResourceAsStream("assets/voidcraft/" + path)) {
            if (in == null) {
                fail("missing " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int distinctColours(BufferedImage image) {
        Set<Integer> colours = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                colours.add(image.getRGB(x, y));
            }
        }
        return colours.size();
    }

    private static boolean hasPixel(BufferedImage image, Rgb test) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                if (test.matches((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF)) {
                    return true;
                }
            }
        }
        return false;
    }

    @FunctionalInterface
    private interface Rgb {
        boolean matches(int red, int green, int blue);
    }
}

package dev.voidcraft.adapter.fabric.client.gamepad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The pictures and shaders of the controller's interface, as the code that draws them counts on them. */
class PadArtResourcesTest {

    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Map<String, Integer> SIZES = Map.of("float", 1, "vec2", 2, "vec3", 3, "vec4", 4, "mat4", 16);

    private static InputStream open(String path) {
        InputStream stream = PadArtResourcesTest.class.getResourceAsStream(path);
        assertNotNull(stream, path + " must be packed into the client resources");
        return stream;
    }

    @Test
    @DisplayName("nothing moves for who wants less motion, and no shader takes a power of what may be negative")
    void stillAndSafe() throws IOException {
        assertEquals(0, PadArt.time(true));
        for (PadShaders.Part part : PadShaders.Part.values()) {
            String source = read("/assets/voidcraft/shaders/core/" + part.file + ".fsh");
            assertFalse(Pattern.compile("pow\\([^;]*, 2\\.0\\)").matcher(source).find(), part.file);
        }
    }

    private static String read(String path) throws IOException {
        try (InputStream stream = open(path)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @ParameterizedTest
    @EnumSource(PadShaders.Part.class)
    @DisplayName("every uniform a shader reads is in its JSON with its size, and nothing else is")
    void uniforms(PadShaders.Part part) throws IOException {
        String core = "/assets/voidcraft/shaders/core/";
        JsonObject json = JsonParser.parseString(read(core + part.file + ".json")).getAsJsonObject();
        assertEquals("voidcraft:" + part.file, json.get("fragment").getAsString());
        assertEquals("voidcraft:pad_ui", json.get("vertex").getAsString());
        Map<String, Integer> wanted = new TreeMap<>();
        for (String source : List.of(read(core + "pad_ui.vsh"), read(core + part.file + ".fsh"))) {
            assertTrue(source.startsWith("#version 150"));
            Matcher each = UNIFORM.matcher(source);
            while (each.find()) {
                wanted.put(each.group(2), SIZES.get(each.group(1)));
            }
        }
        Map<String, Integer> listed = new TreeMap<>();
        for (JsonElement each : json.getAsJsonArray("uniforms")) {
            JsonObject uniform = each.getAsJsonObject();
            assertEquals(uniform.get("count").getAsInt(), uniform.getAsJsonArray("values").size());
            listed.put(uniform.get("name").getAsString(), uniform.get("count").getAsInt());
        }
        assertEquals(wanted, listed, part.file);
    }

    @Test
    @DisplayName("every way the ship lab shows a hull has its words")
    void labWords() throws IOException {
        JsonObject words = JsonParser.parseString(read("/assets/voidcraft/lang/en_us.json")).getAsJsonObject();
        for (TransporterHoloMode mode : TransporterHoloMode.values()) {
            String key = "voidcraft.pad.lab." + mode.name().toLowerCase(Locale.ROOT);
            assertTrue(words.has(key), key);
        }
    }

    @Test
    @DisplayName("a button's picture is known from a letter, for the consoles that draw their own letters")
    void pictures() {
        assertTrue(Gamepad.picture(Gamepad.cap(Action.ACCEPT).charAt(0)));
        assertTrue(Gamepad.picture((char) (Gamepad.GLYPHS + Layout.values().length * Gamepad.GLYPH_ROW - 1)));
        assertFalse(Gamepad.picture((char) (Gamepad.GLYPHS + Layout.values().length * Gamepad.GLYPH_ROW)));
        assertFalse(Gamepad.picture('?'));
    }

    @Test
    @DisplayName("the font has one picture for every button of every layout, where the code looks for it")
    void glyphs() throws IOException {
        JsonObject font = JsonParser.parseString(read("/assets/minecraft/font/default.json")).getAsJsonObject()
                .getAsJsonArray("providers").get(0).getAsJsonObject();
        var rows = font.getAsJsonArray("chars");
        assertEquals(Layout.values().length, rows.size());
        int next = Gamepad.GLYPHS;
        for (JsonElement row : rows) {
            assertEquals(Gamepad.GLYPH_ROW, row.getAsString().length());
            for (char each : row.getAsString().toCharArray()) {
                assertEquals(next++, each);
            }
        }
        var picture = ImageIO.read(open("/assets/voidcraft/textures/font/pad.png"));
        assertEquals(Gamepad.GLYPH_ROW * 20, picture.getWidth());
        assertEquals(Layout.values().length * 20, picture.getHeight());
    }

    @Test
    @DisplayName("every icon has its place on the sheet, and none of them is empty")
    void icons() throws IOException {
        var sheet = ImageIO.read(open("/assets/voidcraft/textures/gui/pad/icons.png"));
        int cell = sheet.getWidth() / PadIcon.ACROSS;
        assertEquals(cell * PadIcon.ROWS, sheet.getHeight());
        for (PadIcon icon : PadIcon.values()) {
            int solid = 0;
            for (int y = 0; y < cell; y++) {
                for (int x = 0; x < cell; x++) {
                    int pixel = sheet.getRGB(icon.ordinal() % PadIcon.ACROSS * cell + x,
                            icon.ordinal() / PadIcon.ACROSS * cell + y);
                    solid += pixel >>> 24 > 128 ? 1 : 0;
                }
            }
            assertTrue(solid > 150, icon + " is empty");
        }
    }

    @Test
    @DisplayName("a filmed controller holds each line for its own time")
    void film() {
        var lines = PadFilm.parse(List.of("100 0x1 0 -1", "", "50 0 0 0 .5"));
        assertEquals(2, lines.size());
        assertEquals(100_000_000L, lines.get(0).until());
        assertEquals(150_000_000L, lines.get(1).until());
        assertEquals(1, lines.get(0).buttons());
        assertEquals(-1, lines.get(0).axes()[1]);
        assertEquals(.5, lines.get(1).axes()[2]);
    }
}

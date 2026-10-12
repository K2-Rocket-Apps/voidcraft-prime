package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.orientation.OrientationLayout;
import dev.voidcraft.client.orientation.Rose;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The orientation dialog's English copy fits the rose: each side's two lines fit its key, the
 * titles and hints fit their rows, and the longest sentence wraps inside the band under the rose.
 */
class OrientationLabelFitTest {

    private static final VanillaFontWidths FONT = VanillaFontWidths.load();
    private static final JsonObject LANG = lang();
    private static final int LINE = 9;

    @Test
    @DisplayName("every side's name fits the key that sits on that side of the block")
    void sideNamesFitTheirKeys() {
        OrientationLayout layout = OrientationLayout.of(EnumSet.allOf(Rose.class));
        for (boolean onShip : List.of(true, false)) {
            for (Rose side : Rose.values()) {
                Rect key = layout.key(side).orElseThrow();
                String[] lines = OrientationLayout.cardLines(text(sideKey(side, onShip)));
                assertTrue(fits(lines[0], key.width()), lines[0] + " on " + side);
                assertTrue(lines[1].isEmpty() || fits(lines[1], key.width()), lines[1] + " on " + side);
            }
        }
    }

    @Test
    @DisplayName("the title, the hint, Close and the axes line each fit their row")
    void chromeFits() {
        OrientationLayout layout = OrientationLayout.of(EnumSet.allOf(Rose.class));
        assertTrue(FONT.width(text("screen.voidcraft.orientation.title")) <= layout.title().width());
        assertTrue(FONT.width(text("screen.voidcraft.orientation.place.title")) <= layout.title().width());
        assertTrue(FONT.width(text("voidcraft.orientation.place.hint")) <= layout.subtitle().width());
        assertTrue(FONT.width(text("voidcraft.orientation.turn.hint")) <= layout.subtitle().width());
        assertTrue(fits(text("voidcraft.orientation.close"), layout.close().width()));
        assertTrue(fits(text("voidcraft.orientation.cancel"), layout.close().width()));
        assertTrue(FONT.width(text("voidcraft.orientation.ship_axes")) <= layout.footer().width());
        assertTrue(FONT.width(text("voidcraft.orientation.world_axes")) <= layout.footer().width());
    }

    @Test
    @DisplayName("the longest facing sentence wraps inside the band under the rose")
    void meaningWraps() {
        OrientationLayout layout = OrientationLayout.of(EnumSet.allOf(Rose.class));
        String pattern = text("voidcraft.orientation.meaning.exhaust");
        String sentence = pattern
                .replace("%1$s", text("voidcraft.orientation.side.starboard"))
                .replace("%2$s", text("voidcraft.orientation.side.port"));
        int lines = wrappedLines(sentence, layout.meaning().width());
        assertTrue(lines * LINE <= layout.meaning().height(),
                sentence + " needs " + lines + " lines");
    }

    private static boolean fits(String label, int width) {
        return FONT.width(label) <= width - 2 * OrientationLayout.LABEL_PAD;
    }

    private static int wrappedLines(String text, int width) {
        int lines = 1;
        int used = 0;
        for (String word : text.split(" ")) {
            int wordWidth = FONT.width(word);
            assertTrue(wordWidth <= width, word + " is wider than the sentence");
            int gap = used == 0 ? 0 : FONT.width(" ");
            if (used + gap + wordWidth > width) {
                lines++;
                used = wordWidth;
            } else {
                used += gap + wordWidth;
            }
        }
        return lines;
    }

    /** The lang suffix {@link dev.voidcraft.adapter.fabric.orientation.OrientationChoices} uses. */
    private static String sideKey(Rose side, boolean onShip) {
        if (!onShip) {
            return switch (side) {
                case SOUTH -> "voidcraft.orientation.side.south";
                case NORTH -> "voidcraft.orientation.side.north";
                case EAST -> "voidcraft.orientation.side.east";
                case WEST -> "voidcraft.orientation.side.west";
                case UP -> "voidcraft.orientation.side.up";
                case DOWN -> "voidcraft.orientation.side.down";
            };
        }
        return switch (side) {
            case SOUTH -> "voidcraft.orientation.side.bow";
            case NORTH -> "voidcraft.orientation.side.stern";
            case EAST -> "voidcraft.orientation.side.port";
            case WEST -> "voidcraft.orientation.side.starboard";
            case UP -> "voidcraft.orientation.side.dorsal";
            case DOWN -> "voidcraft.orientation.side.ventral";
        };
    }

    private static String text(String key) {
        assertTrue(LANG.has(key), "no English string for " + key);
        return LANG.get(key).getAsString();
    }

    private static JsonObject lang() {
        try (InputStream stream = OrientationLabelFitTest.class.getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json")) {
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException unreadable) {
            throw new AssertionError("the English language file is not readable", unreadable);
        }
    }
}

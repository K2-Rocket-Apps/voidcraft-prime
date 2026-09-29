package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.schematic.ShieldCardLayout;
import dev.voidcraft.client.schematic.StageFooter;
import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Master Systems Display's words measured in the font the game ships, at every GUI size the layout
 * sweep covers: the hull's status note and the controls hint — which the owner's screenshot of the Cosco
 * showed printed over each other — the cutaway's deck line, and the shield plan's dorsal and ventral
 * labels, which met in the middle of a small plan.
 */
class CaptainConsoleTextAuditTest {

    private static final VanillaFontWidths FONT = VanillaFontWidths.load();
    private static final JsonObject LANG = lang();

    @Test
    @DisplayName("the note, the deck line and the hint never overlap, and never leave the stage")
    void footerWordsNeverOverlap() {
        String hint = text("voidcraft.systems.hint");
        String[] notes = {"", text("voidcraft.systems.hull_scanning"), text("voidcraft.systems.hull_coarse", "2"),
            text("voidcraft.systems.hull_too_large")};
        String deck = text("voidcraft.systems.cutaway", "12", "28");
        int checked = 0;
        for (int width = 200; width <= 1_920; width += width < 700 ? 7 : 41) {
            for (int height = 150; height <= 1_080; height += height < 400 ? 7 : 37) {
                Rect stage = SystemsDisplayLayout.of(width, height).stage();
                for (String note : notes) {
                    for (String cut : new String[] {"", deck}) {
                        for (String shown : new String[] {"", hint}) {
                            StageFooter footer = StageFooter.place(stage, FONT.width(note), FONT.width(cut),
                                    FONT.width(shown));
                            List<StageFooter.Line> lines = footer.lines();
                            for (int i = 0; i < lines.size(); i++) {
                                StageFooter.Line line = lines.get(i);
                                String at = width + "x" + height + " " + line;
                                assertTrue(line.x() >= stage.x() && line.right() <= stage.right(), at);
                                for (int j = i + 1; j < lines.size(); j++) {
                                    assertFalse(line.overlaps(lines.get(j)), at + " over " + lines.get(j));
                                }
                            }
                            checked++;
                        }
                    }
                }
            }
        }
        assertTrue(checked > 10_000, "audited " + checked + " footers");
    }

    @Test
    @DisplayName("the old single line: at 640x360 the scanning note and the hint did collide, and no longer do")
    void theOwnersCase() {
        Rect stage = SystemsDisplayLayout.of(640, 360).stage();
        int note = FONT.width(text("voidcraft.systems.hull_coarse", "2"));
        int hint = FONT.width(text("voidcraft.systems.hint"));
        // Drawn the old way, both on the stage's last row: the note from the left, the hint from the right.
        boolean collided = stage.x() + 4 + note > stage.right() - 4 - hint;
        assertTrue(collided, "the case the owner photographed: " + note + " + " + hint + " > " + stage.width());
        StageFooter footer = StageFooter.place(stage, note, 0, hint);
        StageFooter.Line placedNote = footer.line(StageFooter.Slot.NOTE).orElseThrow();
        footer.line(StageFooter.Slot.HINT).ifPresent(placedHint -> assertFalse(placedNote.overlaps(placedHint)));
    }

    @Test
    @DisplayName("the shield plan's dorsal and ventral labels never overlap on any card")
    void rosetteLabelsNeverOverlap() {
        int dorsal = FONT.width(text("voidcraft.systems.rosette.dorsal", "100"));
        int ventral = FONT.width(text("voidcraft.systems.rosette.ventral", "100"));
        for (int width = 200; width <= 1_920; width += 13) {
            SystemsDisplayLayout layout = SystemsDisplayLayout.of(width, 400);
            if (layout.card().isEmpty()) {
                continue;
            }
            Rect card = layout.card().get();
            int left = card.x() + 6;
            int inner = card.width() - 12;
            ShieldCardLayout.Labels labels = ShieldCardLayout.labels(left, inner, dorsal, ventral);
            if (labels.ventralRow() == 0) {
                assertTrue(labels.dorsalX() + dorsal + ShieldCardLayout.LABEL_GAP <= labels.ventralX(),
                        width + ": dorsal runs into ventral");
            }
            assertTrue(labels.ventralX() + ventral <= left + inner, width + ": ventral leaves the card");
        }
    }

    private static String text(String key, String... arguments) {
        assertTrue(LANG.has(key), key + " is in en_us.json");
        String format = LANG.get(key).getAsString();
        return arguments.length == 0 ? format : String.format(format, (Object[]) arguments);
    }

    private static JsonObject lang() {
        try (InputStream stream = CaptainConsoleTextAuditTest.class.getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}

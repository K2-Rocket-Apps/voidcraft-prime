package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.bridge.TacticalTractorButtons;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TacticalTractorPresentation;
import dev.voidcraft.client.tactical.TacticalTractorView;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #276 (tractor T4): the Tractor page's layout audit. Every key lies inside the region the page
 * covers, no key overlaps another or any key that stays live beside the page, every key's label is drawn
 * whole in Minecraft's own font, and at the widest a hull can report — two emitters with the longest words,
 * a long fault, a full "+N more" — no text is cut short, leaves its place, overlaps other text or lies under
 * a key. Each key sends the id {@link TacticalTractorButtons} pins for its own block and kind.
 */
class TacticalTractorPanelTest {

    private static final int LEFT = 40;
    private static final int TOP = 20;
    private static final JsonObject LANG = lang();
    private static final VanillaFontWidths FONT = VanillaFontWidths.load();

    /** Everything the page drew, measured in Minecraft's own font. */
    private static final class Recorder implements TacticalConsolePanel.Surface {

        final List<Drawn> lines = new ArrayList<>();
        final List<String> clipped = new ArrayList<>();

        @Override
        public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
        }

        @Override
        public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
            lines.add(new Drawn(resolve(text), x, y, width(text)));
        }

        @Override
        public int width(Component text) {
            return FONT.width(resolve(text));
        }

        @Override
        public Component clip(Component text, int maxWidth) {
            String resolved = resolve(text);
            if (FONT.width(resolved) <= maxWidth) {
                return text;
            }
            clipped.add(resolved);
            String cut = resolved;
            while (!cut.isEmpty() && FONT.width(cut + "...") > maxWidth) {
                cut = cut.substring(0, cut.length() - 1);
            }
            return Component.literal(cut + "...");
        }

        @Override
        public int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config) {
            throw new AssertionError("the Tractor page draws no lock row");
        }
    }

    private record Drawn(String text, int x, int y, int width) {
    }

    // -------------------------------------------------------------------------------- slots

    /** The keys that stay live beside the page: the title row, the designation row, the command bar. */
    private static List<TacticalConsolePanel.Slot> besideKeys() {
        return List.of(TacticalConsolePanel.fireSlot(), TacticalConsolePanel.launchSlot(),
                TacticalConsolePanel.weaponCycleSlot(), TacticalConsolePanel.fireAllSlot(),
                TacticalConsolePanel.launcherCycleSlot(), TacticalConsolePanel.pointDefenseSlot(0),
                TacticalConsolePanel.pointDefenseSlot(1), TacticalConsolePanel.pointDefenseSlot(2),
                TacticalConsolePanel.designateSlot(), TacticalConsolePanel.releaseSlot(),
                TacticalConsolePanel.plotSlot(), TacticalConsolePanel.viewSlot(),
                TacticalConsolePanel.shieldColourSlot());
    }

    private record Key(TacticalConsolePanel.Slot slot, int height) {
        boolean overlaps(Key other) {
            return slot.x() < other.slot.x() + other.slot.width() && other.slot.x() < slot.x() + slot.width()
                    && slot.y() < other.slot.y() + other.height && other.slot.y() < slot.y() + height;
        }

        boolean under(Drawn line) {
            return line.x() < LEFT + slot.x() + slot.width() && LEFT + slot.x() < line.x() + line.width()
                    && line.y() < TOP + slot.y() + height && TOP + slot.y() < line.y() + 8;
        }
    }

    private static List<Key> pageKeys() {
        List<Key> keys = new ArrayList<>();
        for (int emitter = 0; emitter < TacticalTractorPanel.EMITTERS; emitter++) {
            for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
                keys.add(new Key(TacticalTractorPanel.keySlot(emitter, kind), TacticalTractorPanel.KEY_HEIGHT));
            }
        }
        return keys;
    }

    @Test
    @DisplayName("every Tractor key lies inside the region the page covers, and none overlaps another or a live key")
    void keysFitTheRegionAndDoNotOverlap() {
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        List<Key> keys = pageKeys();
        for (Key key : keys) {
            assertTrue(key.slot().x() >= region.x()
                    && key.slot().x() + key.slot().width() <= region.x() + region.width(),
                    key + " leaves the page's width");
            assertTrue(key.slot().y() >= region.y() && key.slot().y() + key.height() <= region.y() + region.height(),
                    key + " leaves the page's height");
        }
        List<Key> all = new ArrayList<>(keys);
        besideKeys().forEach(slot -> all.add(new Key(slot, TacticalConsolePanel.BUTTON_HEIGHT)));
        for (int a = 0; a < all.size(); a++) {
            for (int b = a + 1; b < all.size(); b++) {
                assertFalse(all.get(a).overlaps(all.get(b)), all.get(a) + " overlaps " + all.get(b));
            }
        }
        assertTrue(TOP + TacticalTractorPanel.MORE_Y + 8 <= TOP + region.y() + region.height(),
                "the +N more line is inside the page");
    }

    @Test
    @DisplayName("Operations' master row lies inside the page, under the emitters and Next Emitters, its labels whole")
    void theMasterRowFits() {
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        List<Key> all = new ArrayList<>(pageKeys());
        // Operations' Next Emitters key, right-aligned on the page line (OperationsConsoleScreen).
        all.add(new Key(new TacticalConsolePanel.Slot(region.x() + region.width() - 104,
                TacticalTractorPanel.MORE_Y - 2, 104), TacticalConsolePanel.BUTTON_HEIGHT));
        int firstMaster = all.size();
        List<String> misfits = new ArrayList<>();
        for (int index = 0; index < TacticalTractorPanel.MASTER_KEYS; index++) {
            TacticalConsolePanel.Slot slot = TacticalTractorPanel.masterKeySlot(index);
            assertTrue(slot.x() >= region.x() && slot.x() + slot.width() <= region.x() + region.width(),
                    "master key " + index + " leaves the page's width");
            assertTrue(slot.y() >= region.y()
                    && slot.y() + TacticalTractorPanel.KEY_HEIGHT <= region.y() + region.height(),
                    "master key " + index + " leaves the page's height");
            all.add(new Key(slot, TacticalTractorPanel.KEY_HEIGHT));
            String mode = dev.voidcraft.adapter.fabric.bridge.OperationsMasterButtons.MODES[index].name()
                    .toLowerCase(java.util.Locale.ROOT);
            String text = resolve(Component.translatable("voidcraft.operations.all." + mode));
            if (!FONT.fits(text, slot.width())) {
                misfits.add("'" + text + "' is " + FONT.width(text) + " px in a " + slot.width() + " px key");
            }
            resolve(Component.translatable("voidcraft.operations.all." + mode + ".tooltip"));
        }
        for (int a = firstMaster; a < all.size(); a++) {
            for (int b = 0; b < all.size(); b++) {
                assertTrue(a == b || !all.get(a).overlaps(all.get(b)), all.get(a) + " overlaps " + all.get(b));
            }
        }
        assertTrue(misfits.isEmpty(), "master labels that would scroll inside their keys: " + misfits);
        String label = resolve(Component.translatable("voidcraft.operations.all.label"));
        assertTrue(FONT.fits(label, TacticalTractorPanel.MASTER_KEY_X - 4),
                "the master row's label is " + FONT.width(label) + " px before its first key");
    }

    @Test
    @DisplayName("every Tractor key's label is drawn whole in Minecraft's own font, never scrolled")
    void labelsFitTheirKeys() {
        List<String> misfits = new ArrayList<>();
        for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
            String text = resolve(Component.translatable(TacticalTractorControls.labelKey(kind)));
            TacticalConsolePanel.Slot slot = TacticalTractorPanel.keySlot(0, kind);
            if (!FONT.fits(text, slot.width())) {
                misfits.add("'" + text + "' is " + FONT.width(text) + " px in a " + slot.width() + " px key");
            }
        }
        assertTrue(misfits.isEmpty(), "labels that would scroll inside their keys: " + misfits);
    }

    @Test
    @DisplayName("each key sends the pinned id for its own block and kind")
    void eachKeySendsItsOwnId() {
        List<Integer> ids = new ArrayList<>();
        for (int slot = 1; slot <= TacticalTractorPanel.EMITTERS; slot++) {
            for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
                int id = TacticalTractorControls.idOf(slot, kind);
                TacticalTractorButtons.Pressed pressed = TacticalTractorButtons.keyOf(id).orElseThrow();
                assertEquals(slot, pressed.slot());
                assertEquals(kind.name(), pressed.key().name(), "the page's key kind is the server's key");
                ids.add(id);
            }
        }
        assertEquals(ids.size(), ids.stream().distinct().count());
        assertEquals(TacticalTractorButtons.Key.values().length, TacticalTractorView.KeyKind.values().length);
    }

    @Test
    @DisplayName("at the widest a hull reports, nothing is cut short, leaves the page, overlaps or lies under a key")
    void theWidestPageFits() {
        for (AccessibilityConfig config : List.of(AccessibilityConfig.defaults(),
                new AccessibilityConfig(false, false, false, 1.0, true, false))) {
            Recorder recorder = new Recorder();
            TacticalTractorPanel.render(recorder, LEFT, TOP, widest(), config);
            assertTrue(recorder.clipped.isEmpty(), "cut short: " + recorder.clipped);
            TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
            for (Drawn line : recorder.lines) {
                assertTrue(line.x() >= LEFT + region.x()
                        && line.x() + line.width() <= LEFT + region.x() + region.width(), line + " leaves the page");
                assertTrue(line.y() >= TOP + region.y() && line.y() + 8 <= TOP + region.y() + region.height(),
                        line + " leaves the page");
                for (Key key : pageKeys()) {
                    assertFalse(key.under(line), line + " is under " + key);
                }
            }
            assertNoOverlap(recorder.lines);
            assertTrue(recorder.lines.stream().anyMatch(line -> line.text().startsWith("+255 more")
                    && line.text().contains("255 of them holding")),
                    "the omitted emitters are counted, and so are those holding a hull");
        }
    }

    @Test
    @DisplayName("a hull with no emitter, or no report yet, says so in the page's own place")
    void emptyPagesFit() {
        TargetStatus nothing = new TargetStatus(TargetStatus.Source.PICTURE, Optional.empty(), false,
                Optional.empty(), Optional.empty(), 0, 0, OptionalDouble.empty(), Optional.empty(),
                OptionalDouble.empty(), 0, Optional.empty(), OptionalDouble.empty());
        for (TacticalTractorView view : List.of(
                TacticalTractorPresentation.viewOf(Optional.empty(), nothing),
                TacticalTractorPresentation.viewOf(Optional.of(TacticalReadinessProjection.unarmed()), nothing))) {
            Recorder recorder = new Recorder();
            TacticalTractorPanel.render(recorder, LEFT, TOP, view, AccessibilityConfig.defaults());
            assertTrue(recorder.clipped.isEmpty(), "cut short: " + recorder.clipped);
            assertNoOverlap(recorder.lines);
        }
    }

    private static void assertNoOverlap(List<Drawn> lines) {
        for (int a = 0; a < lines.size(); a++) {
            for (int b = a + 1; b < lines.size(); b++) {
                Drawn one = lines.get(a);
                Drawn two = lines.get(b);
                boolean overlap = one.x() < two.x() + two.width() && two.x() < one.x() + one.width()
                        && one.y() < two.y() + 8 && two.y() < one.y() + 8;
                assertFalse(overlap, one + " overlaps " + two);
            }
        }
    }

    // ------------------------------------------------------------------------------ fixtures

    /**
     * Two emitters with the longest words each column can hold, a full omitted count every one of which holds
     * a hull, a designated target.
     */
    private static TacticalTractorView widest() {
        TractorFaultCode longest = TractorFaultCode.values()[0];
        for (TractorFaultCode fault : TractorFaultCode.values()) {
            String words = resolve(Component.translatable("voidcraft.tactical.tractor.fault."
                    + fault.name().toLowerCase(java.util.Locale.ROOT)));
            String best = resolve(Component.translatable("voidcraft.tactical.tractor.fault."
                    + longest.name().toLowerCase(java.util.Locale.ROOT)));
            if (FONT.width(words) > FONT.width(best)) {
                longest = fault;
            }
        }
        TractorEmitterReadiness pushing = new TractorEmitterReadiness(1, ComponentGrade.CAPITAL, true, false,
                Optional.of(TractorMode.PUSH), 1000, PowerFeed.UNFED, ThermalAlarmLevel.DAMAGING,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(99_999L)), 255, 1000,
                Optional.of(longest));
        TractorEmitterReadiness overheated = new TractorEmitterReadiness(2, ComponentGrade.CAPITAL, true, false,
                Optional.empty(), 100, PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, FireTargetRelation.NONE,
                Optional.empty(), 0, 0, Optional.of(longest));
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed()
                .withTractors(List.of(pushing, overheated), TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS,
                        TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS);
        TargetStatus target = new TargetStatus(TargetStatus.Source.PICTURE, Optional.of(new ContactToken(99_999L)),
                true, Optional.empty(), Optional.empty(), 9, 56, OptionalDouble.empty(), Optional.empty(),
                OptionalDouble.empty(), 0, Optional.empty(), OptionalDouble.empty());
        return TacticalTractorPresentation.viewOf(Optional.of(report), target);
    }

    // ------------------------------------------------------------------------------ strings

    private static JsonObject lang() {
        try (InputStream stream = TacticalTractorPanelTest.class.getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException unreadable) {
            throw new AssertionError(unreadable);
        }
    }

    /** The English a component reads as, with its arguments substituted. */
    private static String resolve(Component component) {
        StringBuilder out = new StringBuilder();
        if (component.getContents() instanceof TranslatableContents translatable) {
            assertTrue(LANG.has(translatable.getKey()), "no English string for " + translatable.getKey());
            String pattern = LANG.get(translatable.getKey()).getAsString();
            Object[] args = translatable.getArgs();
            int next = 0;
            for (int index = 0; index < pattern.length(); index++) {
                char c = pattern.charAt(index);
                if (c == '%' && index + 1 < pattern.length()) {
                    char kind = pattern.charAt(index + 1);
                    if (kind == 's' && next < args.length) {
                        Object arg = args[next++];
                        out.append(arg instanceof Component nested ? resolve(nested) : String.valueOf(arg));
                        index++;
                        continue;
                    }
                    if (kind == '%') {
                        out.append('%');
                        index++;
                        continue;
                    }
                }
                out.append(c);
            }
        } else {
            out.append(component.getContents().toString().replaceAll("^literal\\{(.*)}$", "$1"));
        }
        for (Component sibling : component.getSiblings()) {
            out.append(resolve(sibling));
        }
        return out.toString();
    }
}

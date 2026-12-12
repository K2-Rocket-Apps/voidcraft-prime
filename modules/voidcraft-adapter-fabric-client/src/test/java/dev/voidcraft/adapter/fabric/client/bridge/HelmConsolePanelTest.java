package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.helm.HelmConsolePresentation;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.HelmNavReadings;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #283's layout audit of the Helm console, measured in Minecraft's own font
 * ({@link VanillaFontWidths}) and the shipped English strings: every reading fits its column whole in
 * every representative state, no two lines of text overlap, no bar touches text, no key overlaps
 * another key, a tab, a line of text or the panel's edge, and every key's label is drawn whole —
 * on both pages. The owner's report that the Assists line was drawn over the achieved-thrust bar is
 * {@link #barsSitBesideTheirLabelsAndTouchNoText}.
 */
class HelmConsolePanelTest {

    private static final AccessibilityConfig DEFAULT_ACCESSIBILITY =
            new AccessibilityConfig(false, false, false, 1.0, false, false);
    private static final AccessibilityConfig COLOUR_SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);

    private static final int LEFT = 40;
    private static final int TOP = 60;
    /** The default font's glyph height: what a line of text covers below its origin. */
    private static final int LINE_HEIGHT = 8;
    private static final VanillaFontWidths FONT = VanillaFontWidths.load();
    private static final JsonObject LANG = lang();

    // ------------------------------------------------------------------------------ drawing

    @Test
    @DisplayName("an absent view draws only the panel, the heading, and the no-signal line")
    void absentViewDrawsOnlyNoSignal() {
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            Recorder surface = render(HelmConsoleView.absent(), page, DEFAULT_ACCESSIBILITY);
            assertEquals(1, surface.panels.size());
            assertEquals(2, surface.lines.size(), "heading plus one no-signal line, nothing else");
            assertEquals(0, surface.rects.size(), "no bar is drawn with nothing to show");
        }
    }

    @Test
    @DisplayName("a present view draws the heading and all eighteen readings on their rows, on either page")
    void presentViewDrawsEveryReading() {
        List<Integer> rows = HelmConsolePanel.readingRows();
        assertEquals(18, rows.size());
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            Recorder surface = render(engaged(), page, DEFAULT_ACCESSIBILITY);
            List<Drawn> readings = surface.lines.stream()
                    .filter(line -> line.x() == LEFT + HelmConsolePanel.LEFT_X).toList();
            assertEquals(19, readings.size(), "heading plus eighteen readings: " + readings);
            for (int row = 0; row < rows.size(); row++) {
                assertEquals(TOP + rows.get(row), readings.get(row + 1).y(), "row " + row + ": " + readings);
            }
            assertEquals(5, bars(surface).size(),
                    "the throttle and achieved-thrust bars, a track and a fill each, and the throttle slider's thumb");
            assertEquals(page == HelmConsolePanel.Page.FLIGHT ? 3 * PowerDistribution.MAX_PIPS : 0,
                    surface.rects.size() - bars(surface).size(), "the FLIGHT page's power pips, eight a family");
        }
        Recorder nav = render(engaged(), HelmConsolePanel.Page.NAV, DEFAULT_ACCESSIBILITY);
        assertTrue(nav.drew("voidcraft.helm.keypad.heading"), "the NAV page heads its waypoint display");
        assertEquals(3, nav.lines.stream().filter(line -> line.keys().contains("voidcraft.helm.keypad.line")
                || line.keys().contains("voidcraft.helm.keypad.line.selected")).count(), "X, Y and Z are shown");
        assertTrue(nav.drew("voidcraft.helm.keypad.chat_hint"), "the /helm command is named on the page");
        Recorder flight = render(engaged(), HelmConsolePanel.Page.FLIGHT, DEFAULT_ACCESSIBILITY);
        assertFalse(flight.drew("voidcraft.helm.keypad.heading"), "the FLIGHT page has no keypad display");
    }

    @Test
    @DisplayName("the readouts Issue #283 asks for are all on screen: SI thrust, altitude, throttle, autopilot, target")
    void issue283ReadoutsAreDrawn() {
        Recorder surface = render(engaged(), HelmConsolePanel.Page.FLIGHT, DEFAULT_ACCESSIBILITY);
        assertTrue(surface.text().contains("Thrust 25.4 MN  Up"), surface.text().toString());
        assertTrue(surface.text().contains("Altitude Y 96.5 m  V/S -1.5 m/s"), surface.text().toString());
        assertTrue(surface.text().contains("Throttle: 35%"), surface.text().toString());
        assertTrue(surface.text().contains("Autopilot: GO TO · EN ROUTE"), surface.text().toString());
        assertTrue(surface.text().contains("Dest X 1200  Y 96  Z -3400"), surface.text().toString());
        assertTrue(surface.text().contains("Route 1.52 km  BRG 212°  ETA 95 s"), surface.text().toString());
        assertTrue(surface.text().contains("Target: #7  840.0 m"), surface.text().toString());
    }

    @Test
    @DisplayName("Issue #276: the tow row is on screen, on either page, in each of its states")
    void towRowIsDrawn() {
        List<String> words = List.of("Tow: —", "Tow: TOWING", "Tow: HELD", "Tow: TOWING · HELD");
        for (TowState tow : TowState.values()) {
            for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
                Recorder surface = render(towing(tow), page, COLOUR_SAFE);
                assertTrue(surface.text().contains(words.get(tow.ordinal())), tow + ": " + surface.text());
                assertTrue(surface.clipped.isEmpty(), "cut short: " + surface.clipped);
            }
        }
    }

    // ------------------------------------------------------------------------------ fit

    @Test
    @DisplayName("in every representative state, on both pages and palettes, every line is drawn whole")
    void representativeStatesFitWithoutCutting() {
        for (HelmConsoleView view : representative()) {
            for (AccessibilityConfig config : List.of(DEFAULT_ACCESSIBILITY, COLOUR_SAFE)) {
                for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
                    Recorder surface = render(view, page, config);
                    assertTrue(surface.clipped.isEmpty(), "cut short: " + surface.clipped);
                }
            }
        }
    }

    @Test
    void fighterAssistsAreReportedInFullOnEitherPage() {
        HelmConsoleView fighter = HelmConsolePresentation.viewOf(true, HelmStatus.UNDER_CONTROL, true,
                0, 0, 20, Optional.of(new ShipAttitude(0, 0, 0)), Optional.empty(),
                0, 0, 5_000_000, 1000, new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0),
                22, 0, 0, false, false, false, false, true, true, true,
                Optional.of(control("Pilot")), 0, HelmNavReadings.NONE);
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            Recorder surface = render(fighter, page, DEFAULT_ACCESSIBILITY);
            assertTrue(surface.text().contains("Assists: STAB DAMP SUPPORT"), surface.text().toString());
            assertTrue(surface.clipped.isEmpty(), "fighter assist labels fit: " + surface.clipped);
        }
    }

    @Test
    @DisplayName("at its fullest every line stays inside its own column and the panel, cut short if it must be")
    void theFullestConsoleStaysInsideItsColumns() {
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            Recorder surface = render(fullest(), page, COLOUR_SAFE);
            assertFalse(surface.clipped.isEmpty(), "six exclusion reasons cannot fit one line, and are cut");
            for (Drawn line : surface.lines) {
                int columnLeft = line.x() < LEFT + HelmConsolePanel.RIGHT_X
                        ? LEFT + HelmConsolePanel.LEFT_X
                        : LEFT + HelmConsolePanel.RIGHT_X;
                assertTrue(line.x() >= columnLeft && line.x() + line.width() <= columnLeft
                        + HelmConsolePanel.COLUMN_WIDTH, "outside its column: " + line);
                assertTrue(line.y() >= TOP && line.y() + LINE_HEIGHT <= TOP + HelmConsolePanel.PANEL_HEIGHT,
                        "outside the panel: " + line);
            }
            for (int[] rect : surface.rects) {
                int columnLeft = rect[0] < LEFT + HelmConsolePanel.RIGHT_X
                        ? LEFT + HelmConsolePanel.LEFT_X
                        : LEFT + HelmConsolePanel.RIGHT_X;
                assertTrue(rect[0] >= columnLeft && rect[0] + rect[2] <= columnLeft + HelmConsolePanel.COLUMN_WIDTH,
                        "bar or pip outside its column");
                assertTrue(rect[1] >= TOP && rect[1] + rect[3] <= TOP + HelmConsolePanel.PANEL_HEIGHT);
            }
        }
    }

    @Test
    @DisplayName("no two lines of text overlap, in any state or on either page")
    void noTextOverlaps() {
        List<HelmConsoleView> views = new ArrayList<>(representative());
        views.add(fullest());
        for (HelmConsoleView view : views) {
            for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
                List<Drawn> lines = render(view, page, COLOUR_SAFE).lines;
                for (int a = 0; a < lines.size(); a++) {
                    for (int b = a + 1; b < lines.size(); b++) {
                        assertFalse(lines.get(a).box().overlaps(lines.get(b).box()),
                                "overlap between " + lines.get(a) + " and " + lines.get(b));
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("each bar sits on its own label's row, beside it, and touches no text — the Assists report")
    void barsSitBesideTheirLabelsAndTouchNoText() {
        for (AccessibilityConfig config : List.of(DEFAULT_ACCESSIBILITY, COLOUR_SAFE)) {
            Recorder surface = render(fullest(), HelmConsolePanel.Page.FLIGHT, config);
            for (int[] rect : bars(surface)) {
                HelmConsolePanel.Slot bar = new HelmConsolePanel.Slot(rect[0], rect[1], rect[2], rect[3]);
                for (Drawn line : surface.lines) {
                    assertFalse(bar.overlaps(line.box()), "bar " + bar + " touches " + line);
                }
                Drawn label = surface.lines.stream()
                        .filter(line -> line.y() <= bar.y() && bar.bottom() <= line.y() + HelmConsolePanel.ROW)
                        .filter(line -> line.x() == LEFT + HelmConsolePanel.LEFT_X)
                        .findFirst().orElseThrow(() -> new AssertionError("no label on the row of " + bar));
                assertTrue(label.keys().contains("voidcraft.helm.throttle")
                        || label.keys().contains("voidcraft.helm.thrust_achieved"), "bar beside " + label);
            }
        }
    }

    @Test
    @DisplayName("each bar's fill never exceeds its track, and the throttle bar fills to the lever's position")
    void barFillsFollowTheirValues() {
        Recorder surface = render(engaged(), HelmConsolePanel.Page.FLIGHT, DEFAULT_ACCESSIBILITY);
        int[] throttleTrack = surface.rects.get(0);
        int[] throttleFill = surface.rects.get(1);
        assertEquals(ConsoleBar.filledWidth(throttleTrack[2], 350), throttleFill[2]);
        int[] thumb = surface.rects.get(2);
        assertTrue(thumb[0] >= throttleTrack[0] && thumb[0] + thumb[2] <= throttleTrack[0] + throttleTrack[2],
                "the slider's thumb stays on its track");
        int[] achievedTrack = surface.rects.get(3);
        int[] achievedFill = surface.rects.get(4);
        assertTrue(achievedFill[2] <= achievedTrack[2]);
        assertEquals(ConsoleBar.filledWidth(achievedTrack[2], 600), achievedFill[2]);
    }

    @Test
    @DisplayName("task #35: the throttle bar is a slider on its own row, clear of every key, 0% to 100% in 5% steps")
    void theThrottleBarIsASlider() {
        HelmConsolePanel.Slot slider = HelmConsolePanel.throttleSlider();
        Recorder surface = render(engaged(), HelmConsolePanel.Page.FLIGHT, DEFAULT_ACCESSIBILITY);
        int[] track = surface.rects.get(0);
        assertEquals(LEFT + slider.x(), track[0], "the slider starts where the bar does");
        assertEquals(slider.width(), track[2], "the slider is as long as the bar");
        assertTrue(slider.y() <= track[1] - TOP && track[1] - TOP + track[3] <= slider.bottom(),
                "the bar lies inside the slider's row");
        assertTrue(slider.right() <= HelmConsolePanel.LEFT_X + HelmConsolePanel.COLUMN_WIDTH, "inside the readings");
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            for (HelmConsolePanel.Slot key : slots(page)) {
                assertFalse(slider.overlaps(key), page + ": the slider overlaps " + key);
            }
        }
        assertEquals(0, HelmConsolePanel.throttleAt(slider.x() - 30), "left of the bar is 0%");
        assertEquals(0, HelmConsolePanel.throttleAt(slider.x()));
        assertEquals(1000, HelmConsolePanel.throttleAt(slider.right() - 1));
        assertEquals(1000, HelmConsolePanel.throttleAt(slider.right() + 30), "right of the bar is 100%");
        assertEquals(500, HelmConsolePanel.throttleAt(slider.x() + (slider.width() - 1) / 2.0));
        for (int x = slider.x(); x < slider.right(); x++) {
            assertEquals(0, HelmConsolePanel.throttleAt(x) % 50, "5% steps at " + x);
        }
    }

    @Test
    @DisplayName("task #35: while a drag is in progress the bar and the reading show where the release will set it")
    void aDragPreviewsItsSetting() {
        HelmConsolePanel.Slot slider = HelmConsolePanel.throttleSlider();
        Recorder surface = new Recorder();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), engaged(), HelmConsolePanel.Page.FLIGHT,
                DEFAULT_ACCESSIBILITY, OptionalInt.of(800), PowerDistribution.BALANCED);
        assertEquals(ConsoleBar.filledWidth(slider.width(), 800), surface.rects.get(1)[2], "the bar shows 80%");
        assertTrue(surface.lines.stream().anyMatch(line -> line.keys().contains("voidcraft.helm.throttle.dragging")),
                "the reading says where the drag will set it");
    }

    @Test
    @DisplayName("ADR-0098: the power pips sit in the keys column under BALANCE, clear of every key and of each other")
    void thePowerPipsSitClearOfTheKeys() {
        List<HelmConsolePanel.Slot> keys = slots(HelmConsolePanel.Page.FLIGHT);
        HelmConsolePanel.Slot balance = HelmConsolePanel.pageKeys(HelmConsolePanel.Page.FLIGHT).stream()
                .filter(key -> key.buttonId() == HelmNavKeys.POWER_BALANCE).findFirst().orElseThrow().slot();
        List<HelmConsolePanel.Slot> pips = new ArrayList<>();
        for (PowerFamily family : PowerFamily.values()) {
            for (int pip = 1; pip <= PowerDistribution.MAX_PIPS; pip++) {
                HelmConsolePanel.Slot slot = HelmConsolePanel.powerPip(family, pip);
                assertTrue(slot.x() >= HelmConsolePanel.RIGHT_X
                        && slot.right() <= HelmConsolePanel.RIGHT_X + HelmConsolePanel.COLUMN_WIDTH, slot.toString());
                assertTrue(slot.y() >= balance.bottom(), "under BALANCE: " + slot);
                assertTrue(slot.width() >= 8, "a pip a mouse can hit: " + slot);
                for (HelmConsolePanel.Slot key : keys) {
                    assertFalse(slot.overlaps(key), family + " pip " + pip + " overlaps " + key);
                }
                for (HelmConsolePanel.Slot other : pips) {
                    assertFalse(slot.overlaps(other), slot + " overlaps " + other);
                }
                pips.add(slot);
            }
        }
    }

    @Test
    @DisplayName("ADR-0098: a click on a pip sets its family to that many pips, two at least; off a pip is none")
    void aClickOnAPipSetsItsFamily() {
        for (PowerFamily family : PowerFamily.values()) {
            for (int pip = 1; pip <= PowerDistribution.MAX_PIPS; pip++) {
                HelmConsolePanel.Slot slot = HelmConsolePanel.powerPip(family, pip);
                assertEquals(Optional.of(new HelmNavKeys.PowerSetting(family, Math.max(PowerDistribution.MIN_PIPS,
                        pip))), HelmConsolePanel.powerAt(slot.x() + slot.width() / 2.0, slot.y() + slot.height() / 2.0),
                        family + " pip " + pip);
            }
        }
        HelmConsolePanel.Slot first = HelmConsolePanel.powerPip(PowerFamily.ENGINES, 1);
        assertTrue(HelmConsolePanel.powerAt(first.x() - 4, first.y() + 2).isEmpty(), "the row's name is not a pip");
        assertTrue(HelmConsolePanel.powerAt(first.x() + 2, first.y() - 4).isEmpty(), "above the rows");
        HelmConsolePanel.Slot last = HelmConsolePanel.powerPip(PowerFamily.WEAPONS, PowerDistribution.MAX_PIPS);
        assertTrue(HelmConsolePanel.powerAt(last.right() + 8, last.y() + 2).isEmpty(), "the factor is not a pip");
    }

    @Test
    @DisplayName("ADR-0098: each family lights as many pips as it has, brighter above balanced and amber below it")
    void thePipsShowTheDistribution() {
        PowerDistribution power = new PowerDistribution(6, 4, 2);
        Recorder surface = new Recorder();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), engaged(), HelmConsolePanel.Page.FLIGHT,
                DEFAULT_ACCESSIBILITY, OptionalInt.empty(), power);
        ConsoleState[] states = {ConsoleState.SELECTED, ConsoleState.NORMAL, ConsoleState.WARNING};
        for (PowerFamily family : PowerFamily.values()) {
            int lit = ConsolePalette.stateArgb(states[family.ordinal()], DEFAULT_ACCESSIBILITY);
            for (int pip = 1; pip <= PowerDistribution.MAX_PIPS; pip++) {
                HelmConsolePanel.Slot slot = HelmConsolePanel.powerPip(family, pip);
                int[] drawn = surface.rects.stream().filter(rect -> rect[0] == LEFT + slot.x()
                        && rect[1] == TOP + slot.y()).findFirst().orElseThrow();
                assertEquals(pip <= power.pips(family) ? lit : ConsolePalette.BAR_TRACK, drawn[4],
                        family + " pip " + pip);
            }
        }
        assertTrue(surface.text().contains("×1.50"), surface.text().toString());
        assertTrue(surface.text().contains("×0.50"), surface.text().toString());
        assertTrue(surface.clipped.isEmpty(), "cut short: " + surface.clipped);
    }

    // ------------------------------------------------------------------------------ keys

    @Test
    @DisplayName("on each page every key and tab sits inside the keys column, and no two overlap")
    void keysFitAndDoNotOverlap() {
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            List<HelmConsolePanel.Slot> slots = slots(page);
            for (int a = 0; a < slots.size(); a++) {
                HelmConsolePanel.Slot slot = slots.get(a);
                assertTrue(slot.x() >= HelmConsolePanel.RIGHT_X
                        && slot.right() <= HelmConsolePanel.RIGHT_X + HelmConsolePanel.COLUMN_WIDTH, slot.toString());
                assertTrue(slot.y() >= 0 && slot.bottom() <= HelmConsolePanel.PANEL_HEIGHT, slot.toString());
                for (int b = a + 1; b < slots.size(); b++) {
                    assertFalse(slot.overlaps(slots.get(b)), page + ": " + slot + " overlaps " + slots.get(b));
                }
            }
        }
    }

    @Test
    @DisplayName("no text is drawn under a key or a tab, on either page")
    void textAvoidsTheKeys() {
        List<HelmConsoleView> views = new ArrayList<>(representative());
        views.add(fullest());
        for (HelmConsoleView view : views) {
            for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
                Recorder surface = render(view, page, COLOUR_SAFE);
                for (HelmConsolePanel.Slot slot : slots(page)) {
                    HelmConsolePanel.Slot onScreen = new HelmConsolePanel.Slot(
                            LEFT + slot.x(), TOP + slot.y(), slot.width(), slot.height());
                    for (Drawn line : surface.lines) {
                        assertFalse(onScreen.overlaps(line.box()), page + ": " + line + " is under " + slot);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("every key's and tab's label is drawn whole in Minecraft's own font, never scrolled")
    void everyKeyLabelFitsItsKey() {
        assertEquals(52, FONT.width("Launch L1"), "the measured font is the game's: 'Launch L1' is 52 pixels");
        List<String> misfits = new ArrayList<>();
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            List<HelmConsolePanel.Placed> keys = new ArrayList<>(HelmConsolePanel.commonKeys());
            keys.addAll(HelmConsolePanel.pageKeys(page));
            for (HelmConsolePanel.Placed key : keys) {
                assertTrue(LANG.has(key.translationKey()), "no English for " + key.translationKey());
                fit(key.slot(), Component.translatable(key.translationKey()), misfits);
            }
            fit(HelmConsolePanel.tab(page),
                    Component.translatable("voidcraft.helm.page." + page.name().toLowerCase(java.util.Locale.ROOT)),
                    misfits);
        }
        fit(HelmConsolePanel.viewTab(), Component.translatable("voidcraft.helm.page.view"), misfits);
        assertTrue(misfits.isEmpty(), "labels that would scroll inside their keys: " + misfits);
    }

    @Test
    @DisplayName("every Helm key is placed exactly once, on one page or both, and its id fits a click packet's byte")
    void everyKeyIsPlacedOnceWithAByteId() {
        List<HelmConsolePanel.Placed> placed = new ArrayList<>(HelmConsolePanel.commonKeys());
        for (HelmConsolePanel.Page page : HelmConsolePanel.Page.values()) {
            placed.addAll(HelmConsolePanel.pageKeys(page));
        }
        Set<Integer> ids = new HashSet<>();
        for (HelmConsolePanel.Placed key : placed) {
            assertTrue(ids.add(key.buttonId()), "id " + key.buttonId() + " is placed twice");
            assertTrue(key.buttonId() >= 0 && key.buttonId() <= Byte.MAX_VALUE,
                    "ServerboundContainerButtonClickPacket carries a signed byte: " + key);
        }
        Set<Integer> expected = new HashSet<>();
        for (HelmManeuvers.Key key : List.of(HelmManeuvers.FORWARD, HelmManeuvers.BACK, HelmManeuvers.UP,
                HelmManeuvers.DOWN, HelmManeuvers.PORT, HelmManeuvers.STARBOARD, HelmManeuvers.YAW_LEFT,
                HelmManeuvers.YAW_RIGHT, HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN, HelmManeuvers.ROLL_LEFT,
                HelmManeuvers.ROLL_RIGHT, HelmManeuvers.ALL_STOP, HelmManeuvers.EMERGENCY_STOP)) {
            expected.add(key.buttonId());
        }
        for (HelmNavKeys.Key key : HelmNavKeys.all()) {
            expected.add(key.buttonId());
        }
        expected.add(HelmNavKeys.POWER_BALANCE);
        expected.add(HelmNavKeys.VERTICAL_MODE);
        assertEquals(expected, ids, "the panel places every maneuver and navigation key, and nothing else");
    }

    // ------------------------------------------------------------------------------ fixtures

    private static void fit(HelmConsolePanel.Slot slot, Component label, List<String> misfits) {
        String text = resolve(label);
        if (!FONT.fits(text, slot.width())) {
            misfits.add("'" + text + "' is " + FONT.width(text) + " px in a " + slot.width() + " px key");
        }
    }

    private static List<HelmConsolePanel.Slot> slots(HelmConsolePanel.Page page) {
        List<HelmConsolePanel.Slot> slots = new ArrayList<>();
        HelmConsolePanel.commonKeys().forEach(key -> slots.add(key.slot()));
        HelmConsolePanel.pageKeys(page).forEach(key -> slots.add(key.slot()));
        for (HelmConsolePanel.Page tab : HelmConsolePanel.Page.values()) {
            slots.add(HelmConsolePanel.tab(tab));
        }
        slots.add(HelmConsolePanel.viewTab());
        return slots;
    }

    /** The readings column's bars, leaving out the FLIGHT page's power pips in the keys column. */
    private static List<int[]> bars(Recorder surface) {
        return surface.rects.stream().filter(rect -> rect[0] < LEFT + HelmConsolePanel.RIGHT_X).toList();
    }

    private static Recorder render(HelmConsoleView view, HelmConsolePanel.Page page, AccessibilityConfig config) {
        Recorder surface = new Recorder();
        HelmConsolePanel.render(surface, LEFT, TOP, Component.literal("Helm"), view, page, config);
        return surface;
    }

    private static ControlLeaseProjection control(String holder) {
        return new ControlLeaseProjection(
                true, Optional.of(new StationRole("voidcraft", "helm")), Optional.of(ControlSharing.EXCLUSIVE),
                true, Optional.of(holder), Optional.of(100L));
    }

    private static HelmNavReadings.Autopilot autopilot(AutopilotMode mode, AutopilotStatus status,
            HelmNavReadings.Destination destination, double distance, int bearing, int eta) {
        return new HelmNavReadings.Autopilot(mode, status, Optional.empty(), Optional.of(destination),
                OptionalDouble.of(distance), OptionalInt.of(bearing), OptionalInt.of(eta));
    }

    private static HelmNavReadings.Keypad keypad(int selected, long x, long y, long z) {
        return new HelmNavReadings.Keypad(selected, List.of(
                new HelmNavReadings.Axis(true, x < 0, Math.abs(x)),
                new HelmNavReadings.Axis(true, y < 0, Math.abs(y)),
                new HelmNavReadings.Axis(true, z < 0, Math.abs(z))));
    }

    private static HelmConsoleView view(HelmStatus status, Optional<PropulsionFaultCode> fault,
            ActuatorExclusionSummary exclusions, boolean assists, String holder, int alert, HelmNavReadings nav) {
        return HelmConsolePresentation.viewOf(
                true, status, true,
                0.0, -1.5, 42.0,
                Optional.of(new ShipAttitude(212, -12, 7)),
                fault,
                0.0, 25_410_221.0, 0.0,
                600,
                exclusions,
                12, 3, 1,
                assists, assists, assists, true,
                Optional.of(control(holder)),
                alert,
                nav);
    }

    /** Autopilot flying to a waypoint 1.5 km away, the lever at 35%, a Helm target selected. */
    static HelmConsoleView engaged() {
        HelmNavReadings nav = new HelmNavReadings(350, 96.5, -1.5,
                autopilot(AutopilotMode.GOTO, AutopilotStatus.EN_ROUTE,
                        new HelmNavReadings.Destination(1200, 96, -3400), 1520.0, 212, 95),
                keypad(1, 1200, 96, -3400),
                Optional.of(new NavTargetProjection(7L, 840)), TowState.TOWING);
        return view(HelmStatus.SATURATED, Optional.empty(), new ActuatorExclusionSummary(1, 0, 0, 0, 2, 0), false,
                "Pilot", 2, nav);
    }

    /** The engaged view with the hull in one tow state. */
    private static HelmConsoleView towing(TowState tow) {
        HelmNavReadings nav = new HelmNavReadings(350, 96.5, -1.5,
                autopilot(AutopilotMode.GOTO, AutopilotStatus.EN_ROUTE,
                        new HelmNavReadings.Destination(1200, 96, -3400), 1520.0, 212, 95),
                keypad(1, 1200, 96, -3400),
                Optional.of(new NavTargetProjection(7L, 840)), tow);
        return view(HelmStatus.SATURATED, Optional.empty(), new ActuatorExclusionSummary(1, 0, 0, 0, 2, 0), false,
                "Pilot", 2, nav);
    }

    /** The states a pilot actually sees, each with its longest realistic values. */
    static List<HelmConsoleView> representative() {
        List<HelmConsoleView> views = new ArrayList<>();
        views.add(engaged());
        views.add(view(HelmStatus.IDLE, Optional.empty(), new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0), false,
                "Pilot", 0, HelmNavReadings.NONE));
        // The farthest waypoint the order accepts, on every axis at once, and the longest release.
        views.add(view(HelmStatus.ACHIEVED, Optional.empty(), new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0), true,
                "ABCDEFGHIJKLMNOP", 3, new HelmNavReadings(1000, -19_999.9, -99.9,
                        autopilot(AutopilotMode.APPROACH, AutopilotStatus.TARGET_LOST,
                                new HelmNavReadings.Destination(-29_999_999, -19_999, -29_999_999),
                                42_426_406.0, 359, 9_999_999),
                        keypad(2, -29_999_999, -19_999, -29_999_999),
                        Optional.of(new NavTargetProjection(99_999L, NavTargetProjection.UNRESOLVED)))));
        views.add(view(HelmStatus.UNDER_CONTROL, Optional.empty(), new ActuatorExclusionSummary(0, 3, 0, 0, 2, 0),
                true, "Pilot", 1, new HelmNavReadings(0, 320.0, 10.0,
                        new HelmNavReadings.Autopilot(AutopilotMode.OFF, AutopilotStatus.OFF,
                                Optional.of(AutopilotRelease.SHIP_UNLOADED), Optional.empty(),
                                OptionalDouble.empty(), OptionalInt.empty(), OptionalInt.empty()),
                        HelmNavReadings.Keypad.EMPTY,
                        Optional.of(new NavTargetProjection(12_345L, 1999)))));
        for (PropulsionFaultCode fault : PropulsionFaultCode.values()) {
            views.add(view(HelmStatus.ALLOCATOR_FAILED, Optional.of(fault),
                    new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0), false, "Pilot", 3, HelmNavReadings.NONE));
        }
        views.add(view(HelmStatus.POWER_STARVED, Optional.empty(), new ActuatorExclusionSummary(0, 0, 0, 4, 9, 0),
                false, "Pilot", 3, HelmNavReadings.NONE));
        return views;
    }

    /** Every exclusion reason at once: more than one line can say, so it must be cut inside its column. */
    static HelmConsoleView fullest() {
        HelmNavReadings nav = new HelmNavReadings(1000, -19_999.9, -99.9,
                autopilot(AutopilotMode.FOLLOW, AutopilotStatus.NO_THRUST,
                        new HelmNavReadings.Destination(-29_999_999, -19_999, -29_999_999), 42_426_406.0, 359,
                        Integer.MAX_VALUE),
                keypad(0, -99_999_999, -99_999_999, -99_999_999),
                Optional.of(new NavTargetProjection(Long.MAX_VALUE, Integer.MAX_VALUE)), TowState.TOWING_AND_HELD);
        return view(HelmStatus.ALLOCATOR_FAILED, Optional.of(PropulsionFaultCode.UNAUTHORIZED_ORIGIN),
                new ActuatorExclusionSummary(10, 11, 12, 13, 14, 15), true, "ABCDEFGHIJKLMNOP", 3, nav);
    }

    /** Everything the panel drew, measured in the game's own font. */
    static final class Recorder implements HelmConsolePanel.Surface {
        final List<int[]> panels = new ArrayList<>();
        final List<Drawn> lines = new ArrayList<>();
        final List<int[]> rects = new ArrayList<>();
        final List<String> clipped = new ArrayList<>();

        @Override
        public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
            panels.add(new int[] {left, top, width, height});
        }

        @Override
        public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
            lines.add(new Drawn(keysOf(text), resolve(text), x, y, width(text)));
        }

        @Override
        public void rect(int x, int y, int width, int height, int colorArgb) {
            rects.add(new int[] {x, y, width, height, colorArgb});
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
            clipped.add(resolved + " (" + FONT.width(resolved) + " px in " + maxWidth + ")");
            String cut = resolved;
            while (!cut.isEmpty() && FONT.width(cut + "...") > maxWidth) {
                cut = cut.substring(0, cut.length() - 1);
            }
            return Component.literal(cut + "...");
        }

        List<String> text() {
            return lines.stream().map(Drawn::text).toList();
        }

        boolean drew(String key) {
            return lines.stream().anyMatch(line -> line.keys().contains(key));
        }
    }

    record Drawn(List<String> keys, String text, int x, int y, int width) {

        HelmConsolePanel.Slot box() {
            return new HelmConsolePanel.Slot(x, y, width, LINE_HEIGHT);
        }
    }

    private static JsonObject lang() {
        try (InputStream stream = HelmConsolePanelTest.class.getResourceAsStream(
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
            String pattern = LANG.has(translatable.getKey())
                    ? LANG.get(translatable.getKey()).getAsString()
                    : translatable.getKey();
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

    private static List<String> keysOf(Component component) {
        List<String> keys = new ArrayList<>();
        if (component.getContents() instanceof TranslatableContents translatable) {
            keys.add(translatable.getKey());
            for (Object arg : translatable.getArgs()) {
                if (arg instanceof Component nested) {
                    keys.addAll(keysOf(nested));
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            keys.addAll(keysOf(sibling));
        }
        return keys;
    }
}

package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TacticalSection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: where the Tactical console puts what the presentation decided.
 *
 * <p>A {@code GuiGraphics} cannot be built outside a live client, so the panel draws onto a
 * {@link TacticalConsolePanel.Surface} and this test hands it a recorder that measures text by the
 * real English strings at six pixels a character — wider than Minecraft's average glyph, so a
 * layout that fits here fits on screen.
 */
class TacticalConsolePanelTest {

    private static final int LEFT = 40;
    private static final int TOP = 20;
    private static final int GLYPH = 6;
    private static final long TARGET = 7L;
    private static final AccessibilityConfig CONFIG = AccessibilityConfig.defaults();
    private static final JsonObject LANG = lang();

    /** Everything the panel drew, in the order it drew it. */
    private static final class Recorder implements TacticalConsolePanel.Surface {

        final List<String> panels = new ArrayList<>();
        final List<Drawn> lines = new ArrayList<>();
        final List<Row> rows = new ArrayList<>();

        @Override
        public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
            panels.add(left + "," + top + " " + width + "x" + height + " alert=" + shipAlertOrdinal);
        }

        @Override
        public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
            lines.add(new Drawn(role, keysOf(text), resolve(text), x, y, width(text), colorArgb));
        }

        @Override
        public int width(Component text) {
            return resolve(text).length() * GLYPH;
        }

        @Override
        public int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config) {
            rows.add(new Row(x, y, track.readout().contact()));
            return LockIndicatorLayout.rowHeight(track.readout());
        }

        boolean drew(String key) {
            return lines.stream().anyMatch(line -> line.keys().contains(key));
        }
    }

    private record Drawn(ConsoleTypography role, List<String> keys, String text, int x, int y, int width, int color) {
    }

    private record Row(int x, int y, ContactToken contact) {
    }

    // ------------------------------------------------------------------------------ fixtures

    private static JsonObject lang() {
        try (InputStream stream = TacticalConsolePanelTest.class.getResourceAsStream(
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

    private static ContactProjection deepContact() {
        List<DisclosedField> fields = List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(1, 2)),
                new DisclosedField(KnowledgeField.IFF_RELATION, new DisclosedValue.Bucket(3, 4)),
                new DisclosedField(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(15, 16)));
        return new ContactProjection(new ContactToken(TARGET), ContactState.TRACKED, ScanTier.BETTER,
                new Confidence(1000), 1200, Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS), fields);
    }

    private static ScienceProjection science(InterferenceBand band) {
        ContactProjection contact = deepContact();
        return new ScienceProjection(new KnowledgeProjection(1L, List.of(contact)),
                List.of(new ScanProgressProjection(contact.token(), ScanTier.BETTER, ScanTier.DEEP, 990, 4, 5)),
                Optional.of(new TargetSolutionProjection(contact.token(), ScanTier.BETTER, 1000, 1200,
                        OptionalInt.empty(), Optional.empty(), false)),
                List.of(), band, Optional.of(new dev.voidcraft.contract.pointdefense.PointDefenseProjection(1, 2, 3)));
    }

    /** Every section at its widest: full lists, every alert, the longest words. */
    private static TacticalReadinessProjection fullComplement() {
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(new WeaponMountReadiness(slot, WeaponKind.SPINAL,
                    Optional.of(WeaponFaultCode.OVERHEATED), 1000, 1000, PowerFeed.SHORT,
                    ThermalAlarmLevel.DAMAGING, 2000, 3600));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_LAUNCHERS; slot++) {
            launchers.add(new LauncherReadiness(slot, MunitionKind.TORPEDO,
                    Optional.of(LauncherFaultCode.MAGAZINE_EMPTY), PowerFeed.UNFED, ThermalAlarmLevel.DAMAGING,
                    2000, 3600, Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 0, 255, 3600, true))));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE; slot++) {
            pointDefense.add(new PointDefenseMountReadiness(slot, PointDefenseMode.MANUAL, false, false,
                    PowerFeed.UNFED, ThermalAlarmLevel.DAMAGING, 2000));
        }
        return new TacticalReadinessProjection(weapons, 99, launchers, 99, pointDefense, 99);
    }

    private static BridgeReadoutProjection readout(AlertLevel level, int alerts) {
        List<TacticalStationProjection.ShieldRegionRow> rows = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            rows.add(new TacticalStationProjection.ShieldRegionRow(region, 1000, true, false, 1300, 125, 0,
                    PowerFeed.SHORT, 950));
        }
        List<BridgeAlert> entries = new ArrayList<>();
        for (int index = 0; index < alerts; index++) {
            ShieldRegion region = ShieldRegion.values()[index % ShieldRegion.values().length];
            entries.add(new BridgeAlert(AlertLevel.CRITICAL, AlertSource.SHIELDS, Optional.empty(),
                    Optional.empty(), Optional.of(region), "voidcraft:shields.overcharge_stress"));
        }
        return new BridgeReadoutProjection(true, 1L, new BridgeAlertProjection(true, level, entries),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), List.of(), 0,
                ControlLeaseProjection.omitted(), new TacticalStationProjection(true, rows),
                ScienceStationProjection.omitted(), DamageControlStationProjection.omitted());
    }

    private static LockTracker tracker(LockRow... published) {
        LockTracker tracker = new LockTracker(LockCueSink.NONE);
        tracker.accept(List.of(published), 0L);
        return tracker;
    }

    private static List<Readout> readouts(LockTracker tracker) {
        List<Readout> readouts = new ArrayList<>();
        for (int index = 0; index < tracker.size(); index++) {
            readouts.add(tracker.track(index).readout());
        }
        return readouts;
    }

    private static Recorder render(
            TacticalConsoleView view, LockTracker locks, boolean present, int alert, AccessibilityConfig config) {
        Recorder recorder = new Recorder();
        TacticalConsolePanel.render(recorder, LEFT, TOP,
                Component.translatable("screen.voidcraft.tactical_console.title"),
                present, alert, view, locks, 0L, config);
        return recorder;
    }

    private static TacticalConsoleView worstCase(LockTracker locks) {
        return TacticalConsolePresentation.viewOf(Optional.of(science(InterferenceBand.SEVERE)), readouts(locks),
                Optional.of(readout(AlertLevel.CRITICAL, BridgeReadoutProjection.MAX_ALERTS)),
                Optional.of(fullComplement()));
    }

    private static TacticalConsoleView empty() {
        return TacticalConsolePresentation.viewOf(Optional.empty(), List.of(), Optional.empty(), Optional.empty());
    }

    // --------------------------------------------------------------------------------- tests

    @Test
    @DisplayName("the designated contact's lock is drawn by the shared lock indicator, and no other lock is")
    void theTargetLockIsDrawnByTheSharedIndicator() {
        LockTracker locks = tracker(
                new LockRow(new ContactToken(3L), LockState.LOCKED, LockCause.SUSTAINED, 800, 1000,
                        InterferenceBand.NONE),
                new LockRow(new ContactToken(TARGET), LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000,
                        InterferenceBand.SEVERE));
        Recorder recorder = render(worstCase(locks), locks, true, 0, CONFIG);
        assertEquals(1, recorder.rows.size(), "one lock row, the target's");
        assertEquals(TARGET, recorder.rows.get(0).contact().value());
        assertTrue(recorder.drew("voidcraft.tactical.lock.others"), "the other lock is counted, not dropped");
    }

    @Test
    @DisplayName("every section heading is drawn on a bound console, in its own box")
    void everySectionIsDrawn() {
        Recorder recorder = render(empty(), tracker(), true, 0, CONFIG);
        for (TacticalSection.Id id : TacticalSection.Id.values()) {
            if (id != TacticalSection.Id.ALERTS) {
                assertTrue(recorder.drew(id.titleKey()), id + " heading");
            }
        }
        assertTrue(recorder.drew("voidcraft.tactical.alerts.condition"), "the condition leads the alert band");
    }

    @Test
    @DisplayName("negative: with nothing received, the console draws UNKNOWN rather than blanks or zeros")
    void nothingReceivedDrawsUnknown() {
        Recorder recorder = render(empty(), tracker(), true, 0, CONFIG);
        long unknowns = recorder.lines.stream()
                .filter(line -> line.keys().contains(TacticalReading.UNKNOWN_KEY)).count();
        assertTrue(unknowns >= TacticalSection.Id.values().length,
                "every section shows at least one UNKNOWN, drew " + unknowns);
        assertTrue(recorder.lines.stream().noneMatch(line -> line.text().matches(".*\\b0%.*")),
                "no percentage is invented for an unreported value");
    }

    @Test
    @DisplayName("a console bound to no ship reads as no signal and draws no section at all")
    void anUnboundConsoleReadsAsNoSignal() {
        LockTracker locks = tracker(new LockRow(new ContactToken(TARGET), LockState.LOCKED, LockCause.SUSTAINED,
                800, 1000, InterferenceBand.NONE));
        Recorder recorder = render(worstCase(locks), locks, false, 3, CONFIG);
        assertTrue(recorder.drew(TacticalConsolePanel.NO_SIGNAL_KEY));
        assertTrue(recorder.rows.isEmpty());
        assertFalse(recorder.drew(TacticalSection.Id.TARGET.titleKey()));
        assertTrue(recorder.panels.get(0).endsWith("alert=0"), "no ship, no ship's alert: " + recorder.panels);
    }

    @Test
    @DisplayName("at its fullest, nothing is drawn outside the panel, and overflowing sections say so")
    void theFullestConsoleStaysInsideItsBorder() {
        LockTracker locks = tracker(new LockRow(new ContactToken(TARGET), LockState.DEGRADED,
                LockCause.INTERFERENCE, 300, 1000, InterferenceBand.SEVERE));
        Recorder recorder = render(worstCase(locks), locks, true, 3, CONFIG);
        for (Drawn line : recorder.lines) {
            assertTrue(line.x() >= LEFT && line.x() + line.width() <= LEFT + TacticalConsolePanel.WIDTH,
                    "horizontally outside the panel: " + line);
            assertTrue(line.y() >= TOP && line.y() + 9 <= TOP + TacticalConsolePanel.HEIGHT,
                    "vertically outside the panel: " + line);
        }
        for (Row row : recorder.rows) {
            assertTrue(row.y() + TacticalConsolePanel.LOCK_CONTENT <= TOP + TacticalConsolePanel.HEIGHT);
        }
        assertTrue(recorder.drew(TacticalConsolePanel.MORE_ROWS_KEY), "sixteen weapons cannot all fit, and say so");
    }

    @Test
    @DisplayName("at its fullest, no two pieces of text overlap")
    void noTextOverlaps() {
        LockTracker locks = tracker();
        Recorder recorder = render(worstCase(locks), locks, true, 3, CONFIG);
        List<Drawn> lines = recorder.lines;
        for (int a = 0; a < lines.size(); a++) {
            for (int b = a + 1; b < lines.size(); b++) {
                Drawn first = lines.get(a);
                Drawn second = lines.get(b);
                boolean sameRow = Math.abs(first.y() - second.y()) < 8;
                boolean overlap = first.x() < second.x() + second.width() && second.x() < first.x() + first.width();
                assertFalse(sameRow && overlap, "overlap between " + first + " and " + second);
            }
        }
    }

    @Test
    @DisplayName("text alternatives put a state's cue in front of every value that is not normal")
    void textAlternativesCueEveryNonNormalValue() {
        LockTracker locks = tracker();
        AccessibilityConfig off = new AccessibilityConfig(false, false, false, 1.0, false, false);
        Recorder cued = render(worstCase(locks), locks, true, 3, CONFIG);
        Recorder plain = render(worstCase(locks), locks, true, 3, off);
        String critical = ConsolePalette.cueKey(ConsoleState.CRITICAL);
        assertTrue(cued.drew(critical), "a critical value carries its cue when text alternatives are on");
        assertFalse(plain.drew(critical), "and not when they are off");
    }

    @Test
    @DisplayName("every value is coloured by the shared palette, and the colour-safe palette changes it")
    void valuesUseTheSharedPalette() {
        LockTracker locks = tracker();
        AccessibilityConfig safe = new AccessibilityConfig(false, false, false, 1.0, true, true);
        Recorder recorder = render(worstCase(locks), locks, true, 3, safe);
        Drawn overheated = recorder.lines.stream()
                .filter(line -> line.keys().contains("voidcraft.tactical.status.overheated"))
                .findFirst().orElseThrow();
        assertEquals(ConsolePalette.stateArgb(ConsoleState.CRITICAL, safe), overheated.color());
    }

    @Test
    @DisplayName("every command button sits inside the panel and no two buttons overlap")
    void buttonsFitAndDoNotOverlap() {
        List<TacticalConsolePanel.Slot> slots = new ArrayList<>(List.of(
                TacticalConsolePanel.fireSlot(), TacticalConsolePanel.launchSlot(),
                TacticalConsolePanel.pointDefenseSlot(0), TacticalConsolePanel.pointDefenseSlot(1),
                TacticalConsolePanel.pointDefenseSlot(2), TacticalConsolePanel.designateSlot(),
                TacticalConsolePanel.releaseSlot()));
        for (ShieldRegion region : ShieldRegion.values()) {
            slots.add(TacticalConsolePanel.overchargeSlot(region, false));
            slots.add(TacticalConsolePanel.overchargeSlot(region, true));
        }
        int height = TacticalConsolePanel.BUTTON_HEIGHT;
        for (int a = 0; a < slots.size(); a++) {
            TacticalConsolePanel.Slot slot = slots.get(a);
            assertTrue(slot.x() >= 0 && slot.x() + slot.width() <= TacticalConsolePanel.WIDTH, slot.toString());
            assertTrue(slot.y() >= 0 && slot.y() + height <= TacticalConsolePanel.HEIGHT, slot.toString());
            for (int b = a + 1; b < slots.size(); b++) {
                TacticalConsolePanel.Slot other = slots.get(b);
                boolean overlap = slot.x() < other.x() + other.width() && other.x() < slot.x() + slot.width()
                        && slot.y() < other.y() + height && other.y() < slot.y() + height;
                assertFalse(overlap, slot + " overlaps " + other);
            }
        }
    }

    @Test
    @DisplayName("the panel's own chrome carries the ship's alert and fits a 1080p display's scaled GUI")
    void theBorderFollowsTheShipsAlert() {
        Recorder bound = render(empty(), tracker(), true, 3, CONFIG);
        assertTrue(bound.panels.get(0).endsWith("alert=3"), bound.panels.get(0));
        assertTrue(TacticalConsolePanel.WIDTH <= 480 && TacticalConsolePanel.HEIGHT <= 270,
                "1920x1080 auto-selects GUI scale 4, a 480x270 screen");
    }
}

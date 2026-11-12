package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.client.tactical.ShieldColourControl;
import dev.voidcraft.client.tactical.ShieldPowerControl;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.TacticalPage;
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
import dev.voidcraft.model.shield.ShieldColour;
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
        final List<String> clipped = new ArrayList<>();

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
        public Component clip(Component text, int maxWidth) {
            String resolved = resolve(text);
            if (resolved.length() * GLYPH <= maxWidth) {
                return text;
            }
            clipped.add(resolved);
            int keep = Math.max(0, maxWidth / GLYPH - 1);
            return Component.literal(resolved.substring(0, Math.min(keep, resolved.length())) + "~");
        }

        @Override
        public int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config) {
            rows.add(new Row(x, y, track.readout().contact()));
            return LockIndicatorLayout.rowHeight(track.readout());
        }

        long count(String key) {
            return lines.stream().filter(line -> line.keys().contains(key)).count();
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
                ControlLeaseProjection.omitted(), TacticalStationProjection.of(rows, ShieldColour.BLUE),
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
    @DisplayName("ADR-0067: the firing-feedback line sits between the weapons table and ordnance, inside its column")
    void theFireFeedbackLineHasItsOwnRow() {
        dev.voidcraft.model.firecontrol.FireResult hit = new dev.voidcraft.model.firecontrol.FireResult(9L,
                dev.voidcraft.model.firecontrol.FireMount.WEAPON, 1,
                dev.voidcraft.model.firecontrol.FireOutcome.HIT_SHIELD,
                Optional.empty(), 0, dev.voidcraft.model.firecontrol.FireTargetRelation.DESIGNATED,
                Optional.of(new ContactToken(TARGET)), Optional.of(ShieldRegion.AFT), 250, true, 0, 0, 0,
                Optional.empty(), -1, -1, 128);
        Recorder recorder = new Recorder();
        TacticalConsolePanel.renderFireFeedback(recorder, LEFT, TOP,
                dev.voidcraft.client.tactical.FireFeedbackPresentation.lineOf(Optional.of(hit), 60L), CONFIG);
        TacticalConsolePanel.Slot slot = TacticalConsolePanel.feedbackSlot();
        assertTrue(slot.y() >= TacticalConsolePanel.box(TacticalSection.Id.WEAPONS).bottom(), slot.toString());
        assertTrue(slot.y() + TacticalConsolePanel.ROW <= TacticalConsolePanel.box(TacticalSection.Id.ORDNANCE).y(),
                slot.toString());
        Drawn value = recorder.lines.stream().filter(line -> line.role() == ConsoleTypography.VALUE)
                .findFirst().orElseThrow(() -> new AssertionError(recorder.lines.toString()));
        assertTrue(value.text().startsWith("W1 HIT SHIELD Tgt " + TARGET), value.text());
        Drawn age = recorder.lines.stream().filter(line -> line.keys().contains("voidcraft.fire.age"))
                .findFirst().orElseThrow();
        assertEquals(TOP + slot.y(), value.y());
        assertTrue(value.x() + value.width() <= age.x(), "the answer is cut short before its age, never under it");
        assertTrue(age.x() + age.width() <= LEFT + slot.x() + slot.width(), "and the age ends inside the column");
        assertEquals(ConsolePalette.stateArgb(ConsoleState.NORMAL, CONFIG), value.color(),
                "a shield hit on the designated contact is drawn as the normal case");
    }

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
        assertTrue(recorder.drew(TacticalConsolePanel.OTHER_LOCKS_KEY), "the other lock is counted, not dropped");
        Drawn count = recorder.lines.stream()
                .filter(line -> line.keys().contains(TacticalConsolePanel.OTHER_LOCKS_KEY)).findFirst().orElseThrow();
        assertTrue(count.y() < recorder.rows.get(0).y(),
                "the count sits on the heading row, above the indicator, never on its detail lines");
    }

    @Test
    @DisplayName("a page that covers the sections draws none of them: no heading, no lock row")
    void aCoveringPageDrawsNoSections() {
        LockTracker locks = tracker(new LockRow(new ContactToken(TARGET), LockState.LOCKED, LockCause.SUSTAINED,
                800, 1000, InterferenceBand.NONE));
        Recorder covered = new Recorder();
        TacticalConsolePanel.render(covered, LEFT, TOP,
                Component.translatable("screen.voidcraft.tactical_console.title"),
                true, 0, worstCase(locks), locks, 0L, CONFIG, false);
        assertTrue(covered.rows.isEmpty(), "no lock row under a covering page");
        for (TacticalSection.Id id : TacticalSection.Id.values()) {
            if (id != TacticalSection.Id.ALERTS) {
                assertFalse(covered.drew(id.titleKey()), id + " heading under a covering page");
            }
        }
        assertEquals(1, covered.panels.size(), "the panel itself is still drawn");
        Recorder shown = render(worstCase(locks), locks, true, 0, CONFIG);
        assertEquals(1, shown.rows.size(), "the Sections page still draws the lock row");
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
    @DisplayName("text alternatives cue exactly the values whose state is not normal, and nothing else")
    void textAlternativesCueEveryNonNormalValue() {
        AccessibilityConfig off = new AccessibilityConfig(false, false, false, 1.0, false, false);
        int normal = ConsolePalette.stateArgb(ConsoleState.NORMAL, CONFIG);
        for (TacticalConsoleView view : representative()) {
            Recorder cued = render(view, tracker(), true, 3, CONFIG);
            List<Drawn> values = cued.lines.stream().filter(line -> line.role() == ConsoleTypography.VALUE).toList();
            for (Drawn value : values) {
                boolean hasCue = value.keys().stream().anyMatch(key -> key.startsWith("voidcraft.console.state."));
                assertEquals(value.color() != normal, hasCue, "cue iff not normal: " + value);
            }
            Recorder plain = render(view, tracker(), true, 3, off);
            assertTrue(plain.lines.stream().noneMatch(line -> line.keys().stream()
                    .anyMatch(key -> key.startsWith("voidcraft.console.state."))), "no cue when they are off");
        }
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
                TacticalConsolePanel.weaponCycleSlot(), TacticalConsolePanel.fireAllSlot(),
                TacticalConsolePanel.launcherCycleSlot(),
                TacticalConsolePanel.pointDefenseSlot(0), TacticalConsolePanel.pointDefenseSlot(1),
                TacticalConsolePanel.pointDefenseSlot(2), TacticalConsolePanel.designateSlot(),
                TacticalConsolePanel.releaseSlot(), TacticalConsolePanel.plotSlot(),
                TacticalConsolePanel.plotPageSlot(), TacticalConsolePanel.shieldColourSlot(),
                TacticalConsolePanel.engageSlot(), TacticalConsolePanel.shieldPowerSlot()));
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
    @DisplayName("ADR-0078: the View keeps its keys on one row at its foot that never moves, the read-out above it")
    void theViewsKeysStayClearOfItsReadout() {
        // The first live capture of a lock from the View: the keys stayed at their panel rows and the read-out,
        // growing up from the bottom, ran under them — the designation keys lay across its first line.
        List<TacticalConsolePanel.Slot> row = TacticalConsolePanel.viewRowSlots();
        assertEquals(9, row.size(), "designate, release, zoom, view; fire, cycle, all, launch, cycle");
        for (int a = 0; a < row.size(); a++) {
            TacticalConsolePanel.Slot slot = row.get(a);
            assertTrue(slot.x() >= 0 && slot.x() + slot.width() <= TacticalConsolePanel.WIDTH, slot.toString());
            for (int b = a + 1; b < row.size(); b++) {
                TacticalConsolePanel.Slot other = row.get(b);
                assertFalse(slot.x() < other.x() + other.width() && other.x() < slot.x() + slot.width(),
                        "on one row, " + slot + " would overlap " + other);
            }
        }
        int panelTop = (360 - TacticalConsolePanel.HEIGHT) / 2;
        int liveReadoutTop = 360 - 8 - 4 * TacticalConsolePanel.VIEW_LINE - 3;
        assertTrue(panelTop + TacticalConsolePanel.designateSlot().y() + TacticalConsolePanel.BUTTON_HEIGHT
                > liveReadoutTop, "the fault: at the panel's row, Next target lay across the live four-line read-out");
        for (int guiHeight : new int[] {240, 266, 270, 300, 360, 405, 480, 540, 1080}) {
            TacticalConsolePanel.ViewFoot empty = TacticalConsolePanel.viewFoot(guiHeight, 0);
            assertTrue(empty.rowY() + TacticalConsolePanel.BUTTON_HEIGHT < guiHeight, "the row is on the screen");
            // The fullest read-out: five target lines, through-the-hull, the zoom and the firing feedback.
            for (int lines = 1; lines <= 8; lines++) {
                TacticalConsolePanel.ViewFoot foot = TacticalConsolePanel.viewFoot(guiHeight, lines);
                String what = guiHeight + " px, " + lines + " lines: " + foot;
                assertEquals(empty.rowY(), foot.rowY(), "the row stays put as lines come and go, " + what);
                assertEquals(empty.readoutBottom(), foot.readoutBottom(), "the read-out stands on the row, " + what);
                assertTrue(foot.readoutBottom() + TacticalConsolePanel.VIEW_ROW_GAP <= foot.rowY(),
                        "no read-out line reaches a key, " + what);
                assertEquals(foot.firstLineY() + lines * TacticalConsolePanel.VIEW_LINE
                        + TacticalConsolePanel.VIEW_READOUT_PAD, foot.readoutBottom(), "every line is inside, " + what);
                assertEquals(foot.firstLineY() - TacticalConsolePanel.VIEW_READOUT_PAD, foot.readoutTop(), what);
                assertEquals(TacticalConsolePanel.VIEW_LINE,
                        TacticalConsolePanel.viewFoot(guiHeight, lines - 1).readoutTop() - foot.readoutTop(),
                        "a line more raises only the read-out's top, " + what);
            }
        }
    }

    @Test
    @DisplayName("every command button's widest label is drawn whole in Minecraft's own font, never scrolled")
    void everyButtonLabelFitsItsButton() {
        VanillaFontWidths font = VanillaFontWidths.load();
        assertEquals(52, font.width("Launch L1"), "the measured font is the game's: 'Launch L1' is 52 pixels");
        List<String> misfits = new ArrayList<>();
        for (int slot = 1; slot <= BridgeStationBlockEntity.TACTICAL_WEAPON_SLOTS; slot++) {
            fit(font, TacticalConsolePanel.fireSlot(),
                    Component.translatable("voidcraft.tactical.fire_slot", slot), misfits);
        }
        for (int slot = 1; slot <= BridgeStationBlockEntity.TACTICAL_LAUNCHER_SLOTS; slot++) {
            fit(font, TacticalConsolePanel.launchSlot(),
                    Component.translatable("voidcraft.tactical.launch_slot", slot), misfits);
        }
        fit(font, TacticalConsolePanel.weaponCycleSlot(), Component.translatable("voidcraft.tactical.cycle"), misfits);
        fit(font, TacticalConsolePanel.launcherCycleSlot(), Component.translatable("voidcraft.tactical.cycle"),
                misfits);
        fit(font, TacticalConsolePanel.fireAllSlot(), Component.translatable("voidcraft.tactical.fire_all"), misfits);
        String[] modes = {"off", "auto", "manual"};
        for (int index = 0; index < modes.length; index++) {
            fit(font, TacticalConsolePanel.pointDefenseSlot(index),
                    Component.translatable("voidcraft.tactical.point_defense.button." + modes[index]), misfits);
        }
        fit(font, TacticalConsolePanel.designateSlot(), Component.translatable("voidcraft.tactical.designate_next"),
                misfits);
        fit(font, TacticalConsolePanel.releaseSlot(), Component.translatable("voidcraft.tactical.release_target"),
                misfits);
        // ADR-0119's page tabs: every tabbed page's name, whole, in its own tab.
        for (TacticalPage page : TacticalPage.TABBED) {
            fit(font, TacticalConsolePanel.tabSlot(page.ordinal()), Component.translatable(page.nameKey()), misfits);
        }
        // ADR-0152 Amendment 16: the Windows page's way in from the Banks page, and its way back.
        fit(font, TacticalBanksPanel.windowsSlot(), Component.translatable("voidcraft.tactical.window.page_key"),
                misfits);
        fit(font, TacticalBanksPanel.windowsSlot(), Component.translatable("voidcraft.tactical.window.back"),
                misfits);
        for (int zoom = ViewZoom.minimum(); zoom <= ViewZoom.maximum(); zoom = ViewZoom.in(zoom)) {
            fit(font, TacticalConsolePanel.plotSlot(), Component.translatable(OverlayKeys.ZOOM, zoom), misfits);
            if (zoom == ViewZoom.maximum()) {
                break;
            }
        }
        for (String key : List.of("voidcraft.tactical.plot.page", "voidcraft.tactical.view.show",
                "voidcraft.tactical.view.hide")) {
            fit(font, TacticalConsolePanel.viewSlot(), Component.translatable(key), misfits);
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            fit(font, TacticalConsolePanel.overchargeSlot(region, false),
                    Component.translatable("voidcraft.tactical.overcharge.nominal_short"), misfits);
            fit(font, TacticalConsolePanel.overchargeSlot(region, true),
                    Component.translatable("voidcraft.tactical.overcharge.boost_short"), misfits);
        }
        for (ShieldColour colour : ShieldColour.values()) {
            fit(font, TacticalConsolePanel.shieldColourSlot(), Component.translatable(ShieldColourControl.LABEL_KEY,
                    Component.translatable(ShieldColourControl.nameKey(colour))), misfits);
        }
        fit(font, TacticalConsolePanel.shieldColourSlot(), Component.translatable(ShieldColourControl.LABEL_KEY,
                Component.translatable(ShieldColourControl.UNKNOWN_KEY)), misfits);
        for (String key : List.of(ShieldPowerControl.OFF_LABEL_KEY, ShieldPowerControl.ON_LABEL_KEY)) {
            fit(font, TacticalConsolePanel.shieldPowerSlot(), Component.translatable(key), misfits);
        }
        // ADR-0087: ENGAGE ALL, and DISENGAGE while it runs.
        fit(font, TacticalConsolePanel.engageSlot(), Component.translatable("voidcraft.tactical.engage_all"), misfits);
        fit(font, TacticalConsolePanel.engageSlot(), Component.translatable("voidcraft.tactical.disengage"), misfits);
        assertTrue(misfits.isEmpty(), "labels that would scroll inside their buttons: " + misfits);

        TacticalConsolePanel.Slot last = TacticalConsolePanel.pointDefenseSlot(2);
        assertTrue(last.x() + last.width() <= TacticalConsolePanel.RIGHT_X + TacticalConsolePanel.COLUMN_WIDTH,
                "the command bar ends inside the right column");
    }

    private static void fit(VanillaFontWidths font, TacticalConsolePanel.Slot slot, Component label,
            List<String> misfits) {
        String text = resolve(label);
        if (!font.fits(text, slot.width())) {
            misfits.add("'" + text + "' is " + font.width(text) + " px in a " + slot.width() + " px button");
        }
    }

    @Test
    @DisplayName("Issue #164's plot view covers every section, and its content ends above every command button")
    void thePlotViewFits() {
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        int legendRight = ContactPlotPanel.LEGEND_X + ContactPlotPanel.LEGEND_WIDTH;
        assertTrue(region.x() >= 0 && region.x() + region.width() <= TacticalConsolePanel.WIDTH, region.toString());
        assertTrue(legendRight <= region.width(), "the legend ends at " + legendRight + " in " + region);
        assertTrue(ContactPlotPanel.PLOT_HEIGHT <= region.height(), region.toString());
        assertTrue(ContactPlotPanel.MAX_LEGEND_LINES * ContactPlotPanel.LINE <= region.height(),
                "a full legend page fits: " + region);
        List<TacticalConsolePanel.Slot> live = List.of(
                TacticalConsolePanel.fireSlot(), TacticalConsolePanel.launchSlot(),
                TacticalConsolePanel.weaponCycleSlot(), TacticalConsolePanel.fireAllSlot(),
                TacticalConsolePanel.launcherCycleSlot(),
                TacticalConsolePanel.pointDefenseSlot(0), TacticalConsolePanel.pointDefenseSlot(1),
                TacticalConsolePanel.pointDefenseSlot(2), TacticalConsolePanel.designateSlot(),
                TacticalConsolePanel.releaseSlot(), TacticalConsolePanel.plotSlot(),
                TacticalConsolePanel.plotPageSlot());
        int contentBottom = region.y() + Math.max(ContactPlotPanel.PLOT_HEIGHT,
                ContactPlotPanel.MAX_LEGEND_LINES * ContactPlotPanel.LINE);
        for (TacticalConsolePanel.Slot slot : live) {
            assertTrue(slot.y() >= contentBottom,
                    slot + " stays clear of the plot's content, which ends at " + contentBottom);
        }
        for (TacticalConsolePanel.Box box : TacticalConsolePanel.BOXES) {
            assertTrue(box.y() >= region.y() && box.bottom() <= region.y() + region.height(),
                    box.id() + " is covered by the plot view, so none of it shows through");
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

    // ------------------------------------------------------------------ representative states

    private static ContactProjection contact(ScanTier tier) {
        List<DisclosedField> fields = new ArrayList<>(List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(15, 16)),
                new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(1, 2)),
                new DisclosedField(KnowledgeField.IFF_RELATION, new DisclosedValue.Bucket(3, 4)),
                new DisclosedField(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(15, 16))));
        if (tier == ScanTier.BASIC) {
            fields = List.of(
                    new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                    new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(3, 4)),
                    new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(3, 4)),
                    new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(3, 4)),
                    new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(1, 2)));
        }
        return new ContactProjection(new ContactToken(TARGET), ContactState.TRACKED, tier, new Confidence(300),
                1200, Provenance.OWN_SENSORS, Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS), fields);
    }

    private static ScienceProjection report(ScanTier tier, InterferenceBand band, boolean subsystem) {
        ContactProjection contact = contact(tier);
        TargetSolutionProjection solution = subsystem
                ? new TargetSolutionProjection(contact.token(), tier, 1000, 1200, OptionalInt.of(2),
                        Optional.of(dev.voidcraft.model.sensor.SubsystemClass.SHIELD_EMITTER), true)
                : new TargetSolutionProjection(contact.token(), tier, 1000, 1200, OptionalInt.empty(),
                        Optional.empty(), false);
        return new ScienceProjection(new KnowledgeProjection(1L, List.of(contact)),
                List.of(new ScanProgressProjection(contact.token(), tier, ScanTier.DEEP, 990, 4, 5)),
                Optional.of(solution), List.of(), band,
                Optional.of(new dev.voidcraft.contract.pointdefense.PointDefenseProjection(1, 2, 3)));
    }

    private static TacticalConsoleView targeted(ScanTier tier) {
        return TacticalConsolePresentation.viewOf(Optional.of(report(tier, InterferenceBand.NONE, false)), List.of(),
                Optional.of(readout(AlertLevel.NOMINAL, 0)), Optional.of(complement(false)));
    }

    /** Two launchers, one reloading; three weapons cycling, overheated and unpowered; every region short. */
    private static TacticalReadinessProjection complement(boolean hot) {
        List<WeaponMountReadiness> weapons = List.of(
                new WeaponMountReadiness(1, WeaponKind.SPINAL, Optional.of(WeaponFaultCode.ON_COOLDOWN), 1000, 1000,
                        PowerFeed.SHORT, hot ? ThermalAlarmLevel.DAMAGING : ThermalAlarmLevel.NOMINAL,
                        hot ? 2000 : 0, 3),
                new WeaponMountReadiness(2, WeaponKind.SPINAL, Optional.of(WeaponFaultCode.OVERHEATED), 1000, 1000,
                        PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, 2000, 0),
                new WeaponMountReadiness(3, WeaponKind.BEAM, Optional.of(WeaponFaultCode.INSUFFICIENT_CHARGE), 150,
                        250, PowerFeed.UNFED, ThermalAlarmLevel.WARNING, 650, 0));
        List<LauncherReadiness> launchers = List.of(
                new LauncherReadiness(1, MunitionKind.TORPEDO, Optional.of(LauncherFaultCode.ON_COOLDOWN),
                        PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, 2000, 5,
                        Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 3, 4, 10, true))),
                new LauncherReadiness(2, MunitionKind.MISSILE, Optional.of(LauncherFaultCode.MAGAZINE_EMPTY),
                        PowerFeed.UNFED, ThermalAlarmLevel.CRITICAL, 1000, 0,
                        Optional.of(new MagazineReadiness(MunitionKind.MISSILE, 0, 12, 3, true))));
        List<PointDefenseMountReadiness> pointDefense = List.of(
                new PointDefenseMountReadiness(1, PointDefenseMode.AUTO, true, true, PowerFeed.SHORT,
                        ThermalAlarmLevel.WARNING, 900),
                new PointDefenseMountReadiness(2, PointDefenseMode.AUTO, false, false, PowerFeed.IDLE,
                        ThermalAlarmLevel.NOMINAL, 0));
        return new TacticalReadinessProjection(weapons, 0, launchers, 0, pointDefense, 0);
    }

    private static TacticalConsoleView underFire() {
        LockTracker locks = tracker(
                new LockRow(new ContactToken(TARGET), LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000,
                        InterferenceBand.SEVERE),
                new LockRow(new ContactToken(9L), LockState.ACQUIRING, LockCause.PROGRESS, 0, 400,
                        InterferenceBand.SEVERE));
        return TacticalConsolePresentation.viewOf(Optional.of(report(ScanTier.DEEP, InterferenceBand.SEVERE, true)),
                readouts(locks), Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.of(complement(true)));
    }

    private static List<TacticalConsoleView> representative() {
        return List.of(empty(), targeted(ScanTier.BASIC), targeted(ScanTier.BETTER), targeted(ScanTier.DEEP),
                underFire());
    }

    @Test
    @DisplayName("in every representative state each row fits its place whole, and the decisive rows are drawn")
    void representativeStatesFitWithoutCutting() {
        for (TacticalConsoleView view : representative()) {
            for (AccessibilityConfig config : List.of(CONFIG,
                    new AccessibilityConfig(false, false, false, 1.0, true, false))) {
                Recorder recorder = render(view, tracker(), true, 3, config);
                assertTrue(recorder.clipped.isEmpty(), "cut short: " + recorder.clipped);
                assertTrue(recorder.lines.stream().noneMatch(line -> line.keys().contains(
                        TacticalConsolePanel.MORE_ROWS_KEY) && line.y() > TOP + TacticalConsolePanel.ALERT_LINE_Y),
                        "no section hides a row in a representative state");
            }
        }
        Recorder fire = render(underFire(), tracker(), true, 3, CONFIG);
        assertTrue(fire.drew("voidcraft.tactical.target.solution"), "the solution is always on screen");
        assertTrue(fire.drew("voidcraft.ewar.band.severe"), "severe jamming is always on screen");
        assertEquals(2, fire.count("voidcraft.tactical.ordnance.launcher"), "both launchers are drawn");
        assertEquals(3, fire.count("voidcraft.tactical.weapons.mount"), "all three weapons are drawn");
        assertTrue(fire.drew("voidcraft.tactical.target_shields.frequency"), "the role-gated UNKNOWN is visible");
    }

    @Test
    @DisplayName("each own-shield row is on the row of its own overcharge buttons, whatever it says")
    void shieldRowsLineUpWithTheirButtons() {
        for (TacticalConsoleView view : List.of(underFire(), targeted(ScanTier.BETTER))) {
            Recorder recorder = render(view, tracker(), true, 3, CONFIG);
            for (ShieldRegion region : ShieldRegion.values()) {
                String key = "voidcraft.tactical.region_short." + region.name().toLowerCase(java.util.Locale.ROOT);
                Drawn label = recorder.lines.stream().filter(line -> line.keys().equals(List.of(key))
                        && line.role() == ConsoleTypography.LABEL).findFirst()
                        .orElseThrow(() -> new AssertionError(key));
                assertEquals(TOP + TacticalConsolePanel.overchargeSlot(region, false).y(), label.y(), key);
            }
        }
    }

    @Test
    @DisplayName("no text is drawn under a command button or across the lock indicator")
    void textAvoidsButtonsAndTheLockRow() {
        List<TacticalConsolePanel.Slot> slots = new ArrayList<>(List.of(
                TacticalConsolePanel.fireSlot(), TacticalConsolePanel.launchSlot(),
                TacticalConsolePanel.weaponCycleSlot(), TacticalConsolePanel.fireAllSlot(),
                TacticalConsolePanel.launcherCycleSlot(),
                TacticalConsolePanel.pointDefenseSlot(0), TacticalConsolePanel.pointDefenseSlot(1),
                TacticalConsolePanel.pointDefenseSlot(2), TacticalConsolePanel.designateSlot(),
                TacticalConsolePanel.releaseSlot(), TacticalConsolePanel.plotSlot(),
                TacticalConsolePanel.plotPageSlot(), TacticalConsolePanel.shieldColourSlot(),
                TacticalConsolePanel.engageSlot(), TacticalConsolePanel.shieldPowerSlot()));
        for (ShieldRegion region : ShieldRegion.values()) {
            slots.add(TacticalConsolePanel.overchargeSlot(region, false));
            slots.add(TacticalConsolePanel.overchargeSlot(region, true));
        }
        LockTracker locks = tracker(
                new LockRow(new ContactToken(TARGET), LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000,
                        InterferenceBand.SEVERE),
                new LockRow(new ContactToken(9L), LockState.LOCKED, LockCause.SUSTAINED, 800, 1000,
                        InterferenceBand.NONE));
        TacticalConsoleView view = TacticalConsolePresentation.viewOf(
                Optional.of(report(ScanTier.DEEP, InterferenceBand.SEVERE, true)), readouts(locks),
                Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.of(complement(true)));
        Recorder recorder = render(view, locks, true, 3, CONFIG);
        assertEquals(1, recorder.rows.size());
        Row lock = recorder.rows.get(0);
        for (Drawn line : recorder.lines) {
            for (TacticalConsolePanel.Slot slot : slots) {
                boolean overlap = line.x() < LEFT + slot.x() + slot.width() && LEFT + slot.x() < line.x() + line.width()
                        && line.y() < TOP + slot.y() + TacticalConsolePanel.BUTTON_HEIGHT
                        && TOP + slot.y() < line.y() + 8;
                assertFalse(overlap, line + " is under " + slot);
            }
            boolean onLock = line.x() < lock.x() + 184 && lock.x() < line.x() + line.width()
                    && line.y() < lock.y() + TacticalConsolePanel.LOCK_CONTENT && lock.y() < line.y() + 8;
            assertFalse(onLock, line + " is drawn across the lock indicator");
        }
    }

    @Test
    @DisplayName("ADR-0063 D13: the shield colour control sits on the title row, above the plot view, and fits")
    void theShieldColourControlFitsTheTitleRow() {
        TacticalConsolePanel.Slot slot = TacticalConsolePanel.shieldColourSlot();
        assertEquals(TacticalConsolePanel.TITLE_Y, slot.y(), "it shares the title row with the ship's condition");
        assertEquals(TacticalConsolePanel.WIDTH - TacticalConsolePanel.PAD, slot.x() + slot.width(),
                "at its right end, inside the border");
        assertTrue(slot.y() + TacticalConsolePanel.BUTTON_HEIGHT <= TacticalConsolePanel.plotRegion().y(),
                "the plot view never covers it, so it stays live while the plot is open");
        for (ShieldColour colour : ShieldColour.values()) {
            String label = resolve(Component.translatable(ShieldColourControl.LABEL_KEY,
                    Component.translatable(ShieldColourControl.nameKey(colour))));
            assertTrue(label.length() * GLYPH + 4 <= slot.width(), label + " fits its button");
        }
        String unknown = resolve(Component.translatable(ShieldColourControl.LABEL_KEY,
                Component.translatable(ShieldColourControl.UNKNOWN_KEY)));
        assertTrue(unknown.length() * GLYPH + 4 <= slot.width(), unknown + " fits its button");
    }

    @Test
    @DisplayName("a condition that would run into the title row's controls is cut short before them")
    void theConditionStopsShortOfTheShieldColourControl() {
        LockTracker locks = tracker();
        TacticalConsoleView view = TacticalConsolePresentation.viewOf(Optional.empty(), List.of(),
                Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.empty());
        Recorder recorder = new Recorder();
        // A title this wide pushes the condition right up to the controls, which a real one never does.
        Component wideTitle = Component.literal("T".repeat(36));
        TacticalConsolePanel.render(recorder, LEFT, TOP, wideTitle, true, 3, view, locks, 0L, CONFIG);
        // ADR-0087: the ENGAGE ALL key is the first control on the row, left of the shield colour control.
        TacticalConsolePanel.Slot slot = TacticalConsolePanel.engageSlot();
        boolean sawCondition = false;
        for (Drawn line : recorder.lines) {
            if (line.y() != TOP + TacticalConsolePanel.TITLE_Y || line.text().equals(wideTitle.getString())) {
                continue;
            }
            sawCondition = true;
            assertTrue(line.x() + line.width() <= LEFT + slot.x(), line + " runs under the shield ON/OFF key");
        }
        assertTrue(sawCondition, "the condition is still drawn, cut short");
    }

    @Test
    @DisplayName("ADR-0087: the ENGAGE ALL key sits on the title row before the shield colour control, and the"
            + " condition stops short of it")
    void theEngageKeySitsOnTheTitleRow() {
        TacticalConsolePanel.Slot engage = TacticalConsolePanel.engageSlot();
        TacticalConsolePanel.Slot colour = TacticalConsolePanel.shieldColourSlot();
        assertEquals(TacticalConsolePanel.TITLE_Y, engage.y(), "on the title row, on every page");
        assertTrue(engage.x() + engage.width() < colour.x(), "left of the shield colour control, not on it");
        assertTrue(engage.y() + TacticalConsolePanel.BUTTON_HEIGHT <= TacticalConsolePanel.plotRegion().y(),
                "above the plot, so it stays live on every page");
        LockTracker locks = tracker();
        TacticalConsoleView view = TacticalConsolePresentation.viewOf(Optional.empty(), List.of(),
                Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.empty());
        Recorder recorder = new Recorder();
        Component wideTitle = Component.literal("T".repeat(40));
        TacticalConsolePanel.render(recorder, LEFT, TOP, wideTitle, true, 3, view, locks, 0L, CONFIG);
        for (Drawn line : recorder.lines) {
            if (line.y() == TOP + TacticalConsolePanel.TITLE_Y && !line.text().equals(wideTitle.getString())) {
                assertTrue(line.x() + line.width() <= LEFT + engage.x(), line + " runs under the ENGAGE ALL key");
            }
        }
    }

    @Test
    @DisplayName("ADR-0087: ENGAGE ALL's line leads the alert band in words, and the alerts follow it")
    void theEngageLineLeadsTheAlertBand() {
        LockTracker locks = tracker();
        TacticalConsoleView view = TacticalConsolePresentation.viewOf(Optional.empty(), List.of(),
                Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.empty());
        Component words = Component.translatable("voidcraft.tactical.engage.engaging", "62", "1", "2");
        Recorder recorder = new Recorder();
        TacticalConsolePanel.render(recorder, LEFT, TOP, Component.literal("Tactical console"), true, 3, view, locks,
                0L, CONFIG, true, Optional.of(new TacticalConsolePanel.EngageLine(words, ConsoleState.CRITICAL)));
        int bandY = TOP + TacticalConsolePanel.ALERT_LINE_Y;
        Drawn engage = recorder.lines.stream().filter(line -> line.text().equals(resolve(words))).findFirst()
                .orElseThrow(() -> new AssertionError("the line is drawn: " + recorder.lines));
        assertEquals(bandY, engage.y(), "on the alert band's row");
        assertEquals(LEFT + TacticalConsolePanel.LEFT_X, engage.x(), "at its head");
        assertTrue(resolve(words).startsWith("ENGAGE ALL: engaging at 62 m"), resolve(words));
        for (Drawn line : recorder.lines) {
            if (line.y() == bandY && line != engage) {
                assertTrue(line.x() >= engage.x() + engage.width(), line + " is drawn over the ENGAGE ALL line");
            }
        }
        Recorder quiet = new Recorder();
        TacticalConsolePanel.render(quiet, LEFT, TOP, Component.literal("Tactical console"), true, 3, view, locks,
                0L, CONFIG);
        assertTrue(quiet.lines.stream().noneMatch(line -> line.text().startsWith("ENGAGE ALL")),
                "a ship that never engaged shows nothing");
    }

    @Test
    void aLongEngageLineStopsShortOfThePageTabs() {
        // ADR-0135's fourth tab narrowed the band: a long end reason is cut short rather than run under the tabs.
        LockTracker locks = tracker();
        TacticalConsoleView view = TacticalConsolePresentation.viewOf(Optional.empty(), List.of(),
                Optional.of(readout(AlertLevel.CRITICAL, 4)), Optional.empty());
        Component words = Component.translatable("voidcraft.tactical.engage.ended",
                "target lost from her sensors, holding station while the crew decide what to do next");
        Recorder recorder = new Recorder();
        TacticalConsolePanel.render(recorder, LEFT, TOP, Component.literal("Tactical console"), true, 3, view, locks,
                0L, CONFIG, true, Optional.of(new TacticalConsolePanel.EngageLine(words, ConsoleState.CRITICAL)));
        int bandY = TOP + TacticalConsolePanel.ALERT_LINE_Y;
        int tabs = LEFT + TacticalConsolePanel.tabSlot(0).x();
        Drawn engage = recorder.lines.stream().filter(line -> line.y() == bandY && line.text().startsWith("ENGAGE"))
                .findFirst().orElseThrow(() -> new AssertionError("the line is drawn: " + recorder.lines));
        assertTrue(engage.x() + engage.width() <= tabs, engage + " runs under the page tabs at x=" + tabs);
    }
}

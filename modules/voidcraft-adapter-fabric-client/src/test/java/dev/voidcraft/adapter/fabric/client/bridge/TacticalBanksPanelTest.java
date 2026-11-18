package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TacticalBanksPresentation;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ContactToken;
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
import java.util.OptionalDouble;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): the Banks page's layout audit. Every key lies inside the panel and inside the
 * region the page covers, no key overlaps another or any key that stays live beside the page, every key's
 * label is drawn whole in Minecraft's own font, and at the widest a hull can report — 24 banks, full
 * mount lists, the longest words — no text is cut short, leaves its place, or lies under a key.
 */
class TacticalBanksPanelTest {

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
            throw new AssertionError("the Banks page draws no lock row");
        }
    }

    private record Drawn(String text, int x, int y, int width) {
    }

    // -------------------------------------------------------------------------------- slots

    private static List<TacticalConsolePanel.Slot> bigKeys() {
        List<TacticalConsolePanel.Slot> slots = new ArrayList<>(List.of(
                TacticalBanksPanel.fireAllBearingSlot(), TacticalBanksPanel.phasersSlot(),
                TacticalBanksPanel.torpedoSalvoSlot(),
                TacticalBanksPanel.pointDefenseAutoSlot(), TacticalBanksPanel.pointDefenseOffSlot(),
                TacticalBanksPanel.pursueSlot(), TacticalBanksPanel.nullstarSlot(), TacticalBanksPanel.windowsSlot(),
                TacticalBanksPanel.barrageSlot(), TacticalBanksPanel.nullstarAutoSlot()));
        for (int row = 0; row < TacticalBanksPanel.BANK_ROWS; row++) {
            slots.add(TacticalBanksPanel.bankFireSlot(row));
        }
        for (int row = 0; row < TacticalBanksPanel.MOUNT_ROWS; row++) {
            slots.add(TacticalBanksPanel.mountFireSlot(row));
        }
        return slots;
    }

    private static List<TacticalConsolePanel.Slot> smallKeys() {
        return List.of(TacticalBanksPanel.bankPageSlot(), TacticalBanksPanel.mountPageSlot());
    }

    /** The keys that stay live beside the Banks page: the title row, the designation row, the command bar. */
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
        bigKeys().forEach(slot -> keys.add(new Key(slot, TacticalBanksPanel.BIG_BUTTON_HEIGHT)));
        smallKeys().forEach(slot -> keys.add(new Key(slot, TacticalConsolePanel.BUTTON_HEIGHT)));
        return keys;
    }

    @Test
    @DisplayName("every Banks key lies inside the region the page covers, and none overlaps another or a live key")
    void keysFitTheRegionAndDoNotOverlap() {
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        List<Key> keys = pageKeys();
        for (Key key : keys) {
            assertTrue(key.slot().x() >= region.x()
                    && key.slot().x() + key.slot().width() <= region.x() + region.width(),
                    key + " leaves the page's width");
            assertTrue(key.slot().y() >= region.y() && key.slot().y() + key.height() <= region.y() + region.height(),
                    key + " leaves the page's height");
            assertTrue(key.slot().x() + key.slot().width() <= TacticalConsolePanel.WIDTH - TacticalConsolePanel.PAD,
                    key + " crosses the border");
        }
        List<Key> all = new ArrayList<>(keys);
        besideKeys().forEach(slot -> all.add(new Key(slot, TacticalConsolePanel.BUTTON_HEIGHT)));
        for (int a = 0; a < all.size(); a++) {
            for (int b = a + 1; b < all.size(); b++) {
                assertFalse(all.get(a).overlaps(all.get(b)), all.get(a) + " overlaps " + all.get(b));
            }
        }
    }

    @Test
    @DisplayName("every Banks key's label is drawn whole in Minecraft's own font, never scrolled")
    void labelsFitTheirKeys() {
        List<String> misfits = new ArrayList<>();
        fit(TacticalBanksPanel.fireAllBearingSlot(), "voidcraft.tactical.banks.fire_all_bearing", misfits);
        fit(TacticalBanksPanel.phasersSlot(), "voidcraft.tactical.banks.phasers", misfits);
        fit(TacticalBanksPanel.torpedoSalvoSlot(), "voidcraft.tactical.banks.torpedo_salvo", misfits);
        fit(TacticalBanksPanel.pointDefenseAutoSlot(), "voidcraft.tactical.banks.pd_auto_all", misfits);
        fit(TacticalBanksPanel.pointDefenseOffSlot(), "voidcraft.tactical.banks.pd_off_all", misfits);
        // ADR-0106: PURSUE & DESTROY, and DISENGAGE while a pursuit runs.
        fit(TacticalBanksPanel.pursueSlot(), "voidcraft.tactical.pursue", misfits);
        fit(TacticalBanksPanel.pursueSlot(), "voidcraft.tactical.disengage", misfits);
        fit(TacticalBanksPanel.nullstarSlot(), "voidcraft.tactical.banks.nullstar", misfits);
        fit(TacticalBanksPanel.nullstarAutoSlot(), "voidcraft.tactical.banks.nullstar_auto.on", misfits);
        fit(TacticalBanksPanel.nullstarAutoSlot(), "voidcraft.tactical.banks.nullstar_auto.off", misfits);
        fit(TacticalBanksPanel.barrageSlot(), "voidcraft.tactical.banks.barrage", misfits);
        fit(TacticalBanksPanel.bankFireSlot(0), "voidcraft.tactical.banks.fire", misfits);
        fit(TacticalBanksPanel.mountFireSlot(0), "voidcraft.tactical.banks.fire", misfits);
        int bankPages = TacticalBanksPanel.pages(WeaponBank.COUNT, TacticalBanksPanel.BANK_ROWS);
        int mountPages = TacticalBanksPanel.pages(TacticalReadinessProjection.MAXIMUM_WEAPONS
                + TacticalReadinessProjection.MAXIMUM_LAUNCHERS, TacticalBanksPanel.MOUNT_ROWS);
        String bankPage = resolve(Component.translatable("voidcraft.tactical.banks.page", bankPages, bankPages));
        String mountPage = resolve(Component.translatable("voidcraft.tactical.banks.page", mountPages, mountPages));
        if (!FONT.fits(bankPage, TacticalBanksPanel.bankPageSlot().width())) {
            misfits.add(bankPage);
        }
        if (!FONT.fits(mountPage, TacticalBanksPanel.mountPageSlot().width())) {
            misfits.add(mountPage);
        }
        assertTrue(misfits.isEmpty(), "labels that would scroll inside their keys: " + misfits);
    }

    private static void fit(TacticalConsolePanel.Slot slot, String key, List<String> misfits) {
        String text = resolve(Component.translatable(key));
        if (!FONT.fits(text, slot.width())) {
            misfits.add("'" + text + "' is " + FONT.width(text) + " px in a " + slot.width() + " px key");
        }
    }

    @Test
    @DisplayName("at the widest a hull reports, nothing is cut short, leaves the page or lies under a key")
    void theWidestPageFits() {
        TacticalBanksView view = widest();
        int bankPages = TacticalBanksPanel.pages(view.banks().size(), TacticalBanksPanel.BANK_ROWS);
        int mountPages = TacticalBanksPanel.pages(view.mounts().size(), TacticalBanksPanel.MOUNT_ROWS);
        assertEquals(3, bankPages, "24 banks take three pages");
        assertEquals(3, mountPages, "16 weapons and 8 tubes take three pages");
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        List<String> bankNames = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            Recorder recorder = new Recorder();
            TacticalBanksPanel.render(recorder, LEFT, TOP, view, page, page, AccessibilityConfig.defaults());
            assertTrue(recorder.clipped.isEmpty(), "cut short on page " + page + ": " + recorder.clipped);
            for (Drawn line : recorder.lines) {
                assertTrue(line.x() >= LEFT + region.x()
                        && line.x() + line.width() <= LEFT + region.x() + region.width(), line + " leaves the page");
                assertTrue(line.y() >= TOP + region.y() && line.y() + 8 <= TOP + region.y() + region.height(),
                        line + " leaves the page");
                for (Key key : pageKeys()) {
                    assertFalse(key.under(line), line + " is under " + key);
                }
            }
            for (Drawn line : recorder.lines) {
                if (line.x() == LEFT + TacticalBanksPanel.BANKS_X + TacticalBanksPanel.BANK_COLUMNS[1]
                        && line.y() >= TOP + TacticalBanksPanel.ROWS_Y) {
                    bankNames.add(line.text());
                }
            }
            assertNoOverlap(recorder.lines);
        }
        assertEquals(WeaponBank.COUNT, bankNames.size(), "every bank is drawn once across the pages");
        assertEquals(WeaponBank.COUNT, bankNames.stream().distinct().count());
    }

    @Test
    @DisplayName("with text alternatives off and the colour-safe palette, the widest page still fits in place")
    void withoutCuesTheWidestPageStillFits() {
        AccessibilityConfig plain = new AccessibilityConfig(false, false, false, 1.0, true, false);
        Recorder recorder = new Recorder();
        TacticalBanksPanel.render(recorder, LEFT, TOP, widest(), 0, 0, plain);
        assertTrue(recorder.clipped.isEmpty(), "cut short: " + recorder.clipped);
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        for (Drawn line : recorder.lines) {
            assertTrue(line.x() + line.width() <= LEFT + region.x() + region.width(), line + " leaves the page");
            for (Key key : pageKeys()) {
                assertFalse(key.under(line), line + " is under " + key);
            }
        }
        assertNoOverlap(recorder.lines);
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

    /** Every bank, every mount row, the longest words each column can hold, a target with a reason. */
    private static TacticalBanksView widest() {
        List<BankReadiness> banks = new ArrayList<>();
        BankHold[] holds = {BankHold.RELOADING, BankHold.COOLING, BankHold.OVERHEATED, BankHold.NO_POWER,
            BankHold.OFFLINE, BankHold.NONE};
        for (WeaponBank bank : WeaponBank.all()) {
            BankHold hold = holds[bank.index() % holds.length];
            int mounts = 255;
            int ready = hold == BankHold.NONE ? mounts : 254;
            int bearing = bank.index() % 4 == 0 ? 0 : 255;
            banks.add(new BankReadiness(bank, mounts, ready, bearing, Math.min(ready, bearing), ComponentGrade.CAPITAL,
                    hold, 2000, BankReadiness.MAXIMUM_SECONDS, bank.family() == BankFamily.LAUNCHER ? 255 : 0));
        }
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(new WeaponMountReadiness(64 - TacticalReadinessProjection.MAXIMUM_WEAPONS + slot,
                    WeaponKind.PHASER_ARRAY, Optional.of(WeaponFaultCode.ON_COOLDOWN), 1000, 1000, PowerFeed.SHORT,
                    ThermalAlarmLevel.DAMAGING, 2000, 99, ComponentGrade.CAPITAL, BankSector.VENTRAL, true));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_LAUNCHERS; slot++) {
            launchers.add(new LauncherReadiness(8 + slot, MunitionKind.TORPEDO,
                    Optional.of(LauncherFaultCode.MAGAZINE_EMPTY), PowerFeed.UNFED, ThermalAlarmLevel.DAMAGING, 2000,
                    3600, Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 0, 255, 3600, true)),
                    ComponentGrade.CAPITAL, BankSector.STARBOARD, true));
        }
        TacticalReadinessProjection report = new TacticalReadinessProjection(weapons, 999, launchers, 999, List.of(), 0,
                true, banks);
        SalvoResult.Bank row = SalvoResult.Bank.empty(WeaponBank.ofIndex(0));
        for (int shot = 0; shot < 60; shot++) {
            row = row.plus(SalvoCount.FIRED);
        }
        for (int shot = 0; shot < 44; shot++) {
            row = row.plus(SalvoCount.HIT).plus(SalvoCount.NOT_BEARING);
        }
        row = row.plus(SalvoCount.OWN_HULL).plus(SalvoCount.OWN_HULL).plus(SalvoCount.COOLING);
        SalvoResult salvo = new SalvoResult(3L, Optional.of(BankSelector.ALL_BEARING), Optional.empty(), List.of(row));
        TargetStatus target = new TargetStatus(TargetStatus.Source.PICTURE, Optional.of(new ContactToken(99_999L)),
                true, Optional.empty(), Optional.empty(), 9, 56, OptionalDouble.empty(), Optional.empty(),
                OptionalDouble.empty(), 0, Optional.empty(), OptionalDouble.empty());
        return TacticalBanksPresentation.viewOf(Optional.of(report), Optional.of(salvo), target);
    }

    // ------------------------------------------------------------------------------ strings

    private static JsonObject lang() {
        try (InputStream stream = TacticalBanksPanelTest.class.getResourceAsStream(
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

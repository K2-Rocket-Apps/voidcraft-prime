package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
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
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): the Banks page says, per bank, READY, NOT BEARING or why it is holding, offers
 * a live FIRE key exactly when the seat's own report says a mount would fire, and words the server's
 * answer to the last bank fire in a gunner's terms.
 */
class TacticalBanksPresentationTest {

    private static final WeaponBank PORT_PHASERS = new WeaponBank(BankFamily.PHASER, BankSector.PORT);
    private static final WeaponBank BOW_TUBES = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
    private static final TargetStatus DESIGNATED = new TargetStatus(TargetStatus.Source.PICTURE,
            Optional.of(new ContactToken(7L)), true, Optional.empty(), Optional.empty(), 0, 3,
            OptionalDouble.empty(), Optional.empty(), OptionalDouble.empty(), 0, Optional.empty(),
            OptionalDouble.empty());

    private static BankReadiness bank(WeaponBank bank, int mounts, int ready, int bearing, BankHold hold, int wait) {
        return new BankReadiness(bank, mounts, ready, bearing, Math.min(ready, bearing), ComponentGrade.CAPITAL,
                hold, 0, wait, bank.family() == BankFamily.LAUNCHER ? 4 : 0);
    }

    private static TacticalReadinessProjection report(boolean targetKnown, BankReadiness... banks) {
        return new TacticalReadinessProjection(List.of(), 0, List.of(), 0, List.of(), 0, targetKnown, List.of(banks));
    }

    private static String keyOf(TacticalReading reading) {
        return reading.text().key();
    }

    @Test
    @DisplayName("a bank reads NOT BEARING, READY, or the reason its mounts are holding")
    void bankStatusWords() {
        assertEquals("voidcraft.tactical.banks.status.not_bearing", keyOf(TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 4, 0, BankHold.NONE, 0), true)));
        assertEquals("voidcraft.tactical.banks.status.ready", keyOf(TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 2, 3, BankHold.COOLING, 2), true)));
        TacticalReading cooling = TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 0, 4, BankHold.COOLING, 3), true);
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.status.cooling_for", 3), cooling.text());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.status.reloading_for", 12),
                TacticalBanksPresentation.bankStatus(bank(BOW_TUBES, 2, 0, 2, BankHold.RELOADING, 12), true).text());
        assertEquals("voidcraft.tactical.banks.status.no_power", keyOf(TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 0, 4, BankHold.NO_POWER, 0), true)));
        assertEquals(ConsoleState.CRITICAL, TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 0, 4, BankHold.OVERHEATED, 0), true).state());
        assertEquals("voidcraft.tactical.banks.status.offline", keyOf(TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 0, 4, BankHold.OFFLINE, 0), true)));
        assertEquals("voidcraft.tactical.banks.status.ready", keyOf(TacticalBanksPresentation.bankStatus(
                bank(PORT_PHASERS, 4, 4, 0, BankHold.NONE, 0), false)), "with no target a ready bank is READY");
    }

    @Test
    @DisplayName("a bank's FIRE key is live exactly when one of its mounts would fire now")
    void bankFireKey() {
        TacticalBanksView.BankRow bearing = TacticalBanksPresentation.bankRow(
                bank(PORT_PHASERS, 4, 3, 2, BankHold.COOLING, 1), true);
        assertTrue(bearing.fire().enabled());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.fire.at_target", 2), bearing.fire().tooltip());
        assertFalse(TacticalBanksPresentation.bankRow(bank(PORT_PHASERS, 4, 4, 0, BankHold.NONE, 0), true)
                .fire().enabled(), "not bearing: nothing would fire");
        TacticalBanksView.BankRow blind = TacticalBanksPresentation.bankRow(
                bank(PORT_PHASERS, 4, 4, 0, BankHold.NONE, 0), false);
        assertTrue(blind.fire().enabled(), "no target: a ready bank fires along its facing");
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.fire.blind", 4), blind.fire().tooltip());
        TacticalBanksView.BankRow tubes = TacticalBanksPresentation.bankRow(
                bank(BOW_TUBES, 2, 2, 0, BankHold.NONE, 0), false);
        assertFalse(tubes.fire().enabled(), "a tube needs a target to launch at");
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.needs_target"), tubes.fire().tooltip());
        TacticalBanksView.BankRow held = TacticalBanksPresentation.bankRow(
                bank(PORT_PHASERS, 4, 0, 4, BankHold.NO_POWER, 0), true);
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.fire.cannot",
                ConsoleText.of("voidcraft.tactical.banks.status.no_power")), held.fire().tooltip());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.bank",
                ConsoleText.of("voidcraft.tactical.banks.sector.port"),
                ConsoleText.of("voidcraft.tactical.banks.family.phaser")), held.name());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.class.capital"), held.glyph());
    }

    @Test
    @DisplayName("FIRE ALL and PHASERS fire at a target or ahead without one; TORPEDOES needs a target bearing")
    void wholeShipKeys() {
        TacticalBanksView none = TacticalBanksPresentation.viewOf(Optional.of(report(false,
                bank(PORT_PHASERS, 4, 4, 0, BankHold.NONE, 0))), Optional.empty(), TargetStatus.NO_PICTURE);
        assertTrue(none.fireAllBearing().enabled(), "no target: every ready weapon fires along its facing");
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.fire_all_bearing.ahead", 4),
                none.fireAllBearing().tooltip());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.phasers.ahead", 4), none.phasers().tooltip());
        assertFalse(none.torpedoSalvo().enabled());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.needs_target"), none.torpedoSalvo().tooltip());
        TacticalBanksView aimed = TacticalBanksPresentation.viewOf(Optional.of(report(true,
                bank(PORT_PHASERS, 4, 4, 3, BankHold.NONE, 0), bank(BOW_TUBES, 2, 0, 2, BankHold.RELOADING, 9))),
                Optional.empty(), DESIGNATED);
        assertTrue(aimed.fireAllBearing().enabled());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.fire_all_bearing.tooltip", 3),
                aimed.fireAllBearing().tooltip());
        assertTrue(aimed.phasers().enabled());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.phasers.tooltip", 3), aimed.phasers().tooltip());
        assertFalse(aimed.torpedoSalvo().enabled(), "every bearing tube is reloading");
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.torpedo_salvo.nothing"), aimed.torpedoSalvo().tooltip());
        assertEquals(ConsoleState.SELECTED, aimed.targetState());
        assertEquals(2, aimed.banks().size());
        assertFalse(aimed.pointDefense().enabled(), "no point defense on this hull");
    }

    @Test
    @DisplayName("the mount list leads with bearing mounts and fires only what would fire")
    void mountList() {
        WeaponMountReadiness bearing = new WeaponMountReadiness(12, WeaponKind.PHASER_ARRAY, Optional.empty(), 1000,
                200, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0, ComponentGrade.LIGHT, BankSector.PORT, true);
        WeaponMountReadiness away = new WeaponMountReadiness(1, WeaponKind.PHASER_ARRAY, Optional.empty(), 1000,
                200, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0, ComponentGrade.LIGHT, BankSector.STARBOARD,
                false);
        WeaponMountReadiness cycling = new WeaponMountReadiness(2, WeaponKind.BEAM,
                Optional.of(WeaponFaultCode.ON_COOLDOWN), 1000, 250, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 4,
                ComponentGrade.STANDARD, BankSector.STARBOARD, false);
        LauncherReadiness tube = new LauncherReadiness(3, MunitionKind.TORPEDO, Optional.empty(), PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 0, 0,
                Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 2, 4, 0, true)),
                ComponentGrade.CAPITAL, BankSector.BOW, true);
        LauncherReadiness empty = new LauncherReadiness(4, MunitionKind.TORPEDO,
                Optional.of(LauncherFaultCode.MAGAZINE_EMPTY), PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0,
                Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 0, 4, 20, true)), ComponentGrade.CAPITAL,
                BankSector.BOW, false);
        TacticalReadinessProjection report = new TacticalReadinessProjection(List.of(bearing, away, cycling), 0,
                List.of(tube, empty), 0, List.of(), 0, true, List.of());
        TacticalBanksView view = TacticalBanksPresentation.viewOf(Optional.of(report), Optional.empty(), DESIGNATED);
        List<TacticalBanksView.MountRow> mounts = view.mounts();
        assertEquals(List.of(12, 1, 2, 3, 4), mounts.stream().map(TacticalBanksView.MountRow::slot).toList());
        assertEquals(FireMount.LAUNCHER, mounts.get(3).mount());
        assertTrue(mounts.get(0).fire().enabled());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.mount.weapon",
                ConsoleText.of("voidcraft.tactical.banks.class.light"), 12,
                ConsoleText.of("voidcraft.tactical.weapon_kind.phaser_array")), mounts.get(0).name());
        assertFalse(mounts.get(1).fire().enabled(), "ready but not bearing on the designated target");
        assertEquals("voidcraft.tactical.banks.status.not_bearing", keyOf(mounts.get(1).status()));
        assertFalse(mounts.get(2).fire().enabled(), "cycling");
        assertEquals("voidcraft.tactical.status.cycling", keyOf(mounts.get(2).status()));
        assertTrue(mounts.get(3).fire().enabled(), "an armed, bearing tube launches");
        assertFalse(mounts.get(4).fire().enabled());
    }

    @Test
    @DisplayName("the answer row words the last salvo: fired, hit, and why each other mount did not fire")
    void salvoLine() {
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.salvo.none"),
                TacticalBanksPresentation.salvoReading(Optional.empty()).text());
        TacticalReading refused = TacticalBanksPresentation.salvoReading(Optional.of(SalvoResult.refused(
                5L, Optional.of(BankSelector.ALL_BEARING), FireRefusal.NO_DESIGNATION)));
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.salvo.refused",
                ConsoleText.of("voidcraft.fire.refusal.no_designation")), refused.text());
        assertEquals(ConsoleState.CRITICAL, refused.state());
        SalvoResult.Bank row = SalvoResult.Bank.empty(PORT_PHASERS).plus(SalvoCount.FIRED).plus(SalvoCount.FIRED)
                .plus(SalvoCount.HIT).plus(SalvoCount.OWN_HULL).plus(SalvoCount.NOT_BEARING)
                .plus(SalvoCount.NOT_BEARING);
        TacticalReading mixed = TacticalBanksPresentation.salvoReading(Optional.of(
                new SalvoResult(6L, Optional.of(BankSelector.ALL_BEARING), Optional.empty(), List.of(row))));
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.salvo.join",
                ConsoleText.of("voidcraft.tactical.banks.salvo.join",
                        ConsoleText.of("voidcraft.tactical.banks.salvo.fired", 2, 1),
                        ConsoleText.of("voidcraft.tactical.banks.count.not_bearing", 2)),
                ConsoleText.of("voidcraft.tactical.banks.count.own_hull", 1)), mixed.text());
        assertEquals(ConsoleState.WARNING, mixed.state());
        SalvoResult.Bank blocked = SalvoResult.Bank.empty(PORT_PHASERS).plus(SalvoCount.OWN_HULL);
        assertEquals(ConsoleState.CRITICAL, TacticalBanksPresentation.salvoReading(Optional.of(
                new SalvoResult(7L, Optional.empty(), Optional.empty(), List.of(blocked)))).state(),
                "a salvo that fired nothing demands attention");
    }

    @Test
    @DisplayName("a single-mount answer newer than the last salvo takes the answer row; an older one does not")
    void newestAnswerWins() {
        SalvoResult salvo = SalvoResult.refused(10L, Optional.of(BankSelector.ALL_BEARING), FireRefusal.NO_DESIGNATION);
        FireResult newer = FireResult.refused(11L, FireMount.WEAPON, 1, FireRefusal.OWN_HULL_IN_LINE, 0);
        FireFeedbackPresentation.Line line = FireFeedbackPresentation.lineOf(Optional.of(newer), 0L);
        TacticalBanksView view = TacticalBanksPresentation.viewOf(Optional.empty(), Optional.of(salvo),
                Optional.of(newer), line, TargetStatus.NO_PICTURE);
        assertEquals(line.text(), view.salvo().text());
        FireResult older = FireResult.refused(9L, FireMount.WEAPON, 1, FireRefusal.COOLDOWN, 2);
        TacticalBanksView salvoWins = TacticalBanksPresentation.viewOf(Optional.empty(), Optional.of(salvo),
                Optional.of(older), FireFeedbackPresentation.lineOf(Optional.of(older), 0L), TargetStatus.NO_PICTURE);
        assertEquals("voidcraft.tactical.banks.salvo.refused", salvoWins.salvo().text().key());
    }

    @Test
    @DisplayName("before a report arrives the page says it is waiting, and every key is dead")
    void noReportYet() {
        TacticalBanksView view = TacticalBanksPresentation.viewOf(Optional.empty(), Optional.empty(),
                TargetStatus.NO_PICTURE);
        assertTrue(view.banks().isEmpty());
        assertEquals(ConsoleText.of("voidcraft.tactical.banks.no_report"), view.banksEmpty());
        assertFalse(view.fireAllBearing().enabled() || view.torpedoSalvo().enabled() || view.phasers().enabled()
                || view.pointDefense().enabled());
    }

    @Test
    @DisplayName("every key the page can build — every sector, family, class, hold and count — has an English string")
    void everyKeyHasAString() throws IOException {
        JsonObject lang = lang();
        List<ConsoleText> texts = new ArrayList<>();
        for (WeaponBank bank : WeaponBank.all()) {
            for (BankHold hold : BankHold.values()) {
                for (int wait : new int[] {0, 5}) {
                    int ready = hold == BankHold.NONE ? 3 : 1;
                    for (boolean targetKnown : new boolean[] {true, false}) {
                        BankReadiness readiness = new BankReadiness(bank, 3, ready, targetKnown ? 2 : 0,
                                targetKnown ? Math.min(ready, 2) : 0, ComponentGrade.values()[bank.index() % 3], hold,
                                0, wait, 0);
                        TacticalBanksView.BankRow row = TacticalBanksPresentation.bankRow(readiness, targetKnown);
                        texts.addAll(List.of(row.glyph(), row.name(), row.ready().text(), row.bearing().text(),
                                row.status().text(), row.fire().tooltip()));
                    }
                }
            }
        }
        for (ComponentGrade grade : ComponentGrade.values()) {
            texts.add(TacticalBanksPresentation.glyph(grade));
        }
        for (FireRefusal refusal : FireRefusal.values()) {
            texts.add(TacticalBanksPresentation.refusalText(refusal));
        }
        SalvoResult.Bank every = SalvoResult.Bank.empty(PORT_PHASERS);
        for (SalvoCount count : SalvoCount.values()) {
            every = every.plus(count);
        }
        texts.add(TacticalBanksPresentation.salvoReading(Optional.of(new SalvoResult(1L, Optional.empty(),
                Optional.empty(), List.of(every)))).text());
        texts.add(TacticalBanksPresentation.salvoReading(Optional.empty()).text());
        for (boolean targetKnown : new boolean[] {true, false}) {
            TacticalBanksView view = TacticalBanksPresentation.viewOf(Optional.of(report(targetKnown,
                    bank(PORT_PHASERS, 4, 4, targetKnown ? 2 : 0, BankHold.NONE, 0))), Optional.empty(), DESIGNATED);
            texts.addAll(view.target());
            texts.addAll(List.of(view.banksEmpty(), view.fireAllBearing().tooltip(), view.torpedoSalvo().tooltip(),
                    view.phasers().tooltip(), view.pointDefense().tooltip()));
            TacticalBanksView empty = TacticalBanksPresentation.viewOf(Optional.of(report(targetKnown,
                    bank(PORT_PHASERS, 4, 0, 0, BankHold.COOLING, 3))), Optional.empty(), DESIGNATED);
            texts.addAll(List.of(empty.fireAllBearing().tooltip(), empty.phasers().tooltip()));
        }
        List<String> missing = new ArrayList<>();
        for (ConsoleText text : texts) {
            collectMissing(text, lang, missing);
        }
        // The page's own entry on the view selector is TacticalPage's, checked by TacticalLangKeysTest.
        for (String literal : List.of("title", "target", "heading.ready",
                "heading.bearing", "heading.status", "heading.mounts", "more", "fire", "fire_all_bearing",
                "torpedo_salvo", "pd_auto_all", "pd_off_all", "page", "page.banks.tooltip", "page.mounts.tooltip",
                "salvo.label", "mount.beyond", "mount.fire", "mount.launch", "mount.cannot", "mount.launcher",
                "point_defense.all", "none", "no_report")) {
            if (!lang.has("voidcraft.tactical.banks." + literal)) {
                missing.add("voidcraft.tactical.banks." + literal);
            }
        }
        assertTrue(missing.isEmpty(), "keys with no English string: " + missing);
    }

    private static void collectMissing(ConsoleText text, JsonObject lang, List<String> missing) {
        if (!lang.has(text.key()) && !missing.contains(text.key())) {
            missing.add(text.key());
        }
        for (Object arg : text.args()) {
            if (arg instanceof ConsoleText nested) {
                collectMissing(nested, lang, missing);
            }
        }
    }

    private static JsonObject lang() throws IOException {
        try (InputStream stream = TacticalBanksPresentationTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }
}

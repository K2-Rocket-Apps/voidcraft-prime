package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.DamageControlPresentation;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.DamageControlUnpoweredRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068 on the client: the Captain's Overview never reads "all systems nominal" while the ship's
 * condition is not, the Hull and Sensors chips are honest about hull lost and arrays down, and the
 * Damage Control console's new sections say what the server sent.
 */
class SystemsDisplayConditionTest {

    private static final String CLEAR = "voidcraft.systems.priority.clear";

    @Test
    @DisplayName("a healthy hull with a nominal condition reads all systems nominal")
    void healthyReadsClear() {
        assertEquals(List.of(CLEAR), keys(overview(SystemsFixtures.healthy(),
                SystemsDisplayPresentation.ShipStatus.UNKNOWN)));
    }

    @Test
    @DisplayName("a condition the hull marks cannot explain is still named, with the alerts behind it")
    void conditionWithoutMarksIsNamed() {
        List<SystemsDisplayPresentation.Row> rows = overview(SystemsFixtures.healthy(),
                new SystemsDisplayPresentation.ShipStatus(AlertLevel.WARNING,
                        List.of(ShipAlertKind.WEAPONS_DAMAGED, ShipAlertKind.POWER_SUPPLY_LOW)));
        List<String> keys = keys(rows);
        assertFalse(keys.contains(CLEAR), keys.toString());
        assertEquals("voidcraft.systems.priority.condition", keys.get(0));
        assertTrue(keys.contains(ShipAlertKind.WEAPONS_DAMAGED.translationKey()), keys.toString());
        assertEquals(ConsoleState.WARNING, ((SystemsDisplayPresentation.TextRow) rows.get(0)).state());
    }

    @Test
    @DisplayName("lost hull, a short supply and starved or worn systems all reach the Overview")
    void widerPriorities() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.destroyedBlocks = 12;
        builder.power = new SystemsPowerSummary(true, 1, 0, 900_000, 20_000, 400_000, 20_000, 10_000, 0);
        builder.components.set(4, new SystemsComponentRow(3, new BlockCell(0, 3, 0), 1_000,
                ComponentOperatingState.OPERATIONAL, Optional.of(new SystemsPowerFeed(0, 0,
                        PowerShedReason.ISOLATED))));
        builder.components.set(5, new SystemsComponentRow(5, new BlockCell(-2, 1, 0), 600,
                ComponentOperatingState.DEGRADED, Optional.empty()));
        List<String> keys = keys(overview(builder.build(), SystemsDisplayPresentation.ShipStatus.UNKNOWN));
        assertTrue(keys.contains("voidcraft.systems.priority.blocks_lost"), keys.toString());
        assertTrue(keys.contains("voidcraft.systems.priority.supply"), keys.toString());
        assertTrue(keys.contains("voidcraft.systems.callout.component"), keys.toString());
        assertFalse(keys.contains(CLEAR));
    }

    @Test
    @DisplayName("an idle load named as shed is not fed, whatever it asked for")
    void idleShedLoadIsUnfed() {
        assertFalse(new SystemsPowerFeed(0, 0, PowerShedReason.ISOLATED).fed());
        assertTrue(new SystemsPowerFeed(0, 1_000, PowerShedReason.NONE).fed());
    }

    @Test
    @DisplayName("the Hull chip counts lost hull, and the Sensors chip does not read nominal with its arrays gone")
    void honestChips() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.destroyedBlocks = 5;
        SystemsDisplayChips.Chip hull = chip(builder, SystemsDisplayMode.DAMAGE, Optional.of(0));
        assertEquals(ConsoleState.CRITICAL, hull.state());
        assertEquals("voidcraft.systems.chip.blocks_lost", hull.detail().key());

        SystemsFixtures.Builder blind = SystemsFixtures.builder();
        int sensor = SystemsFixtures.TYPES.indexOf("voidcraft:sensor/search_array");
        assertTrue(sensor >= 0, "the fixture fits a search array");
        for (int index = 0; index < blind.components.size(); index++) {
            SystemsComponentRow row = blind.components.get(index);
            if (row.type() == sensor) {
                blind.components.set(index, new SystemsComponentRow(sensor, row.cell(), 0,
                        ComponentOperatingState.DESTROYED, Optional.empty()));
            }
        }
        SystemsDisplayChips.Chip sensors = chip(blind, SystemsDisplayMode.SENSORS, Optional.of(0));
        assertEquals(ConsoleState.CRITICAL, sensors.state(), sensors.toString());
    }

    @Test
    @DisplayName("Damage Control's breach, door and unpowered sections say what the server sent, in words")
    void damageControlSections() throws Exception {
        DamageControlStationProjection empty = new DamageControlStationProjection(true, List.of());
        assertEquals("voidcraft.damagecontrol.no_hull_breaches",
                DamageControlPresentation.breaches(empty, 3).get(0).text().key());
        assertEquals("voidcraft.damagecontrol.no_unpowered",
                DamageControlPresentation.unpowered(empty, 3).get(0).text().key());

        DamageControlStationProjection hurt = new DamageControlStationProjection(true, List.of(), 0,
                List.of(new DamageControlBreachRow(1, 0, 2, true), new DamageControlBreachRow(1, 0, 3, false),
                        new DamageControlBreachRow(1, 0, 4, false)), 40,
                List.of(new DamageControlBulkheadRow(0, 2, 5, false, BulkheadOutcome.AUTOMATIC_CLOSED)),
                List.of(new DamageControlUnpoweredRow("voidcraft:sensor/search_array", 1, 5, 22,
                        PowerShedReason.ISOLATED)), 1);
        List<DamageControlPresentation.Line> breaches = DamageControlPresentation.breaches(hurt, 3);
        assertEquals(3, breaches.size());
        assertEquals("voidcraft.damagecontrol.hull_breach_venting", breaches.get(0).text().key());
        assertEquals(ConsoleState.CRITICAL, breaches.get(0).state());
        assertEquals("voidcraft.console.more_rows", breaches.get(2).text().key(), "38 more breaches are counted");
        List<DamageControlPresentation.Line> dark = DamageControlPresentation.unpowered(hurt, 3);
        assertEquals("voidcraft.damagecontrol.unpowered_line", dark.get(0).text().key());

        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        for (List<DamageControlPresentation.Line> section : List.of(breaches, dark,
                DamageControlPresentation.bulkheads(hurt, 3), DamageControlPresentation.breaches(empty, 3),
                DamageControlPresentation.bulkheads(empty, 3), DamageControlPresentation.unpowered(empty, 3))) {
            for (DamageControlPresentation.Line line : section) {
                SystemsFixtures.collectMissing(line.text(), lang, missing);
            }
        }
        for (BulkheadOutcome outcome : BulkheadOutcome.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of("voidcraft.damagecontrol.outcome."
                    + outcome.name().toLowerCase(java.util.Locale.ROOT)), lang, missing);
        }
        for (PowerShedReason reason : PowerShedReason.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of("voidcraft.damagecontrol.shed."
                    + reason.name().toLowerCase(java.util.Locale.ROOT)), lang, missing);
        }
        for (SystemsDisplayPresentation.Row row : overview(SystemsFixtures.healthy(),
                new SystemsDisplayPresentation.ShipStatus(AlertLevel.CRITICAL, List.of(ShipAlertKind.HULL_DAMAGED)))) {
            SystemsFixtures.collectMissing(((SystemsDisplayPresentation.TextRow) row).text(), lang, missing);
        }
        assertTrue(missing.isEmpty(), "untranslated: " + missing);
    }

    private static SystemsDisplayChips.Chip chip(SystemsFixtures.Builder builder, SystemsDisplayMode mode,
            Optional<Integer> contacts) {
        return SystemsDisplayChips.of(builder.build(), new int[0], contacts).stream()
                .filter(chip -> chip.mode() == mode).findFirst().orElseThrow();
    }

    private static List<SystemsDisplayPresentation.Row> overview(
            dev.voidcraft.contract.systems.ShipSystemsProjection projection,
            SystemsDisplayPresentation.ShipStatus status) {
        return SystemsDisplayPresentation.modeSections(SystemsDisplayMode.OVERVIEW, projection, new int[0],
                Optional.empty(), status).get(0).rows();
    }

    private static List<String> keys(List<SystemsDisplayPresentation.Row> rows) {
        return rows.stream().map(row -> ((SystemsDisplayPresentation.TextRow) row).text().key()).toList();
    }
}

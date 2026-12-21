package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: what the Captain's systems display decides from one projection, without a client. */
class SystemsDisplayPresentationTest {

    /** Every component type the domain registers today, so a new one without a name fails here. */
    private static final List<String> KNOWN_TYPES = List.of(
            "voidcraft:atmosphere/airlock_controller", "voidcraft:atmosphere/door", "voidcraft:atmosphere/life_support",
            "voidcraft:ewar/decoy_launcher", "voidcraft:ewar/jammer_array", "voidcraft:launcher/magazine",
            "voidcraft:launcher/mount", "voidcraft:pointdefense/mount", "voidcraft:power/breaker",
            "voidcraft:power/conduit", "voidcraft:power/consumer", "voidcraft:power/generator",
            "voidcraft:power/storage", "voidcraft:sensor/search_array", "voidcraft:sensor/survey_array",
            "voidcraft:shield/emitter", "voidcraft:thruster/main_engine", "voidcraft:thruster/maneuvering",
            "voidcraft:tractor/emitter", "voidcraft:viewscreen/hull_camera", "voidcraft:weapon/beam_mount",
            "voidcraft:weapon/spinal_mount");

    private static final AccessibilityConfig STANDARD = AccessibilityConfig.defaults();
    private static final AccessibilityConfig STILL = new AccessibilityConfig(true, true, true,
            STANDARD.volumeScale(), STANDARD.colorSafePalette(), STANDARD.textAlternatives());

    @Test
    @DisplayName("each component type belongs to its system by its family prefix, and magazines are not weapons")
    void familiesByPrefix() {
        assertEquals(SchematicPalette.Family.WEAPONS,
                SystemsDisplayPresentation.familyOfType("voidcraft:weapon/beam_mount"));
        assertEquals(SchematicPalette.Family.WEAPONS,
                SystemsDisplayPresentation.familyOfType("voidcraft:pointdefense/mount"));
        assertEquals(SchematicPalette.Family.POWER,
                SystemsDisplayPresentation.familyOfType("voidcraft:power/generator"));
        assertEquals(SchematicPalette.Family.SHIELDS,
                SystemsDisplayPresentation.familyOfType("voidcraft:shield/emitter"));
        assertEquals(SchematicPalette.Family.PROPULSION,
                SystemsDisplayPresentation.familyOfType("voidcraft:thruster/main_engine"));
        assertEquals(SchematicPalette.Family.SENSORS,
                SystemsDisplayPresentation.familyOfType("voidcraft:ewar/jammer_array"));
        assertEquals(SchematicPalette.Family.LIFE_SUPPORT,
                SystemsDisplayPresentation.familyOfType("voidcraft:atmosphere/life_support"));
        assertEquals(SchematicPalette.Family.HULL, SystemsDisplayPresentation.familyOfType("othermod:gadget"));
        assertTrue(SystemsDisplayPresentation.isWeapon("voidcraft:launcher/mount"));
        assertFalse(SystemsDisplayPresentation.isWeapon("voidcraft:launcher/magazine"));
        // ADR-0072: drawn with the weapons, because fire control operates it, but not armament.
        assertEquals(SchematicPalette.Family.WEAPONS,
                SystemsDisplayPresentation.familyOfType("voidcraft:tractor/emitter"));
        assertFalse(SystemsDisplayPresentation.isWeapon("voidcraft:tractor/emitter"));
        assertEquals(SchematicPalette.Family.WEAPONS, SchematicPalette.familyOf("voidcraft", "tractor_emitter"));
        assertTrue(SystemsDisplayPresentation.isConduit("voidcraft:power/conduit"));
        assertFalse(SystemsDisplayPresentation.isConduit("voidcraft:power/consumer"));
    }

    @Test
    @DisplayName("every component type the domain registers has a name in the lang file")
    void everyTypeHasAName() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (String type : KNOWN_TYPES) {
            String key = SystemsDisplayPresentation.typeKey(type);
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "types with no name: " + missing);
    }

    @Test
    @DisplayName("a component's condition names the worst thing about it: destroyed, offline, degraded, then unfed")
    void conditionsWorstFirst() {
        assertEquals(Condition.NOMINAL, SystemsDisplayPresentation.conditionOf(row(ComponentOperatingState.OPERATIONAL,
                Optional.of(new SystemsPowerFeed(10, 1_000, PowerShedReason.NONE)))));
        assertEquals(Condition.UNFED, SystemsDisplayPresentation.conditionOf(row(ComponentOperatingState.OPERATIONAL,
                Optional.of(new SystemsPowerFeed(10, 400, PowerShedReason.PRIORITY)))));
        assertEquals(Condition.DEGRADED, SystemsDisplayPresentation.conditionOf(row(ComponentOperatingState.DEGRADED,
                Optional.of(new SystemsPowerFeed(10, 400, PowerShedReason.PRIORITY)))));
        assertEquals(Condition.OFFLINE, SystemsDisplayPresentation.conditionOf(
                row(ComponentOperatingState.INOPERATIVE, Optional.empty())));
        assertEquals(Condition.DESTROYED, SystemsDisplayPresentation.conditionOf(
                row(ComponentOperatingState.DESTROYED, Optional.empty())));
        assertEquals(Condition.NOMINAL, SystemsDisplayPresentation.conditionOf(
                row(ComponentOperatingState.OPERATIONAL, Optional.empty())),
                        "a component with no share is not starved");
    }

    @Test
    @DisplayName("a room's air reads vacuum when near-empty, venting when breached with air left, thin when low")
    void airThresholds() {
        assertEquals(Air.BREATHABLE, SystemsDisplayPresentation.airOf(room(101_000, 210, false)));
        assertEquals(Air.THIN, SystemsDisplayPresentation.airOf(room(60_000, 210, false)));
        assertEquals(Air.THIN, SystemsDisplayPresentation.airOf(room(101_000, 120, false)));
        assertEquals(Air.VACUUM, SystemsDisplayPresentation.airOf(room(2_000, 210, false)));
        assertEquals(Air.VACUUM, SystemsDisplayPresentation.airOf(room(2_000, 210, true)));
        // A breached room at 95 kPa is venting, not vacuum: the display does not claim a pressure it
        // does not have.
        assertEquals(Air.VENTING, SystemsDisplayPresentation.airOf(room(95_500, 210, true)));
        assertEquals(ConsoleState.CRITICAL, SystemsDisplayPresentation.airState(Air.VENTING));
    }

    @Test
    @DisplayName("a changed reading eases from the old value to the new one and stops there")
    void tweenEasesAndStops() {
        assertEquals(1_000, SystemsDisplayPresentation.tween(1_000, 200, 0.0));
        assertEquals(600, SystemsDisplayPresentation.tween(1_000, 200, SystemsDisplayPresentation.TWEEN_SECONDS / 2));
        assertEquals(200, SystemsDisplayPresentation.tween(1_000, 200, SystemsDisplayPresentation.TWEEN_SECONDS));
        assertEquals(200, SystemsDisplayPresentation.tween(1_000, 200, 60.0), "never past the server's value");
    }

    @Test
    @DisplayName("a face is as bright as it is charged; collapsed is red, lowered is grey")
    void faceColours() {
        int blue = 0x3070FF;
        SystemsShieldFace up = new SystemsShieldFace(ShieldRegion.FORWARD, 1_000, 100, true, false, 1);
        int full = SystemsDisplayPresentation.faceArgb(up, 1_000, blue, 0.0, 0.0, STILL);
        int low = SystemsDisplayPresentation.faceArgb(up, 200, blue, 0.0, 0.0, STILL);
        assertEquals(blue, full & 0xFFFFFF, "the field is drawn in the crew's colour");
        assertTrue((full >>> 24) > (low >>> 24), "a full face is brighter than a drained one");
        int collapsed = SystemsDisplayPresentation.faceArgb(
                new SystemsShieldFace(ShieldRegion.FORWARD, 0, 100, true, true, 1), 0, blue, 0.0, 0.0, STILL);
        assertTrue(((collapsed >> 16) & 0xFF) > 0xE0 && (collapsed & 0xFF) < 0x40, "collapsed reads red");
        int lowered = SystemsDisplayPresentation.faceArgb(
                new SystemsShieldFace(ShieldRegion.FORWARD, 500, 100, false, false, 1), 500, blue, 0.0, 0.0, STILL);
        assertTrue((lowered >>> 24) < (low >>> 24), "a lowered face is fainter than a drained one");
    }

    @Test
    @DisplayName("reduced motion holds every pulse still: the same mark at two moments is the same colour")
    void reducedMotionHoldsStill() {
        for (Condition condition : Condition.values()) {
            assertEquals(
                    SystemsDisplayPresentation.markerArgb(SchematicPalette.Family.WEAPONS, condition, 0.0, STILL),
                    SystemsDisplayPresentation.markerArgb(SchematicPalette.Family.WEAPONS, condition, 0.37, STILL),
                    condition.name());
        }
        assertFalse(SystemsDisplayPresentation.markerArgb(SchematicPalette.Family.WEAPONS, Condition.DEGRADED, 0.0,
                STANDARD)
                == SystemsDisplayPresentation.markerArgb(SchematicPalette.Family.WEAPONS, Condition.DEGRADED, 0.2,
                        STANDARD),
                "without it a degraded system pulses");
    }

    @Test
    @DisplayName("the panels read the projection: shields in its colour, power, reactors, weapons worst first, air")
    void panelsReadTheProjection() throws IOException {
        ShipSystemsProjection hull = hurtFrigate();
        Section shields = only(SystemsDisplayMode.SHIELDS, hull, Optional.of(2));
        assertEquals(ConsoleText.of("voidcraft.systems.section.shields",
                ConsoleText.of("voidcraft.shield_colour.green")),
                shields.title());
        assertEquals(6, shields.rows().size());
        BarRow collapsed = (BarRow) shields.rows().get(1);
        assertEquals(ConsoleState.CRITICAL, collapsed.state());
        List<Section> power = SystemsDisplayPresentation.modeSections(SystemsDisplayMode.POWER, hull, null,
                Optional.of(2));
        BarRow reactor = (BarRow) power.get(1).rows().get(0);
        assertEquals(ConsoleState.CRITICAL, reactor.state(), "a scrammed core is critical");

        Section weapons = only(SystemsDisplayMode.WEAPONS, hull, Optional.of(2));
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.weapons.summary", 1, 3), ConsoleState.WARNING),
                weapons.rows().get(0));
        assertEquals(ConsoleState.CRITICAL, ((BarRow) weapons.rows().get(1)).state(),
                "the destroyed mount is listed first");
        Section air = only(SystemsDisplayMode.ATMOSPHERE, hull, Optional.of(2));
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.atmos.summary", 1, 2), ConsoleState.WARNING),
                air.rows().get(0));
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.atmos.breaches", 1), ConsoleState.CRITICAL),
                air.rows().get(1));
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.contacts.count", 2), ConsoleState.WARNING),
                only(SystemsDisplayMode.SENSORS, hull, Optional.of(2)).rows().get(0));
        Section priority = only(SystemsDisplayMode.OVERVIEW, hull, Optional.of(2));
        assertEquals(ConsoleText.of("voidcraft.systems.section.priority"), priority.title());
        assertEquals(ConsoleText.of("voidcraft.systems.callout.breach"), ((TextRow) priority.rows().get(0)).text(),
                "the overview leads with the breach");

        List<Section> all = new ArrayList<>();
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            all.addAll(SystemsDisplayPresentation.modeSections(mode, hull, null, Optional.of(2)));
            all.addAll(SystemsDisplayPresentation.modeSections(mode, ShipSystemsProjection.empty(), null,
                    Optional.empty()));
        }
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (Section section : all) {
            collect(section.title(), lang, missing);
            for (Row row : section.rows()) {
                collect(row instanceof TextRow text ? text.text() : ((BarRow) row).label(), lang, missing);
            }
        }
        assertTrue(missing.isEmpty(), "panel keys with no string: " + missing);
    }

    @Test
    @DisplayName("a hull with nothing reported says so in every panel rather than reading healthy")
    void emptyHullSaysSo() {
        ShipSystemsProjection empty = ShipSystemsProjection.empty();
        assertEquals(ConsoleText.of("voidcraft.systems.shields.none"),
                ((TextRow) only(SystemsDisplayMode.SHIELDS, empty, Optional.empty()).rows().get(0)).text());
        assertEquals(ConsoleText.of("voidcraft.systems.power.none"), ((TextRow) SystemsDisplayPresentation
                .modeSections(SystemsDisplayMode.POWER, empty, null, Optional.empty()).get(0).rows().get(0)).text());
        assertEquals(ConsoleText.of("voidcraft.systems.contacts.no_report"),
                ((TextRow) only(SystemsDisplayMode.SENSORS, empty, Optional.empty()).rows().get(0)).text());
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.priority.clear"), ConsoleState.NORMAL),
                only(SystemsDisplayMode.OVERVIEW, empty, Optional.empty()).rows().get(0),
                "an empty hull has nothing to alert about, and says so plainly");
    }

    @Test
    @DisplayName("a load short by a rounding error reads served; a real shortfall still warns")
    void supplyTolerance() {
        assertEquals(ConsoleState.NORMAL, SystemsDisplayPresentation.supplyState(999));
        assertEquals(ConsoleState.NORMAL, SystemsDisplayPresentation.supplyState(990));
        assertEquals(ConsoleState.WARNING, SystemsDisplayPresentation.supplyState(989));
        assertEquals(ConsoleState.CRITICAL, SystemsDisplayPresentation.supplyState(499));
    }

    @Test
    @DisplayName("the atmosphere count is of listed rooms; the unlisted are counted apart, not read as bad air")
    void omittedRoomsAreNotBadAir() {
        List<SystemsCompartmentRow> rooms = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_COMPARTMENTS; index++) {
            rooms.add(room(101_000 - index, 210, false));
        }
        ShipSystemsProjection hull = new ShipSystemsProjection(List.of(), List.of(), 0, List.of(),
                SystemsPowerSummary.unavailable(), List.of(), 0, rooms, 7, List.of(), 0, List.of(), 0,
                ShieldColour.BLUE);
        Section air = only(SystemsDisplayMode.ATMOSPHERE, hull, Optional.empty());
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.atmos.summary", rooms.size(), rooms.size()),
                ConsoleState.NORMAL), air.rows().get(0), "every listed room is breathable, so it reads normal");
        assertEquals(new TextRow(ConsoleText.of("voidcraft.systems.omitted",
                rooms.size() - SystemsDisplayPresentation.ROOM_ROWS + 7), ConsoleState.NORMAL),
                air.rows().get(air.rows().size() - 1));
    }

    @Test
    @DisplayName("shown charges ease between projections, and a bank that changed size reads at once")
    void shownChargesEase() {
        ShipSystemsProjection before = hurtFrigate();
        List<SystemsShieldFace> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.add(new SystemsShieldFace(region, 400, 1_000, true, false, 1));
        }
        ShipSystemsProjection after = withShields(before, faces);
        int[] start = SystemsDisplayPresentation.shownCharges(after, Optional.of(before), 0.0);
        int[] end = SystemsDisplayPresentation.shownCharges(after, Optional.of(before), 5.0);
        assertEquals(800, start[0], "starts where the display was");
        assertEquals(400, end[0], "and ends where the server is");
        int[] fitted = SystemsDisplayPresentation.shownCharges(after, Optional.of(withShields(before, List.of())), 0.0);
        assertEquals(400, fitted[0], "a bank that was not there before has nothing to ease from");
    }

    @Test
    @DisplayName("another mod's family prefix is not taken for Voidcraft's")
    void otherNamespacesAreNotVoidcraft() {
        assertEquals(SchematicPalette.Family.HULL, SystemsDisplayPresentation.familyOfType("othermod:weapon/x"));
        assertEquals("voidcraft.systems.type.unknown", SystemsDisplayPresentation.typeKey("othermod:weapon/x"));
        assertTrue(!SystemsDisplayPresentation.isWeapon("othermod:weapon/x"));
    }

    private static Section only(SystemsDisplayMode mode, ShipSystemsProjection hull, Optional<Integer> contacts) {
        List<Section> sections = SystemsDisplayPresentation.modeSections(mode, hull, null, contacts);
        assertEquals(1, sections.size(), mode + " has one section");
        return sections.get(0);
    }

    private static ShipSystemsProjection withShields(ShipSystemsProjection hull, List<SystemsShieldFace> faces) {
        return new ShipSystemsProjection(hull.types(), hull.components(), hull.omittedComponents(), faces, hull.power(),
                hull.reactors(), hull.omittedReactors(), hull.compartments(), hull.omittedCompartments(),
                hull.breaches(), hull.omittedBreaches(), hull.damage(), hull.damagedBlocks(), hull.shieldColour());
    }

    @Test
    @DisplayName("watts read in the unit a crew uses")
    void wattUnits() {
        assertEquals(ConsoleText.of("voidcraft.systems.unit.w", 850), SystemsDisplayPresentation.watts(850));
        assertEquals(ConsoleText.of("voidcraft.systems.unit.kw", 12.5), SystemsDisplayPresentation.watts(12_500));
        assertEquals(ConsoleText.of("voidcraft.systems.unit.mw", 2.4), SystemsDisplayPresentation.watts(2_400_000));
    }

    @Test
    void supportLossHasItsOwnCaptionAndCountsAsOffline() {
        var row = row(ComponentOperatingState.DISCONNECTED, Optional.empty());
        var condition = SystemsDisplayPresentation.conditionOf(row);
        assertEquals(Condition.OFFLINE, condition);
        assertEquals(ConsoleText.of("voidcraft.systems.condition.disconnected"),
                SystemsDisplayPresentation.weaponLabel(hurtFrigate(), row, condition).args().get(1));
    }

    private static ShipSystemsProjection hurtFrigate() {
        List<SystemsShieldFace> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.add(new SystemsShieldFace(region, region == ShieldRegion.AFT ? 0 : 800, 1_000, true,
                    region == ShieldRegion.AFT, 1));
        }
        return new ShipSystemsProjection(
                List.of("voidcraft:weapon/beam_mount", "voidcraft:launcher/mount", "voidcraft:power/generator"),
                List.of(
                        new SystemsComponentRow(0, new BlockCell(0, 1, 9), 1_000, ComponentOperatingState.OPERATIONAL,
                                Optional.of(new SystemsPowerFeed(90_000, 1_000, PowerShedReason.NONE))),
                        new SystemsComponentRow(0, new BlockCell(2, 1, 9), 0, ComponentOperatingState.DESTROYED,
                                Optional.empty()),
                        new SystemsComponentRow(1, new BlockCell(0, 0, 9), 1_000, ComponentOperatingState.OPERATIONAL,
                                Optional.of(new SystemsPowerFeed(40_000, 300, PowerShedReason.PRIORITY))),
                        new SystemsComponentRow(2, new BlockCell(0, 1, -9), 1_000, ComponentOperatingState.OPERATIONAL,
                                Optional.empty())),
                0, faces, new SystemsPowerSummary(true, 1, 0, 900_000, 450_000, 500_000, 400_000, 10_000, 500),
                List.of(new SystemsReactorRow(new BlockCell(0, 1, -9), ReactorMode.SCRAMMED, 0, 0, 300,
                        ThermalAlarmLevel.values()[0])),
                0,
                List.of(room(101_000, 210, false), room(1_000, 0, true)), 0,
                List.of(new BlockCell(3, 2, 0)), 0, List.of(), 0, ShieldColour.GREEN);
    }

    private static SystemsComponentRow row(ComponentOperatingState state, Optional<SystemsPowerFeed> power) {
        return new SystemsComponentRow(0, new BlockCell(0, 0, 0), state == ComponentOperatingState.DESTROYED ? 0 : 900,
                state, power);
    }

    private static SystemsCompartmentRow room(int pascals, int oxygen, boolean breached) {
        return new SystemsCompartmentRow(pascals + 1L, Optional.of(BlockRegion.of(new BlockCell(0, 0, 0))), 40,
                pascals, oxygen, breached, false);
    }

    private static void collect(ConsoleText text, JsonObject lang, Set<String> missing) {
        if (!lang.has(text.key())) {
            missing.add(text.key());
        }
        for (Object arg : text.args()) {
            if (arg instanceof ConsoleText nested) {
                collect(nested, lang, missing);
            }
        }
    }

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                SystemsDisplayPresentationTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }
}

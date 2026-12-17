package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #660: the configuration is fail-closed, bounded by ceilings in code, and only ever narrowed. */
class CollisionConfigTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey NETHER = new DimensionKey("minecraft", "the_nether");
    private static final Set<CollisionGate> ALL = EnumSet.allOf(CollisionGate.class);

    private static Map<String, String> file(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static String refusal(Map<String, String> values, Set<CollisionGate> implemented) {
        return assertThrows(IllegalArgumentException.class,
                () -> CollisionConfigParser.parse(values, implemented)).getMessage();
    }

    @Test
    void terrainRequiresAnExplicitOperatorOptIn() {
        assertFalse(CollisionConfig.DEFAULTS.allows(CollisionGate.TERRAIN_DEFORMATION, OVERWORLD));
        var on = CollisionConfigParser.parse(file("gate.terrainDeformation", "true"), CollisionGate.IMPLEMENTED);
        assertTrue(on.allows(CollisionGate.TERRAIN_DEFORMATION, OVERWORLD));
        assertFalse(on.allows(CollisionGate.TERRAIN_DEFORMATION, NETHER));
    }

    @Test
    void survivalGatesAreOnByDefaultAndOnlyImplementedGatesAreAvailable() {
        // Owner decision D-18: collision damage is on for survival; a stock jar with no file deals it.
        var survival = EnumSet.copyOf(CollisionGate.IMPLEMENTED);
        assertTrue(survival.remove(CollisionGate.TERRAIN_DEFORMATION));
        assertEquals(survival, CollisionConfig.DEFAULTS.gates());
        assertTrue(CollisionConfig.DEFAULTS.anyGateOn());
        assertTrue(CollisionConfig.GATES_OFF.gates().isEmpty());
        assertTrue(CollisionConfig.GATES_OFF.calibration().isEmpty());
        // Issue #651 (B4) landed ship-against-terrain damage, #669 (C2) ship-against-ship, #676 (C9) scrapes,
        // #679 (D3) structural shock, #681 (D5) crew effects and #672 (C5) kinetic shields; every other gate is
        // still refused.
        assertEquals(Set.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.SHIP_SHIP_DAMAGE,
                CollisionGate.SCRAPE_DAMAGE, CollisionGate.STRUCTURAL_SHOCK, CollisionGate.CREW_EFFECTS,
                CollisionGate.KINETIC_SHIELDS, CollisionGate.TERRAIN_DEFORMATION),
                CollisionGate.IMPLEMENTED,
                "update this test with the issue that lands a behaviour");
        assertEquals(9, CollisionGate.values().length);
        for (CollisionGate gate : CollisionGate.values()) {
            assertEquals(survival.contains(gate), CollisionConfig.DEFAULTS.allows(gate, OVERWORLD));
            assertEquals(survival.contains(gate), CollisionConfig.DEFAULTS.allows(gate, SPACE));
            assertFalse(CollisionConfig.DEFAULTS.allows(gate, NETHER));
            assertEquals(gate, CollisionGate.byKey(gate.key()).orElseThrow());
        }
        assertEquals(CollisionConfig.DEFAULTS, CollisionConfigParser.parse(Map.of(), CollisionGate.IMPLEMENTED));
        // The default calibration converts, never 1:1, and the impact envelope is the range's measured ceiling.
        assertEquals(CollisionCalibration.SURVIVAL_DEFAULT, CollisionConfig.DEFAULTS.calibration().orElseThrow());
        MechanicalToGameEnergy.Converted converted = assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                CollisionConfig.DEFAULTS.energy().convert(new Joules(5_000_000), CollisionLayerKind.MATERIAL));
        assertEquals(5_000, converted.eu());
        assertEquals(CollisionCaps.SPEED_CEILING, CollisionConfig.DEFAULTS.caps().maxImpactSpeed());
        // A file switches a default gate off by name; the rest stay on.
        CollisionConfig noRam = CollisionConfigParser.parse(file("gate.shipShipDamage", "false"),
                CollisionGate.IMPLEMENTED);
        assertFalse(noRam.allows(CollisionGate.SHIP_SHIP_DAMAGE, OVERWORLD));
        assertTrue(noRam.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, OVERWORLD));
        assertEquals(1, CollisionConfig.VERSION);
    }

    @Test
    void turningAGateOnBeforeItsImplementationExistsIsRefusedByName() {
        for (CollisionGate gate : CollisionGate.values()) {
            if (CollisionGate.IMPLEMENTED.contains(gate)) {
                continue;
            }
            String reason = refusal(file("gate." + gate.key(), "true"), CollisionGate.IMPLEMENTED);
            assertTrue(reason.contains(gate.key()) && reason.contains(gate.owner())
                    && reason.contains("not in this build"), reason);
        }
        // Turning it explicitly off is fine.
        assertTrue(CollisionConfigParser.parse(file("gate.kineticShields", "false"), Set.of()).gates().isEmpty());
        // Once an implementing issue registers its gate, only that gate can be switched on.
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        CollisionConfig on = CollisionConfigParser.parse(file("gate.shipTerrainDamage", "true"), landed);
        assertEquals(Set.of(CollisionGate.SHIP_TERRAIN_DAMAGE), on.gates());
        assertTrue(on.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, OVERWORLD));
        assertTrue(on.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, SPACE));
        assertFalse(on.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, NETHER));
        assertFalse(on.allows(CollisionGate.SHIP_SHIP_DAMAGE, OVERWORLD));
        assertTrue(refusal(file("gate.shipShipDamage", "true"), landed).contains("shipShipDamage"));
    }

    @Test
    void gatesAreSwitchedPerDimension() {
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        CollisionConfig config = CollisionConfigParser.parse(
                file("gate.shipTerrainDamage", "true", "dimension.space", "false"), landed);
        assertTrue(config.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, OVERWORLD));
        assertFalse(config.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, SPACE));
        CollisionConfig none = CollisionConfigParser.parse(file("gate.shipTerrainDamage", "true",
                "dimension.space", "false", "dimension.overworld", "false"), landed);
        assertFalse(none.anyGateOn());
    }

    @Test
    void aMatchOrScenarioMayNarrowButNeverWiden() {
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.COLLISION_VFX);
        CollisionConfig server = CollisionConfigParser.parse(file("gate.shipTerrainDamage", "true"), landed);
        CollisionConfig scenario = server.narrowedTo(ALL);
        assertEquals(server.gates(), scenario.gates(), "permitting everything adds nothing the server did not allow");
        assertFalse(scenario.gates().contains(CollisionGate.COLLISION_VFX));
        assertEquals(Set.of(CollisionGate.SHIP_TERRAIN_DAMAGE),
                server.narrowedTo(Set.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.COLLISION_VFX)).gates());
        assertTrue(server.narrowedTo(Set.of(CollisionGate.COLLISION_VFX)).gates().isEmpty());
        CollisionConfig fleetBattle = server.forFleetBattle();
        assertFalse(fleetBattle.anyGateOn());
        assertFalse(fleetBattle.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, OVERWORLD));
        assertEquals(server.caps(), fleetBattle.caps());
    }

    @Test
    void twoKeysThatDifferOnlyInWhitespaceAreRefused() {
        Map<String, String> twice = new LinkedHashMap<>();
        twice.put("caps.max_cells_per_patch", "10");
        twice.put("caps.max_cells_per_patch ", "99");
        String reason = refusal(twice, Set.of());
        assertTrue(reason.contains("caps.max_cells_per_patch") && reason.contains("twice"), reason);
    }

    @Test
    void ceilingsHoldAgainstAHostileFile() {
        String[][] hostile = {
            {"caps.max_joules_per_episode", String.valueOf(CollisionCaps.JOULES_CEILING + 1)},
            {"caps.max_joules_per_episode", String.valueOf(Long.MAX_VALUE)},
            {"caps.max_joules_per_episode", "0"},
            {"caps.max_joules_per_episode", "-5"},
            {"caps.max_cells_per_patch", String.valueOf(CollisionCaps.CELLS_CEILING + 1)},
            {"caps.max_cells_per_patch", "2147483648"},
            {"caps.max_cells_per_patch", "0"},
            {"caps.max_pending_per_ship", String.valueOf(CollisionCaps.PER_SHIP_CEILING + 1)},
            {"caps.max_pending_server", String.valueOf(CollisionCaps.SERVER_CEILING + 1)},
            {"caps.max_pending_server", "1"},
            {"caps.max_impact_speed", "300.0001"},
            {"caps.max_impact_speed", "1000"},
            {"caps.max_impact_speed", "NaN"},
            {"caps.max_impact_speed", "Infinity"},
            {"caps.max_impact_speed", "0"},
            {"caps.max_impact_speed", "-3"},
            {"caps.max_impact_speed", "fast"},
            {"caps.max_cells_per_patch", "lots"},
        };
        for (String[] pair : hostile) {
            assertThrows(IllegalArgumentException.class,
                    () -> CollisionConfigParser.parse(file(pair[0], pair[1]), Set.of()), pair[0] + "=" + pair[1]);
        }
        CollisionCaps ceiling = CollisionConfigParser.parse(file(
                "caps.max_joules_per_episode", String.valueOf(CollisionCaps.JOULES_CEILING),
                "caps.max_cells_per_patch", String.valueOf(CollisionCaps.CELLS_CEILING),
                "caps.max_pending_per_ship", String.valueOf(CollisionCaps.PER_SHIP_CEILING),
                "caps.max_pending_server", String.valueOf(CollisionCaps.SERVER_CEILING),
                "caps.max_impact_speed", "300"), Set.of()).caps();
        assertEquals(CollisionCaps.SPEED_CEILING, ceiling.maxImpactSpeed());
        assertEquals(CollisionCaps.CELLS_CEILING, ceiling.maxCellsPerPatch());
        // Per-ship cap above the server cap is refused too.
        assertThrows(IllegalArgumentException.class, () -> CollisionConfigParser.parse(file(
                "caps.max_pending_per_ship", "200", "caps.max_pending_server", "100"), Set.of()));
    }

    @Test
    void aHostileCalibrationIsRefused() {
        String[][][] hostile = {
            {{"calibration.version", "1"}, {"calibration.eu_per_rate", "5"}, {"calibration.joules_per_rate", "5"}},
            {{"calibration.version", "1"}, {"calibration.eu_per_rate", "0"}, {"calibration.joules_per_rate", "5"}},
            {{"calibration.version", "0"}, {"calibration.eu_per_rate", "1"}, {"calibration.joules_per_rate", "5"}},
            {{"calibration.version", "1"}, {"calibration.eu_per_rate", "1"},
                {"calibration.joules_per_rate", "4294967296"}},
            {{"calibration.version", "99999999999"}, {"calibration.eu_per_rate", "1"},
                {"calibration.joules_per_rate", "5"}},
            {{"calibration.version", "1"}, {"calibration.eu_per_rate", "1"}, {"calibration.joules_per_rate", "5"},
                {"calibration.max_eu", "9007199254740993"}},
            {{"calibration.version", "1"}, {"calibration.eu_per_rate", "1"}},
            {{"calibration.max_eu", "10"}},
        };
        for (String[][] calibration : hostile) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String[] pair : calibration) {
                values.put(pair[0], pair[1]);
            }
            assertThrows(IllegalArgumentException.class, () -> CollisionConfigParser.parse(values, Set.of()),
                    values.toString());
        }
        CollisionConfig good = CollisionConfigParser.parse(file("calibration.version", "3",
                "calibration.eu_per_rate", "2", "calibration.joules_per_rate", "50000"), Set.of());
        assertEquals(new CollisionCalibration(3, 2, 50_000, CollisionConfigParser.DEFAULT_MAX_EU),
                good.calibration().orElseThrow());
        assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                good.energy().convert(new Joules(1_000_000), CollisionLayerKind.SHIELD));
        assertEquals(3, good.energy().calibrationVersion());
    }

    @Test
    void unknownKeysBadValuesAndNewerVersionsRefuseTheWholeFile() {
        assertTrue(refusal(file("gate.shipTerrainDamges", "false"), ALL).contains("unknown collision setting"));
        assertTrue(refusal(file("dimension.nether", "true"), ALL).contains("dimension.nether"));
        assertTrue(refusal(file("colision", "x"), ALL).contains("colision"));
        assertTrue(refusal(file("gate.shipTerrainDamage", "maybe"), ALL).contains("true or false"));
        assertTrue(refusal(file("dimension.space", "1"), ALL).contains("true or false"));
        String newer = refusal(file("version", "2"), ALL);
        assertTrue(newer.contains("newer build"), newer);
        assertTrue(refusal(file("version", "0"), ALL).contains("version"));
        assertTrue(refusal(file("version", "abc"), ALL).contains("version"));
        assertEquals(CollisionConfig.DEFAULTS, CollisionConfigParser.parse(file("version", "1"),
                CollisionGate.IMPLEMENTED));
    }

    @Test
    void theKillSwitchAndAnyUntrustedInputLeaveCollisionsOff() {
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        Map<String, String> valid = file("gate.shipTerrainDamage", "true", "calibration.version", "1",
                "calibration.eu_per_rate", "1", "calibration.joules_per_rate", "1000");
        CollisionConfigLoad on = CollisionConfigFiles.load(null, valid, "c.properties", landed);
        assertEquals(CollisionConfigLoad.Outcome.FILE, on.outcome());
        assertTrue(on.config().anyGateOn());
        assertEquals(on.config(), CollisionConfigFiles.load("on", valid, "c.properties", landed).config());
        for (String off : new String[] {"off", "OFF", " false ", "0", "no"}) {
            CollisionConfigLoad load = CollisionConfigFiles.load(off, valid, "c.properties", landed);
            assertEquals(CollisionConfigLoad.Outcome.KILL_SWITCH, load.outcome(), off);
            assertFalse(load.config().anyGateOn());
            assertTrue(load.config().calibration().isEmpty());
        }
        CollisionConfigLoad garbled = CollisionConfigFiles.load("offf", valid, "c.properties", landed);
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, garbled.outcome());
        assertFalse(garbled.config().anyGateOn());
        CollisionConfigLoad bad = CollisionConfigFiles.load(null, file("nonsense", "1"), "c.properties", landed);
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, bad.outcome());
        assertFalse(bad.config().anyGateOn());
        assertTrue(bad.bootLine().contains("c.properties was refused, collisions are off"), bad.bootLine());
        CollisionConfigLoad missing = CollisionConfigFiles.load(null, null, "c.properties", landed);
        assertEquals(CollisionConfigLoad.Outcome.NO_FILE, missing.outcome());
        assertTrue(missing.bootLine().contains("Collisions: ON; gates on: shipTerrainDamage;")
                && missing.bootLine().contains("calibration v1") && missing.bootLine().contains("defaults"),
                missing.bootLine());
    }

    @Test
    void theEffectiveValuesSayWhereEachCameFrom() {
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        CollisionConfigLoad load = CollisionConfigFiles.load(null, file("gate.shipTerrainDamage", "true",
                "caps.max_cells_per_patch", "64"), "c.properties", landed);
        String text = String.join("\n", load.describe());
        assertTrue(text.contains("gate.shipTerrainDamage = on (file)"), text);
        assertTrue(text.contains("gate.shieldOnShield = off (default)  [not implemented: C6 #673]"), text);
        assertTrue(text.contains("caps.max_cells_per_patch = 64 (file)"), text);
        assertTrue(text.contains("caps.max_impact_speed = 300.0 m/s (default)"), text);
        assertTrue(text.contains("calibration = v1: 1 EU per 1000 J, at most 1000000000 EU per conversion (default)"),
                text);
        assertTrue(load.bootLine().startsWith("Collisions: ON; gates on: shipTerrainDamage;"), load.bootLine());
        String killed = String.join("\n", CollisionConfigFiles.load("off", null, "x", landed).describe());
        assertTrue(killed.contains("-Dvoidcraft.collision=off"), killed);
        assertEquals(CollisionGate.values().length, Arrays.stream(CollisionGate.values())
                .filter(gate -> text.contains("gate." + gate.key() + " =")).count());
    }

    @Test
    void theDampersAreRatedFromTheFileAndNeverBelowOrdinaryFlight() {
        CollisionConfig config = CollisionConfigParser.parse(file("damper.standard_acceleration", "35",
                "damper.capital_pulse", "40", "damper.recovery_permille", "250"), Set.of());
        assertEquals(35.0, config.dampers().standardAcceleration());
        assertEquals(40.0, config.dampers().capitalPulse());
        assertEquals(250, config.dampers().recoveryPermillePerSecond());
        assertEquals(dev.voidcraft.model.gravity.DamperRatings.DEFAULTS.capitalAcceleration(),
                config.dampers().capitalAcceleration());
        assertTrue(refusal(file("damper.standard_acceleration", "19.6"), Set.of())
                .contains("ordinary flight must never leak"));
        assertTrue(refusal(file("damper.transient_joules", "-1"), Set.of()).contains("damper transient"));
        String text = String.join("\n", CollisionConfigFiles.load(null, file("damper.standard_pulse", "12"),
                "c.properties", Set.of()).describe());
        assertTrue(text.contains("damper.standard_pulse = 12.0 m/s (file)"), text);
        assertTrue(text.contains("damper.capital_acceleration = 40.0 m/s^2 (default) (floor 24.0)"), text);
    }
}

package dev.voidcraft.engine.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The data files of the material table: the push columns, the weights of each version, the named rows. */
class MaterialTablesTest {

    private final MaterialTable today = MaterialTables.named(MaterialTables.TODAY);

    /** ADR-0175's table, in kilopascals, kilojoules and grip. */
    @Test
    void hullBlocksHaveTheProfilesOfAdr0175() {
        row("voidcraft:hull_plating", 750, 500, 180, 4_000, 1_600, 0.45);
        row("voidcraft:hull_slope", 750, 500, 180, 4_000, 1_600, 0.45);
        row("voidcraft:canopy_glass", 180, 120, 55, 850, 240, 0.25);
        row("voidcraft:ablative_plate", 400, 280, 95, 1_800, 500, 0.60);
        row("voidcraft:belt_armor", 2_000, 1_500, 500, 20_000, 8_000, 0.50);
        row("voidcraft:spall_liner", 250, 170, 90, 950, 450, 0.60);
        row("voidcraft:bulkhead_plating", 1_500, 850, 260, 6_500, 2_300, 0.50);
        row("voidcraft:reactive_plate", 380, 270, 105, 1_700, 550, 0.50);
        row("voidcraft:slag", 140, 100, 55, 720, 300, 0.70);
        row("voidcraft:catwalk", 160, 100, 45, 550, 180, 0.45);
        row("voidcraft:capital_hull_plate", 1_800, 1_100, 390, 12_000, 4_600, 0.45);
        row("voidcraft:capital_armor", 9_000, 6_500, 2_300, 80_000, 32_000, 0.50);
        row("voidcraft:supercapital_hull_plate", 3_000, 2_000, 700, 24_000, 9_000, 0.45);
        row("voidcraft:supercapital_armor", 14_000, 10_000, 3_500, 160_000, 64_000, 0.50);
        row("voidcraft:strategic_hull_plate", 5_000, 3_500, 1_200, 48_000, 18_000, 0.45);
        row("voidcraft:strategic_armor", 22_000, 16_000, 5_600, 320_000, 128_000, 0.50);
        row("voidcraft:landing_gear", 7_000, 4_000, 200, 800, 350, 0.85);
        row("voidcraft:helm_console", 450, 320, 125, 1_600, 600, 0.50);
        row("minecraft:chest", 450, 320, 125, 1_600, 600, 0.50);
        row("minecraft:stone", 124.96, 93.72, 36.24, 256, 86.8, 0.55);
    }

    private void row(String block, double stand, double hit, double shear, double crush, double tear, double grip) {
        MaterialRow row = find(today, block, Place.HULL);
        assertEquals(List.of(stand * 1e3, hit * 1e3, shear * 1e3, crush * 1e3, tear * 1e3, grip),
                List.of(row.staticStrength(), row.impactStrength(), row.shearStrength(), row.crushWork(),
                        row.tearWork(), row.grip()), block);
        assertTrue(row.touches(), block);
    }

    private static MaterialRow find(MaterialTable table, String block, Place place) {
        Optional<Integer> number = table.find(id(block), place);
        assertTrue(number.isPresent(), table + " has no row for " + block + " in " + place);
        return table.row(number.get());
    }

    private static BlockTypeId id(String name) {
        int colon = name.indexOf(':');
        return new BlockTypeId(name.substring(0, colon), name.substring(colon + 1));
    }

    @Test
    void naturalGroundHasRowsOfItsOwn() {
        for (String soft : List.of("dirt", "grass_block", "sand", "red_sand", "gravel", "clay")) {
            assertEquals(0.3e6, find(today, "minecraft:" + soft, Place.GROUND).crushWork(), soft);
        }
        for (String hard : List.of("stone", "granite", "deepslate", "tuff", "iron_ore", "deepslate_iron_ore")) {
            assertEquals(8e6, find(today, "minecraft:" + hard, Place.GROUND).crushWork(), hard);
        }
    }

    @Test
    void todayWeighsWhatTheGameWeighsNow() {
        weighs(today, "voidcraft:hull_plating", 1_000);
        weighs(today, "voidcraft:hull_slope", 1_000);
        weighs(today, "voidcraft:supercapital_hull_plate", 2_000);
        weighs(today, "voidcraft:strategic_armor", 6_000);
        weighs(today, "voidcraft:reactor_core_strategic", 12_000);
        weighs(today, "voidcraft:breach_field", 1);
        weighs(today, "minecraft:stone", 2_500);
        weighs(today, "minecraft:iron_block", 7_850);
    }

    @Test
    void theOtherVersionsWeighWhatWasWorkedOutForThem() {
        weighs(MaterialTables.named("A"), "voidcraft:hull_plating", 469.2);
        weighs(MaterialTables.named("B"), "voidcraft:hull_plating", 782);
        weighs(MaterialTables.named("C"), "voidcraft:hull_plating", 1_173);
        weighs(MaterialTables.named("B"), "voidcraft:hull_slope", 391);
        weighs(MaterialTables.named("C"), "voidcraft:capital_armor", 4_692);
        weighs(MaterialTables.named("A"), "minecraft:gray_carpet", 18.75);
    }

    /** A weight is a density times a fill times a solid share, and it is kept to a sixteenth of a kilogram. */
    private static void weighs(MaterialTable table, String block, double kilograms) {
        MaterialRow row = find(table, block, Place.HULL);
        assertEquals(kilograms, row.kilograms(), 1.0 / 32.0, table + " " + block);
        assertEquals(row.weight().density() * row.weight().fill() * row.weight().solidShare(), row.kilograms(),
                1.0 / 32.0, table + " " + block);
        assertFalse(row.weight().source().isBlank());
    }

    @Test
    void theVersionsDifferOnlyInWeight() {
        assertTrue(today.rows().size() > 200, today + " has " + today.rows().size() + " rows");
        for (String name : List.of("A", "B", "C")) {
            MaterialTable other = MaterialTables.named(name);
            assertEquals(name, other.name());
            assertEquals(today.version(), other.version());
            assertEquals(today.rows().size(), other.rows().size());
            for (int number = 1; number <= today.rows().size(); number++) {
                MaterialRow row = other.row(number);
                assertEquals(today.row(number), new MaterialRow(row.block(), row.place(), row.touches(),
                        row.staticStrength(), row.impactStrength(), row.shearStrength(), row.crushWork(),
                        row.tearWork(), row.grip(), today.row(number).weight(), row.leftovers()));
            }
        }
    }

    @Test
    void everyGradeOfTheNewSensorsHasAnExplicitHullMaterial() {
        for (String family : List.of("fire_control_array", "long_range_array", "space_sensor", "structural_scanner",
                "planet_scanner", "deep_planet_scanner", "stellar_scanner", "warp_scanner")) {
            for (String grade : List.of("_light", "", "_capital", "_supercapital", "_strategic")) {
                String block = "voidcraft:" + family + grade;
                assertEquals(id(block), find(today, block, Place.HULL).block());
                // The scanner for warp has no override in the game's weight file.
                double mass = family.equals("warp_scanner") ? 1000 : switch (grade) {
                    case "_supercapital" -> 4000;
                    case "_strategic" -> 12000;
                    default -> 1000;
                };
                weighs(today, block, mass);
            }
        }
    }

    @Test
    void namedRowsAreNeverTheDefault() {
        for (String name : List.of("breach_field", "emergency_cable", "helm_console", "tactical_console",
                "pressure_door", "blast_door", "drone_bay_leaf", "landing_gear", "landing_pad")) {
            assertEquals(id("voidcraft:" + name), find(today, "voidcraft:" + name, Place.HULL).block());
        }
        assertEquals(id("minecraft:barrel"), find(today, "minecraft:barrel", Place.HULL).block());
        assertFalse(find(today, "voidcraft:breach_field", Place.HULL).touches(), "a breach field touches nothing");
    }

    @Test
    void anUnknownBlockGetsTheNamedDefault() {
        BlockTypeId unknown = id("somebody:thing");
        for (Place place : Place.values()) {
            int number = today.numberOrDefault(unknown, place);
            assertTrue(number > 0, "no default in " + place);
            assertEquals(MaterialTable.ANY_OTHER, today.row(number).block());
            assertEquals(place, today.row(number).place());
        }
        int planks = today.numberOrDefault(id("minecraft:oak_planks"), Place.GROUND);
        assertTrue(planks > 0, "planks in the ground have no row");
        assertEquals(id("minecraft:oak_planks"), today.row(planks).block(), "a house keeps the row of its blocks");
    }

    @Test
    void theColumnsNothingUsesYetAreEmpty() {
        assertFalse(today.rows().isEmpty());
        for (MaterialRow row : today.rows()) {
            assertEquals(Leftovers.UNKNOWN, row.leftovers(), row.block().toString());
        }
    }
}

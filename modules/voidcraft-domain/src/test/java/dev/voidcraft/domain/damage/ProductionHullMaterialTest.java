package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PenetrationMath;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #134's production armour doctrine, checked against the actual strike arithmetic. */
class ProductionHullMaterialTest {

    private static final List<String> ARMOUR = List.of(
            "ablative_plate", "slag", "hull_plate", "belt_armor", "spall_liner",
            "structural_rib", "reactive_plate");
    private static final List<String> INTERIOR = List.of(
            "grate", "catwalk", "wall_panel", "light_strip");
    private static final List<String> STACK = List.of(
            "ablative_plate", "hull_plate", "belt_armor", "spall_liner");

    @Test
    void exactProductionProfilesAndRemnants() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        assertProfile(catalog, "ablative_plate", 4, 6, 24, "voidcraft:slag");
        assertProfile(catalog, "slag", 2, 3, 4, "minecraft:air");
        assertProfile(catalog, "hull_plate", 12, 5, 12, "minecraft:air");
        assertProfile(catalog, "belt_armor", 40, 12, 40, "minecraft:air");
        assertProfile(catalog, "spall_liner", 6, 2, 0, "minecraft:air");
        assertProfile(catalog, "structural_rib", 20, 4, 8, "minecraft:air");
        assertProfile(catalog, "reactive_plate", 1, 1, 32, "minecraft:air");
        for (String name : INTERIOR) {
            assertProfile(catalog, name, "interior_trim", 2, 1, 0, "minecraft:air");
        }
        assertProfile(catalog, "hull_plating", "hull_plate", 12, 5, 12, "minecraft:air");
        assertEquals(1, catalog.profileOf(id("reactive_plate")).secondary().radiusCells());
        assertEquals(40, catalog.profileOf(id("reactive_plate")).secondary().energy());
    }

    @Test
    void issueWorkedExamplesAreExact() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        assertEquals(List.of(
                new CellStrike(204, 24, 24, 4, 156, 0, true),
                new CellStrike(156, 12, 60, 12, 84, 0, true),
                new CellStrike(84, 40, 36, 3, 0, 8, false)),
                strikeUntilStopped(catalog, 204, STACK));
        assertEquals(List.of(new CellStrike(32, 24, 6, 1, 0, 2, false)),
                strikeUntilStopped(catalog, 32, STACK));
        assertEquals(List.of(new CellStrike(22, 22, 0, 0, 0, 0, false)),
                strikeUntilStopped(catalog, 22, STACK));
    }

    @Test
    void mergedBeamTuningAlsoStopsInBelt() {
        assertEquals(List.of(
                new CellStrike(250, 24, 24, 4, 202, 0, true),
                new CellStrike(202, 12, 60, 12, 130, 0, true),
                new CellStrike(130, 40, 84, 7, 0, 6, false)),
                strikeUntilStopped(ProductionMaterialCatalog.create(), 250, STACK));
    }

    @Test
    void stackOutperformsFourCellsOfObsidianOrPlainHull() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        List<CellStrike> stack = strikeUntilStopped(catalog, 204, STACK);
        List<CellStrike> obsidian = strikeUntilStopped(catalog, 204,
                List.of("minecraft:obsidian", "minecraft:obsidian",
                        "minecraft:obsidian", "minecraft:obsidian"));
        List<CellStrike> hull = strikeUntilStopped(catalog, 204,
                List.of("hull_plate", "hull_plate", "hull_plate", "hull_plate"));
        assertEquals(3, stack.size());
        assertEquals(0, stack.get(stack.size() - 1).leftover());
        assertEquals(2, obsidian.size());
        assertEquals(2, obsidian.get(obsidian.size() - 1).integrityRemoved());
        assertEquals(3, hull.size());
        assertEquals(9, hull.get(hull.size() - 1).integrityRemoved());
        assertEquals(3, stack.get(stack.size() - 1).integrityRemoved());

        // A single 204-energy shot stops in all three walls. Surviving repeat fire is the
        // meaningful equal-depth comparison: every later shot sees persisted integrity and slag.
        assertEquals(List.of(0, 0, 0, 8), repeatShots(catalog, STACK, 204, 4));
        assertEquals(List.of(0, 0, 0, 72), repeatShots(catalog,
                List.of("minecraft:obsidian", "minecraft:obsidian",
                        "minecraft:obsidian", "minecraft:obsidian"), 204, 4));
        assertEquals(List.of(0, 105), repeatShots(catalog,
                List.of("hull_plate", "hull_plate", "hull_plate", "hull_plate"), 204, 2));
    }

    @Test
    void everyBoundaryBouncesAtArmorClassAndConservesEnergy() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        Random random = new Random(134L);
        for (String name : allNames()) {
            MaterialProfile profile = catalog.profileOf(id(name));
            CellStrike bounce = PenetrationMath.strike(profile.armorClass(), profile);
            assertEquals(0, bounce.integrityRemoved(), name);
            assertEquals(profile.armorClass(), bounce.armorSpent(), name);
            assertEquals(0, bounce.leftover(), name);
            CellStrike above = PenetrationMath.strike(profile.armorClass() + 1, profile);
            assertEquals(profile.armorClass(), above.armorSpent(), name);
            for (int i = 0; i < 1000; i++) {
                int energy = random.nextInt(MaterialProfile.MAX_ENERGY + 1);
                CellStrike strike = PenetrationMath.strike(energy, profile);
                assertEquals(energy,
                        strike.armorSpent() + strike.toughnessSpent()
                                + strike.leftover() + strike.stopped(), name);
            }
        }
    }

    @Test
    void defeatedAblativeLeavesSlagAndSecondShotMustDestroyIt() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialProfile outer = catalog.profileOf(id("ablative_plate"));
        CellStrike first = PenetrationMath.strike(48, outer);
        assertTrue(first.destroyed());
        assertEquals(id("slag"), outer.remnant());
        MaterialProfile slag = catalog.profileOf(outer.remnant());
        assertEquals(new CellStrike(10, 4, 6, 2, 0, 0, true),
                PenetrationMath.strike(10, slag));
        assertEquals(BlockTypeId.AIR, slag.remnant());
    }

    @Test
    void reactiveBlastIsBoundedAndInteriorIsNeverAnArmourSubstitute() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialProfile reactive = catalog.profileOf(id("reactive_plate"));
        assertFalse(PenetrationMath.strike(32, reactive).destroyed());
        assertTrue(PenetrationMath.strike(33, reactive).destroyed());
        assertTrue(reactive.secondary().detonates());
        for (String name : INTERIOR) {
            assertEquals(2, catalog.profileOf(id(name)).destroyCost(), name);
        }
    }

    private static void assertProfile(MaterialCatalog catalog, String name, int integrity,
            int toughness, int armor, String remnant) {
        assertProfile(catalog, name, name, integrity, toughness, armor, remnant);
    }

    private static void assertProfile(MaterialCatalog catalog, String name, String profileName,
            int integrity, int toughness, int armor, String remnant) {
        MaterialProfile profile = catalog.profileOf(id(name));
        assertEquals("voidcraft:" + profileName, profile.id().toString(), name);
        assertEquals(integrity, profile.integrity(), name);
        assertEquals(toughness, profile.toughness(), name);
        assertEquals(armor, profile.armorClass(), name);
        assertEquals(remnant, profile.remnant().toString(), name);
    }

    private static BlockTypeId id(String path) {
        String[] parts = path.split(":", 2);
        return parts.length == 2 ? new BlockTypeId(parts[0], parts[1])
                : new BlockTypeId("voidcraft", path);
    }

    private static List<String> allNames() {
        List<String> names = new java.util.ArrayList<>(ARMOUR);
        names.addAll(INTERIOR);
        names.add("hull_plating");
        return names;
    }

    private static List<CellStrike> strikeUntilStopped(MaterialCatalog catalog,
            int energy, List<String> blocks) {
        List<CellStrike> strikes = new java.util.ArrayList<>();
        for (String name : blocks) {
            CellStrike strike = PenetrationMath.strike(energy, catalog.profileOf(id(name)));
            strikes.add(strike);
            energy = strike.leftover();
            if (energy == 0) {
                break;
            }
        }
        return strikes;
    }

    private static List<Integer> repeatShots(MaterialCatalog catalog, List<String> blocks,
            int energyPerShot, int shots) {
        MaterialProfile[] layers = new MaterialProfile[blocks.size()];
        int[] remaining = new int[blocks.size()];
        for (int i = 0; i < blocks.size(); i++) {
            layers[i] = catalog.profileOf(id(blocks.get(i)));
            remaining[i] = layers[i].integrity();
        }
        List<Integer> exitEnergy = new java.util.ArrayList<>();
        for (int shot = 0; shot < shots; shot++) {
            int energy = energyPerShot;
            for (int cell = 0; cell < layers.length && energy > 0; cell++) {
                MaterialProfile layer = layers[cell];
                if (layer == null) {
                    continue;
                }
                CellStrike strike = PenetrationMath.strike(energy, layer, remaining[cell]);
                energy = strike.leftover();
                if (strike.destroyed()) {
                    layers[cell] = layer.remnant().equals(BlockTypeId.AIR)
                            ? null : catalog.profileOf(layer.remnant());
                    remaining[cell] = layers[cell] == null ? 0 : layers[cell].integrity();
                } else {
                    remaining[cell] -= strike.integrityRemoved();
                }
            }
            exitEnergy.add(energy);
        }
        return exitEnergy;
    }
}

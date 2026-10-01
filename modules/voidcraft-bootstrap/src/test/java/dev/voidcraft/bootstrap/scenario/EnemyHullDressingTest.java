package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The enemy hulls' industrial dressing changes how they look and nothing the fight depends on: it
 * never overwrites a block, never stands on a mount's line of fire, leaves the corvette's trunk as
 * reachable as it was, and does not move the raider's centre of mass off the plant its guided
 * rounds are meant to dig toward.
 */
class EnemyHullDressingTest {

    private static final List<ScenarioHulls.RaiderLayout> ESCORT_LAYOUTS = List.of(
            new ScenarioHulls.RaiderLayout(3, 0), new ScenarioHulls.RaiderLayout(4, 4),
            new ScenarioHulls.RaiderLayout(2, -3), new ScenarioHulls.RaiderLayout(6, 1));

    private static final List<ScenarioHulls.RaiderLayout> RAIDER_LAYOUTS = List.of(
            new ScenarioHulls.RaiderLayout(9, 0), new ScenarioHulls.RaiderLayout(7, -2),
            new ScenarioHulls.RaiderLayout(11, 3));

    /** How far ahead of a mount its line is checked: past the widest dressing. */
    private static final int LINE_LENGTH = 40;

    @Test
    @DisplayName("dressing fills only empty cells the hull has not reserved")
    void dressingOnlyFillsWhatIsFree() {
        Blueprint ship = new Blueprint();
        BlockCell taken = new BlockCell(0, 0, 0);
        BlockCell reserved = new BlockCell(1, 0, 0);
        ship.set(taken, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.EAST);
        IndustrialDressing dress = new IndustrialDressing(ship, reserved::equals);
        dress.box(new BlockCell(0, 0, 0), new BlockCell(2, 0, 0), IndustrialDressing.ARMOUR);
        assertEquals(ScenarioHulls.TACTICAL_CONSOLE, ship.blocks().get(taken).type(), "a fitting is never replaced");
        assertEquals(BlockFacing.EAST, ship.blocks().get(taken).facing().orElseThrow());
        assertFalse(ship.blocks().containsKey(reserved), "a reserved cell stays empty");
        assertEquals(IndustrialDressing.ARMOUR, ship.blocks().get(new BlockCell(2, 0, 0)).type());
        dress.run(new BlockCell(0, 3, 0), new BlockCell(4, 3, 0));
        assertEquals(IndustrialDressing.GLOW, ship.blocks().get(new BlockCell(0, 3, 0)).type(), "a run is lit");
        assertEquals(IndustrialDressing.VENT, ship.blocks().get(new BlockCell(2, 3, 0)).type());
    }

    @Test
    @DisplayName("a re-skin replaces plain plating and nothing else")
    void reskinTouchesOnlyPlating() {
        Blueprint ship = new Blueprint();
        ship.fill(new BlockCell(0, 0, 0), new BlockCell(9, 0, 9), ScenarioHulls.PLATING);
        BlockCell conduit = new BlockCell(4, 0, 4);
        BlockCell reserved = new BlockCell(5, 0, 5);
        ship.set(conduit, dev.voidcraft.domain.power.PowerTypes.CONDUIT_BLOCK);
        new IndustrialDressing(ship, reserved::equals).reskin(new BlockCell(0, 0, 0), new BlockCell(9, 0, 9));
        assertEquals(dev.voidcraft.domain.power.PowerTypes.CONDUIT_BLOCK, ship.blocks().get(conduit).type());
        assertEquals(ScenarioHulls.PLATING, ship.blocks().get(reserved).type());
        long plating = ship.blocks().values().stream()
                .filter(each -> each.type().equals(ScenarioHulls.PLATING)).count();
        assertEquals(1, plating, "every other plating cell is re-skinned");
        assertEquals(100, ship.size(), "nothing added or removed");
    }

    @Test
    @DisplayName("no escort's dressing stands on its bow mount's line of fire")
    void escortsKeepTheirLineOfFire() {
        for (ScenarioHulls.RaiderLayout layout : ESCORT_LAYOUTS) {
            for (Blueprint escort : List.of(ScenarioHulls.corvette(layout), ScenarioHulls.gunboat(layout))) {
                int mountY = mountHeight(escort);
                for (int x = 2; x <= LINE_LENGTH; x++) {
                    BlockCell cell = new BlockCell(x, mountY, layout.launcherZ());
                    assertFalse(escort.blocks().containsKey(cell), layout + ": " + cell + " is on the mount's line");
                }
            }
        }
    }

    @Test
    @DisplayName("a beam across a corvette's cabin or up its stern still meets the trunk through one wall")
    void corvetteTrunkStaysReachable() {
        for (ScenarioHulls.RaiderLayout layout : ESCORT_LAYOUTS) {
            Blueprint corvette = ScenarioHulls.corvette(layout);
            int ly = Math.max(2, layout.launcherY());
            int lz = layout.launcherZ();
            for (int x = -7; x <= 0; x++) {
                for (int offset = 4; offset <= 12; offset++) {
                    for (int side : new int[] {-1, 1}) {
                        BlockCell cell = new BlockCell(x, ly, lz + side * offset);
                        assertFalse(corvette.blocks().containsKey(cell), layout + ": " + cell + " shields the trunk");
                    }
                }
            }
            for (int x = -10 - LINE_LENGTH; x <= -10; x++) {
                assertFalse(corvette.blocks().containsKey(new BlockCell(x, ly, lz)), layout + ": stern line at " + x);
            }
        }
    }

    @Test
    @DisplayName("the raider's mounts keep their lines and nothing is built on its front or behind its back run")
    void raiderKeepsItsFrontAndBack() {
        for (ScenarioHulls.RaiderLayout layout : RAIDER_LAYOUTS) {
            Blueprint hull = ScenarioHulls.raiderHull(layout);
            Blueprint dressed = ScenarioHulls.raider(layout);
            for (Map.Entry<BlockCell, Blueprint.Placement> block : hull.blocks().entrySet()) {
                Blueprint.Placement now = dressed.blocks().get(block.getKey());
                boolean reskinned = block.getValue().type().equals(ScenarioHulls.PLATING)
                        && List.of(IndustrialDressing.PANEL, IndustrialDressing.VENT, IndustrialDressing.WINDOW)
                                .contains(now.type());
                assertTrue(reskinned || block.getValue().equals(now), "changed: " + block.getKey() + " " + now);
            }
            for (BlockCell added : dressed.blocks().keySet()) {
                if (!hull.blocks().containsKey(added)) {
                    assertTrue(added.x() <= ScenarioHulls.WALL_FRONT - 1 && added.x() >= ScenarioHulls.WALL_BACK,
                            layout + ": dressing at " + added + " is on the front or behind the back run");
                }
            }
        }
    }

    @Test
    @DisplayName("the raider's dressing only ever pulls its centre of mass toward the plant")
    void raiderCentreOfMassStaysOnThePlant() {
        for (ScenarioHulls.RaiderLayout layout : RAIDER_LAYOUTS) {
            Blueprint hull = ScenarioHulls.raiderHull(layout);
            Blueprint dressed = ScenarioHulls.raider(layout);
            assertTrue(dressed.size() > hull.size() + 40, layout + ": the ends are dressed");
            // The plant's centre: its cell across and up, and between its two cores along the wall.
            double[] plant = {ScenarioHulls.PLANT_X + 0.5, ScenarioHulls.PLANT_Y + 0.5, layout.launcherZ() + 5.0};
            for (boolean engineMasses : new boolean[] {true, false}) {
                double before = distance(centreOfMass(hull, engineMasses), plant);
                double after = distance(centreOfMass(dressed, engineMasses), plant);
                assertTrue(after <= before + 1.0e-9, layout + (engineMasses ? " engine" : " uniform")
                        + " masses: " + before + " -> " + after + " from the plant");
            }
        }
    }

    @Test
    @DisplayName("every cell of the raider's dressing has its reflection through the plant, of the same block")
    void raiderDressingIsPointSymmetric() {
        ScenarioHulls.RaiderLayout layout = RAIDER_LAYOUTS.get(0);
        Blueprint hull = ScenarioHulls.raiderHull(layout);
        Blueprint dressed = ScenarioHulls.raider(layout);
        int zLow = layout.launcherZ() - 10;
        int zHigh = layout.launcherZ() + 19;
        for (Map.Entry<BlockCell, Blueprint.Placement> block : dressed.blocks().entrySet()) {
            if (hull.blocks().containsKey(block.getKey())) {
                continue;
            }
            BlockCell twin = ScenarioHulls.throughPlant(block.getKey(), zLow, zHigh);
            assertTrue(dressed.blocks().containsKey(twin) && !hull.blocks().containsKey(twin), block.getKey()
                    + " has no twin at " + twin);
            assertEquals(block.getValue().type(), dressed.blocks().get(twin).type(), block.getKey() + " vs " + twin);
        }
    }

    private static double distance(double[] a, double[] b) {
        return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
    }

    @Test
    @DisplayName("the drone's face toward the Endeavour is untouched")
    void droneFaceIsUntouched() {
        Blueprint drone = EndeavourHull.targetDrone();
        for (BlockCell cell : drone.blocks().keySet()) {
            boolean mount = cell.equals(EndeavourHull.DRONE_BEAM) || cell.equals(EndeavourHull.DRONE_EMITTER);
            assertTrue(cell.z() >= -3 || mount, cell + " stands forward of the drone's face");
        }
    }

    private static int mountHeight(Blueprint escort) {
        return escort.blocks().entrySet().stream()
                .filter(each -> dev.voidcraft.domain.component.GradedBlocks.isVariantOf(each.getValue().type(),
                        dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT_BLOCK,
                        dev.voidcraft.domain.weapon.WeaponTypes.BEAM_GRADES))
                .map(each -> each.getKey().y()).findFirst().orElseThrow();
    }

    /**
     * The centre of mass with Valkyrien Skies' own block masses (its {@code vs_mass} data): stone and
     * dispensers 2,500 kg, black concrete 2,400, emerald 2,750, reinforced deepslate 4,000,
     * froglight 800, iron bars 250, and 1,000 for a block it does not list, which every Voidcraft
     * block is; or, with {@code engineMasses} false, one for every block, as the in-process world weighs them.
     */
    private static double[] centreOfMass(Blueprint ship, boolean engineMasses) {
        Map<String, Double> masses = Map.of("minecraft:stone", 2500.0, "minecraft:dispenser", 2500.0,
                "minecraft:black_concrete", 2400.0, "minecraft:emerald_block", 2750.0,
                "minecraft:reinforced_deepslate", 4000.0, "minecraft:verdant_froglight", 800.0,
                "minecraft:iron_bars", 250.0);
        double total = 0.0;
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (Map.Entry<BlockCell, Blueprint.Placement> block : ship.blocks().entrySet()) {
            BlockTypeId type = block.getValue().type();
            double mass = engineMasses ? masses.getOrDefault(type.namespace() + ":" + type.path(), 1000.0) : 1.0;
            total += mass;
            x += mass * (block.getKey().x() + 0.5);
            y += mass * (block.getKey().y() + 0.5);
            z += mass * (block.getKey().z() + 0.5);
        }
        return new double[] {x / total, y / total, z / total};
    }
}

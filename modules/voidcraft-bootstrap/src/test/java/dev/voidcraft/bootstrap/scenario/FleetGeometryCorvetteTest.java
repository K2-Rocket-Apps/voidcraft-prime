package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The fleet scenario's geometry: a corvette turned to face any quarter still fires straight down the
 * line to the cell it is laid on, and stands on its own pad.
 */
class FleetGeometryCorvetteTest {

    @Test
    @DisplayName("a turn moves +X to the facing asked for, and every block's facing with it")
    void turningABlueprint() {
        Blueprint one = new Blueprint();
        one.set(new BlockCell(1, 2, 0), WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        one.set(new BlockCell(0, 0, 1), WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.UP);
        Blueprint south = one.turned(BlockFacing.SOUTH);
        assertEquals(BlockFacing.SOUTH, south.blocks().get(new BlockCell(0, 2, 1)).facing().orElseThrow());
        assertEquals(BlockFacing.UP, south.blocks().get(new BlockCell(-1, 0, 0)).facing().orElseThrow(),
                "up stays up");
        assertEquals(BlockFacing.WEST, one.turned(BlockFacing.WEST).blocks().get(new BlockCell(-1, 2, 0)).facing()
                .orElseThrow());
        assertEquals(BlockFacing.NORTH, one.turned(BlockFacing.NORTH).blocks().get(new BlockCell(0, 2, -1)).facing()
                .orElseThrow());
        assertEquals(one.blocks(), one.turned(BlockFacing.EAST).blocks());
        assertThrows(IllegalArgumentException.class, () -> one.turned(BlockFacing.UP));
    }

    @Test
    @DisplayName("a ship on a bearing faces the point it stands off, and only whole quarters exist")
    void facingFromBearing() {
        assertEquals(BlockFacing.EAST, FleetGeometry.facingFrom(0.0));
        assertEquals(BlockFacing.SOUTH, FleetGeometry.facingFrom(90.0));
        assertEquals(BlockFacing.WEST, FleetGeometry.facingFrom(180.0));
        assertEquals(BlockFacing.NORTH, FleetGeometry.facingFrom(270.0));
        assertThrows(IllegalArgumentException.class, () -> FleetGeometry.facingFrom(45.0));
    }

    @Test
    @DisplayName("turned any way, a corvette's turret fires down the line to its aim, and it fits its pad")
    void everyFacingLinesUp() {
        // A freshly assembled ship: its shipyard frame is the world shifted, with no rotation.
        ModelPoint yard = new ModelPoint(28_000_000.0, 64.0, 12_000.0);
        WorldPoint world = new WorldPoint(40.0, -60.0, 70.0);
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, yard, world, Rotation.IDENTITY, 1.0);
        BlockCell plate = new BlockCell(28_000_000, 64, 12_000);
        for (double bearing : new double[] {0.0, 90.0, 180.0, 270.0}) {
            BlockFacing facing = FleetGeometry.facingFrom(bearing);
            // The aim: 60 m ahead of the plate along the facing, three up and a few cells across.
            int across = 4;
            WorldPoint aim = switch (facing) {
                case EAST -> new WorldPoint(world.x() + 60.5, world.y() + 3.5, world.z() + across + 0.5);
                case WEST -> new WorldPoint(world.x() - 59.5, world.y() + 3.5, world.z() + across + 0.5);
                case SOUTH -> new WorldPoint(world.x() + across + 0.5, world.y() + 3.5, world.z() + 60.5);
                default -> new WorldPoint(world.x() + across + 0.5, world.y() + 3.5, world.z() - 59.5);
            };
            ScenarioHulls.RaiderLayout layout = FleetGeometry.corvetteLayout(frame, plate, aim, facing);
            Blueprint corvette = ScenarioHulls.corvette(layout).turned(facing);
            BlockCell turret = corvette.blocks().entrySet().stream()
                    .filter(each -> each.getValue().type().equals(ScenarioHulls.CORVETTE_TURRET))
                    .map(Map.Entry::getKey).findFirst().orElseThrow();
            assertEquals(facing, corvette.blocks().get(turret).facing().orElseThrow(), bearing + ": turret facing");
            ModelPoint local = frame.toModel(aim);
            BlockCell target = new BlockCell((int) Math.floor(local.x()) - plate.x(),
                    (int) Math.floor(local.y()) - plate.y(), (int) Math.floor(local.z()) - plate.z());
            // On the line: the same height, and the same cell across the facing axis.
            assertEquals(target.y(), turret.y(), bearing + ": turret height");
            if (facing == BlockFacing.EAST || facing == BlockFacing.WEST) {
                assertEquals(target.z(), turret.z(), bearing + ": turret line across");
            } else {
                assertEquals(target.x(), turret.x(), bearing + ": turret line across");
            }
            BlockRegion pad = FleetGeometry.corvettePad(new BlockCell(0, 1, 0), facing);
            for (BlockCell cell : corvette.blocks().keySet()) {
                assertTrue(cell.x() >= pad.min().x() && cell.x() <= pad.max().x()
                        && cell.z() >= pad.min().z() && cell.z() <= pad.max().z(),
                        bearing + ": " + cell + " off its pad " + pad.min() + ".." + pad.max());
            }
        }
    }
}

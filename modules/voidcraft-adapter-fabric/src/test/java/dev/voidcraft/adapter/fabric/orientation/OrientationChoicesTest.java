package dev.voidcraft.adapter.fabric.orientation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import java.io.PrintStream;
import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The dialog's side names must be the ship's own sides, or a builder aims every mount wrong. */
class OrientationChoicesTest {

    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @Test
    @DisplayName("aboard a ship, each facing is named by the side of the ship it points at")
    void sidesAreTheShipsOwnSides() {
        // Ship-local +Z is the bow and +X is port (ADR-0006, ADR-0062); a placed block's facing
        // becomes a ship-local axis through BlockFacingAxes, so the names must agree with it.
        assertEquals("bow", OrientationChoices.sideKey(Direction.SOUTH, true));
        assertEquals(new ModelVector(0, 0, 1), BlockFacingAxes.shipLocalAxis(BlockFacing.SOUTH));
        assertEquals("port", OrientationChoices.sideKey(Direction.EAST, true));
        assertEquals(new ModelVector(1, 0, 0), BlockFacingAxes.shipLocalAxis(BlockFacing.EAST));
        assertEquals("stern", OrientationChoices.sideKey(Direction.NORTH, true));
        assertEquals("starboard", OrientationChoices.sideKey(Direction.WEST, true));
        assertEquals("dorsal", OrientationChoices.sideKey(Direction.UP, true));
        assertEquals("ventral", OrientationChoices.sideKey(Direction.DOWN, true));
        assertEquals("south", OrientationChoices.sideKey(Direction.SOUTH, false), "on the ground, the compass");
    }

    @Test
    @DisplayName("a nozzle turned to exhaust astern pushes her toward the bow, as the dialog says")
    void exhaustAsternPushesTowardTheBow() {
        // The exhaust goes where the nozzle faces and the push is opposed (ThrusterDiscoveryRules).
        assertEquals(new ModelVector(0, 0, 1), BlockFacingAxes.opposedShipLocalAxis(BlockFacing.NORTH));
        assertEquals("stern", OrientationChoices.sideKey(Direction.NORTH, true));
        assertEquals("bow", OrientationChoices.sideKey(Direction.NORTH.getOpposite(), true));
    }

    @Test
    @DisplayName("the dialog offers every facing a block allows, bow first, and no other")
    void choicesFollowTheProperty() {
        assertEquals(List.of(Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST, Direction.UP,
                Direction.DOWN), OrientationChoices.choices(DirectionProperty.create("facing", Direction.values())));
        assertEquals(List.of(Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST),
                OrientationChoices.choices(
                DirectionProperty.create("facing", Direction.Plane.HORIZONTAL)));
    }

    @Test
    @DisplayName("pre-placement selection accepts only a direction the block allows")
    void selectionRejectsUnsupportedDirection() {
        DirectionProperty horizontal = DirectionProperty.create("facing", Direction.Plane.HORIZONTAL);

        assertEquals(Optional.of(Direction.EAST), OrientationChoices.select(horizontal, Direction.EAST));
        assertTrue(OrientationChoices.select(horizontal, Direction.UP).isEmpty());
    }

    @Test
    @DisplayName("delayed placement rejects changed target, proposed state, or placement cell")
    void placementSnapshotRejectsChangedWorldState() {
        BlockPos target = new BlockPos(0, 64, 0);
        BlockPos placement = target.above();
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(target), Direction.UP, target, false);
        BlockState targetState = Blocks.STONE.defaultBlockState();
        BlockState proposed = Blocks.DIRT.defaultBlockState();
        BlockState changed = Blocks.GRAVEL.defaultBlockState();
        OrientationMenu.Placement snapshot = new OrientationMenu.Placement(InteractionHand.MAIN_HAND, hit, target,
                targetState, placement, new ItemStack(Items.STONE), proposed);

        assertTrue(OrientationMenu.placementSnapshotMatches(new ItemStack(Items.STONE), snapshot));
        assertFalse(OrientationMenu.placementSnapshotMatches(new ItemStack(Items.STONE, 2), snapshot));
        assertTrue(OrientationMenu.placementSnapshotMatches(targetState, snapshot, placement, proposed));
        assertFalse(OrientationMenu.placementSnapshotMatches(changed, snapshot, placement, proposed));
        assertFalse(OrientationMenu.placementSnapshotMatches(targetState, snapshot, placement.east(), proposed));
        assertFalse(OrientationMenu.placementSnapshotMatches(targetState, snapshot, placement, changed));
    }
}

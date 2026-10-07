package dev.voidcraft.adapter.fabric.orientation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The dialog's side names must be the ship's own sides, or a builder aims every mount wrong. */
class OrientationChoicesTest {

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
}

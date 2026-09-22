package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The block-facing to ship-local-axis boundary, over all six facings and both directions. */
class BlockFacingAxesTest {

    @Test
    @DisplayName("each facing converts to the unit ship axis its own steps name")
    void eachFacingConvertsToItsOwnSteps() {
        for (BlockFacing facing : BlockFacing.values()) {
            ModelVector axis = BlockFacingAxes.shipLocalAxis(facing);
            assertEquals(facing.stepX(), axis.x(), facing + " x");
            assertEquals(facing.stepY(), axis.y(), facing + " y");
            assertEquals(facing.stepZ(), axis.z(), facing + " z");
            assertEquals(1.0, axis.length(), 1e-12, facing + " must be a unit axis");
        }
    }

    @Test
    @DisplayName("the six axes are six distinct directions, not four with a duplicate")
    void theSixAxesAreDistinct() {
        Set<ModelVector> axes = new HashSet<>();
        for (BlockFacing facing : BlockFacing.values()) {
            assertTrue(axes.add(BlockFacingAxes.shipLocalAxis(facing)),
                    facing + " converts to an axis another facing already claimed");
        }
        assertEquals(6, axes.size());
    }

    @Test
    @DisplayName("the opposed axis is the opposite facing's axis, and never the same one")
    void opposedIsTheOtherEndOfTheSameAxis() {
        for (BlockFacing facing : BlockFacing.values()) {
            ModelVector forward = BlockFacingAxes.shipLocalAxis(facing);
            ModelVector opposed = BlockFacingAxes.opposedShipLocalAxis(facing);
            assertEquals(BlockFacingAxes.shipLocalAxis(facing.opposite()), opposed, facing.toString());
            assertNotEquals(forward, opposed, facing + " opposed itself");
            assertEquals(-1.0, forward.dot(opposed), 1e-12, facing + " is not antiparallel to itself");
            assertEquals(ModelVector.ZERO, forward.plus(opposed), facing + " pair does not cancel");
        }
    }

    @Test
    @DisplayName("every facing round-trips through the axis and back")
    void axisRoundTripsToTheSameFacing() {
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(facing, BlockFacingAxes.facingOf(BlockFacingAxes.shipLocalAxis(facing)));
        }
    }

    @Test
    @DisplayName("a negated axis resolves, because a negative zero is still a zero")
    void negatedAxesResolveDespiteSignedZeros() {
        // The single most obvious argument to facingOf is an exhaust direction, and
        // ActuatorPlumeSample builds one as thrustDirection.scaled(-1.0) — which turns both zero
        // components into -0.0. ModelVector is a record of doubles, so its own equals uses
        // Double.compare and -0.0 != 0.0: with record equality this threw for all six facings,
        // with a message that read as though the caller had passed an off-axis vector.
        for (BlockFacing facing : BlockFacing.values()) {
            ModelVector negated = BlockFacingAxes.shipLocalAxis(facing).scaled(-1.0);
            assertEquals(facing.opposite(), BlockFacingAxes.facingOf(negated),
                    "the negation of " + facing + " (" + negated + ") did not resolve");
        }
        assertEquals(BlockFacing.UP, BlockFacingAxes.facingOf(new ModelVector(-0.0, 1.0, -0.0)));
        assertEquals(BlockFacing.EAST, BlockFacingAxes.facingOf(new ModelVector(1.0, -0.0, -0.0)));
    }

    @Test
    @DisplayName("no facing's axis carries a negative zero, which callers depend on")
    void noAxisCarriesANegativeZero() {
        // ComponentPlacement equality and the exact assertions in VsBlockFacingParityTest both
        // rest on this. Building the vector from int steps is what guarantees it; the obvious
        // simplification of opposedShipLocalAxis to shipLocalAxis(f).scaled(-1.0) would not.
        for (BlockFacing facing : BlockFacing.values()) {
            for (ModelVector axis : new ModelVector[] {
                    BlockFacingAxes.shipLocalAxis(facing),
                    BlockFacingAxes.opposedShipLocalAxis(facing)}) {
                assertEquals(0, Double.compare(Math.abs(axis.x()), Math.abs(axis.x())));
                assertFalse(isNegativeZero(axis.x()), facing + " x is a negative zero");
                assertFalse(isNegativeZero(axis.y()), facing + " y is a negative zero");
                assertFalse(isNegativeZero(axis.z()), facing + " z is a negative zero");
            }
        }
    }

    private static boolean isNegativeZero(double value) {
        return Double.doubleToRawLongBits(value) == Double.doubleToRawLongBits(-0.0);
    }

    @Test
    @DisplayName("a direction that is not exactly an axis is refused rather than snapped")
    void offAxisIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> BlockFacingAxes.facingOf(new ModelVector(1, 1, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> BlockFacingAxes.facingOf(new ModelVector(0.99, 0, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> BlockFacingAxes.facingOf(ModelVector.ZERO));
    }

    @Test
    @DisplayName("opposite() is an involution that pairs the six facings into three axes")
    void oppositePairsTheSixIntoThree() {
        EnumSet<BlockFacing> seen = EnumSet.noneOf(BlockFacing.class);
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(facing, facing.opposite().opposite(), facing + " is not its own double opposite");
            assertNotEquals(facing, facing.opposite());
            seen.add(facing);
            seen.add(facing.opposite());
        }
        assertEquals(6, seen.size());
    }

    @Test
    @DisplayName("ofSteps resolves every facing's own steps and refuses anything else")
    void ofStepsResolvesEachFacing() {
        for (BlockFacing facing : BlockFacing.values()) {
            assertEquals(facing, BlockFacing.ofSteps(facing.stepX(), facing.stepY(), facing.stepZ()));
        }
        assertThrows(IllegalArgumentException.class, () -> BlockFacing.ofSteps(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> BlockFacing.ofSteps(1, 1, 0));
    }

    @Test
    @DisplayName("stepping a cell along a facing lands on the neighbour that facing names")
    void neighbourStepsOneCell() {
        BlockCell origin = new BlockCell(4, 5, 6);
        assertEquals(new BlockCell(4, 5, 5), BlockFacing.NORTH.neighbourOf(origin));
        assertEquals(new BlockCell(4, 5, 7), BlockFacing.SOUTH.neighbourOf(origin));
        assertEquals(new BlockCell(3, 5, 6), BlockFacing.WEST.neighbourOf(origin));
        assertEquals(new BlockCell(5, 5, 6), BlockFacing.EAST.neighbourOf(origin));
        assertEquals(new BlockCell(4, 6, 6), BlockFacing.UP.neighbourOf(origin));
        assertEquals(new BlockCell(4, 4, 6), BlockFacing.DOWN.neighbourOf(origin));
    }
}

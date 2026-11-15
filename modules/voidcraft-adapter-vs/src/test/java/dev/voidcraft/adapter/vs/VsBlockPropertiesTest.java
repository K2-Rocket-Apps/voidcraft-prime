package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockProperties;
import java.io.PrintStream;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0144: the state properties other than the facing, read from and written to real Minecraft block states, which are
 * the oracle: a stair's half and shape and a log's axis are what a builder chose, and a ship copy must put them back.
 */
class VsBlockPropertiesTest {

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

    private static BlockState upsideDownInnerStair() {
        return Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST)
                .setValue(BlockStateProperties.HALF, Half.TOP)
                .setValue(BlockStateProperties.STAIRS_SHAPE, StairsShape.INNER_LEFT)
                .setValue(BlockStateProperties.WATERLOGGED, true);
    }

    @Test
    @DisplayName("everything a state declares but its facing is read, in Minecraft's own spelling")
    void readsEveryPropertyButTheFacing() {
        BlockProperties read = VsBlockProperties.of(upsideDownInnerStair());
        assertEquals(Map.of("half", "top", "shape", "inner_left", "waterlogged", "true"), read.values());
        assertFalse(read.values().containsKey("facing"), "the facing has its own field");
    }

    @Test
    @DisplayName("a block with no properties, or only a facing, reads as none")
    void plainBlocksReadAsNone() {
        assertSame(BlockProperties.NONE, VsBlockProperties.of(Blocks.STONE.defaultBlockState()));
        assertTrue(VsBlockProperties.of(Blocks.FURNACE.defaultBlockState()).values().keySet().stream()
                .noneMatch("facing"::equals));
        assertEquals(Map.of("axis", "x"), VsBlockProperties.of(Blocks.OAK_LOG.defaultBlockState()
                .setValue(BlockStateProperties.AXIS, Direction.Axis.X)).values());
    }

    @Test
    @DisplayName("written to a default state, the properties give back the state that was read")
    void roundTrip() {
        BlockState original = upsideDownInnerStair();
        BlockState facingOnly = VsBlockFacings.applyFacing(Blocks.OAK_STAIRS.defaultBlockState(),
                VsBlockFacings.facingOf(original));
        assertFalse(facingOnly.equals(original), "the facing alone is not the state");
        assertEquals(original, VsBlockProperties.apply(facingOnly, VsBlockProperties.of(original)));
    }

    @Test
    @DisplayName("a property the block does not declare, or a value it refuses, changes nothing")
    void unknownIsIgnoredNotRefused() {
        BlockState stairs = Blocks.OAK_STAIRS.defaultBlockState();
        assertSame(stairs, VsBlockProperties.apply(stairs, BlockProperties.NONE));
        assertEquals(stairs, VsBlockProperties.apply(stairs, BlockProperties.of(Map.of("flight_style", "3"))));
        assertEquals(stairs, VsBlockProperties.apply(stairs, BlockProperties.of(Map.of("half", "sideways"))));
        BlockState partly = VsBlockProperties.apply(stairs,
                BlockProperties.of(Map.of("half", "top", "shape", "no_such_shape")));
        assertEquals(Half.TOP, partly.getValue(BlockStateProperties.HALF), "the good one is applied");
        assertEquals(StairsShape.STRAIGHT, partly.getValue(BlockStateProperties.STAIRS_SHAPE));
    }

    @Test
    @DisplayName("a block that rewrites its own state as it is placed still counts as written if properties were named")
    void selfNormalisingBlocksSettle() {
        // A hopper copied with enabled=false comes back enabled when it is placed beside nothing powering it.
        BlockState asked = VsBlockProperties.apply(Blocks.HOPPER.defaultBlockState(),
                BlockProperties.of(Map.of("enabled", "false")));
        BlockState came = Blocks.HOPPER.defaultBlockState();
        assertFalse(asked.equals(came), "the request differs from what the world holds");
        BlockProperties named = BlockProperties.of(Map.of("enabled", "false"));
        assertTrue(VsBlockProperties.settledAs(asked, came, named));
        // Redstone dust: power is the world's to decide.
        BlockState dust = VsBlockProperties.apply(Blocks.REDSTONE_WIRE.defaultBlockState(),
                BlockProperties.of(Map.of("power", "9")));
        assertTrue(VsBlockProperties.settledAs(dust, Blocks.REDSTONE_WIRE.defaultBlockState(),
                BlockProperties.of(Map.of("power", "9"))));
    }

    @Test
    @DisplayName("a write is still refused if the block or facing is not what was asked, or no properties were named")
    void otherDifferencesAreStillRefused() {
        BlockProperties named = BlockProperties.of(Map.of("half", "top"));
        BlockState east = Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        BlockState west = east.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        assertFalse(VsBlockProperties.settledAs(east, west, named), "a facing that did not take is a failed write");
        assertFalse(VsBlockProperties.settledAs(east, Blocks.STONE.defaultBlockState(), named),
                "so is another block");
        BlockState top = east.setValue(BlockStateProperties.HALF, Half.TOP);
        assertFalse(VsBlockProperties.settledAs(top, east, BlockProperties.NONE),
                "and a plan that named no properties is checked exactly as before");
        assertTrue(VsBlockProperties.settledAs(top, top, BlockProperties.NONE));
    }

    @Test
    @DisplayName("applying properties never turns the block: the facing is not theirs to set")
    void doesNotTouchTheFacing() {
        BlockState east = Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        BlockState applied = VsBlockProperties.apply(east, BlockProperties.of(Map.of("facing", "south",
                "half", "top")));
        assertEquals(Direction.EAST, applied.getValue(BlockStateProperties.HORIZONTAL_FACING));
        assertEquals(Half.TOP, applied.getValue(BlockStateProperties.HALF));
    }
}

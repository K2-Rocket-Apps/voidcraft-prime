package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockFacing;
import java.io.PrintStream;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0048 Amendment 1: a block that declares {@code aimed} beside its {@code facing} (a shield emitter) reports its
 * facing only once it was aimed, so every emitter of an older world, and every one a hull generator builds without
 * naming a facing, is sampled with none and keeps the face its position implies.
 *
 * <p>Real Minecraft block states are the oracle, built from a state definition with the same two properties the
 * emitter block declares (constructing the Voidcraft block itself needs Fabric's launch).
 */
class VsBlockFacingsAimTest {

    private static final BooleanProperty AIMED = BooleanProperty.create("aimed");

    private static StateDefinition<Block, BlockState> emitterStates;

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
        emitterStates = new StateDefinition.Builder<Block, BlockState>(Blocks.STONE)
                .add(BlockStateProperties.FACING, AIMED)
                .create(Block::defaultBlockState, BlockState::new);
    }

    private static BlockState emitter(Direction facing, boolean aimed) {
        return emitterStates.any().setValue(BlockStateProperties.FACING, facing).setValue(AIMED, aimed);
    }

    @Test
    @DisplayName("an unaimed emitter is sampled with no facing, whatever its facing property holds")
    void unaimedHasNoFacing() {
        for (Direction direction : Direction.values()) {
            assertEquals(Optional.empty(), VsBlockFacings.facingOf(emitter(direction, false)), direction.name());
        }
    }

    @Test
    @DisplayName("an aimed emitter is sampled with the side it was put on")
    void aimedReportsItsFacing() {
        assertEquals(Optional.of(BlockFacing.UP), VsBlockFacings.facingOf(emitter(Direction.UP, true)));
        assertEquals(Optional.of(BlockFacing.EAST), VsBlockFacings.facingOf(emitter(Direction.EAST, true)));
    }

    @Test
    @DisplayName("writing a facing back aims the block, so a restored emitter shields the side it was put on")
    void applyingAFacingAims() {
        BlockState restored = VsBlockFacings.applyFacing(emitter(Direction.UP, false), Optional.of(BlockFacing.DOWN));
        assertTrue(restored.getValue(AIMED));
        assertEquals(Direction.DOWN, restored.getValue(BlockStateProperties.FACING));
        assertEquals(Optional.of(BlockFacing.DOWN), VsBlockFacings.facingOf(restored));
        BlockState untouched = VsBlockFacings.applyFacing(emitter(Direction.UP, false), Optional.empty());
        assertFalse(untouched.getValue(AIMED), "no facing named, nothing aimed: a generated hull's emitter");
    }

    @Test
    @DisplayName("a block with a facing and no aim flag reports its facing exactly as before")
    void blocksWithoutTheFlagAreUnchanged() {
        BlockState furnace = Blocks.FURNACE.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        assertEquals(Optional.of(BlockFacing.WEST), VsBlockFacings.facingOf(furnace));
        assertEquals(furnace.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST),
                VsBlockFacings.applyFacing(furnace, Optional.of(BlockFacing.EAST)));
    }
}

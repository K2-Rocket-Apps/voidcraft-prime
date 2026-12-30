package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * ADR-0182 Amendment 2, the client's half: a break-in hull's outside blocks, held beside her far hull in the break-in
 * store, keyed by the same engine id and incarnation and dropped with her, and read as the game's own block states at
 * ship-local cells for the picture to draw (Opus 5.6's). Until they are complete her far hull is what is drawn.
 */
class BreachHullBlocksTest {

    private static final long SHIP = 77;
    private static final BlockSection.Entry GLASS = new BlockSection.Entry(new BlockTypeId("minecraft", "glass"),
            true, Optional.empty(), BlockProperties.NONE);
    private static final BlockSection.Entry STAIRS = new BlockSection.Entry(
            new BlockTypeId("minecraft", "oak_stairs"), true, Optional.of(BlockFacing.EAST),
            BlockProperties.of(Map.of("half", "top", "shape", "straight", "waterlogged", "false")));
    private static final BlockSection.Entry UNKNOWN = new BlockSection.Entry(
            new BlockTypeId("voidcraft", "no_such_block"), true, Optional.empty(), BlockProperties.NONE);

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void empty() {
        FarHullClient.reset();
    }

    /** Glass at (1, 2, 3), stairs at (2, 2, 3), the unknown at (3, 2, 3); sections from x = 0 up, one each. */
    private static HullBlockShell shell(int sections) {
        List<HullBlockShell.Section> list = new ArrayList<>();
        int blocks = 0;
        for (int s = 0; s < sections; s++) {
            short[] cells = new short[BlockSection.CELLS];
            cells[BlockSection.index(1, 2, 3)] = 1;
            cells[BlockSection.index(2, 2, 3)] = 2;
            cells[BlockSection.index(3, 2, 3)] = 3;
            list.add(new HullBlockShell.Section(new BlockCell(16 * s, 0, 0), cells, 3));
            blocks += 3;
        }
        return new HullBlockShell(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(16 * sections - 1, 15,
                15)), List.of(GLASS, STAIRS, UNKNOWN), list, blocks);
    }

    private static List<FarHullBlocksWire.Piece> pieces(int incarnation, int revision, HullBlockShell shell) {
        List<FarHullBlocksWire.Piece> pieces = new ArrayList<>();
        for (byte[] message : FarHullBlocksWire.messages(SHIP, incarnation, revision,
                FarHullBlocksWire.bodies(shell))) {
            pieces.add(FarHullBlocksWire.decodePiece(message));
        }
        return pieces;
    }

    private static void shownInBreach(int incarnation) {
        FarHullClient.takeBreach(new FarHullWire.Motion(1, List.of(new FarHullEntry.Update(SHIP, incarnation, 5,
                WorldPoint.ORIGIN, ModelPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f,
                0))), FarHullClient.now());
    }

    @Test
    void herBlocksAreTheGamesOwnStatesAtHerShipLocalCells() {
        shownInBreach(2);
        for (FarHullBlocksWire.Piece piece : pieces(2, 1, shell(3))) {
            FarHullClient.takeBlocks(piece);
        }
        BreachHullBlocks blocks = FarHullClient.breachBlocks(SHIP).orElseThrow();
        assertTrue(blocks.complete());
        assertEquals(new BlockCell(0, 0, 0), blocks.min());
        assertEquals(new BlockCell(47, 15, 15), blocks.max());
        assertEquals(Blocks.GLASS.defaultBlockState(), blocks.at(17, 2, 3));
        BlockState stairs = blocks.at(2, 2, 3);
        assertEquals(Blocks.OAK_STAIRS, stairs.getBlock());
        assertEquals(Direction.EAST, stairs.getValue(StairBlock.FACING));
        assertEquals(Half.TOP, stairs.getValue(StairBlock.HALF));
        assertEquals(Blocks.AIR.defaultBlockState(), blocks.at(3, 2, 3), "a block this client does not know");
        assertEquals(Blocks.AIR.defaultBlockState(), blocks.at(5, 5, 5), "nothing was sent there");
        assertEquals(Blocks.AIR.defaultBlockState(), blocks.at(-40, 2, 3), "outside her");
        assertEquals(3, blocks.sections().size());
        assertTrue(blocks.sections().stream().allMatch(section -> section.blocks() > 0));
        assertEquals(new BlockCell(16, 0, 0), blocks.sections().get(1).min());
        assertEquals(9, blocks.blocks());
    }

    @Test
    void herVersionMovesAsMoreComesAndSheIsCompleteOnlyWhenWhole() {
        shownInBreach(2);
        List<FarHullBlocksWire.Piece> pieces = pieces(2, 1, shell(40));
        assertTrue(pieces.size() >= 3, () -> pieces.size() + " pieces");
        FarHullClient.takeBlocks(pieces.get(0));
        FarHullClient.takeBlocks(pieces.get(1));
        BreachHullBlocks first = FarHullClient.breachBlocks(SHIP).orElseThrow();
        assertFalse(first.complete(), "her far hull is drawn until she is whole");
        for (FarHullBlocksWire.Piece piece : pieces.subList(2, pieces.size())) {
            FarHullClient.takeBlocks(piece);
        }
        BreachHullBlocks whole = FarHullClient.breachBlocks(SHIP).orElseThrow();
        assertTrue(whole.complete());
        assertNotEquals(first.version(), whole.version());
        assertEquals(whole.version(), FarHullClient.breachBlocks(SHIP).orElseThrow().version(), "kept, not remade");
    }

    @Test
    void sheIsTakenOnlyAsTheBreakInShowsHerAndDroppedWithHer() {
        for (FarHullBlocksWire.Piece piece : pieces(2, 1, shell(1))) {
            FarHullClient.takeBlocks(piece);
        }
        assertTrue(FarHullClient.breachBlocks(SHIP).isEmpty(), "no break-in shows her");
        shownInBreach(3);
        for (FarHullBlocksWire.Piece piece : pieces(2, 1, shell(1))) {
            FarHullClient.takeBlocks(piece);
        }
        assertTrue(FarHullClient.breachBlocks(SHIP).isEmpty(), "another incarnation of her");
        for (FarHullBlocksWire.Piece piece : pieces(3, 1, shell(1))) {
            FarHullClient.takeBlocks(piece);
        }
        assertTrue(FarHullClient.breachBlocks(SHIP).isPresent());
        shownInBreach(4); // her next warp: the break-in store holds a new incarnation of her
        FarHullClient.retainBlocks();
        assertTrue(FarHullClient.breachBlocks(SHIP).isEmpty(), "dropped with the incarnation they were of");
    }
}

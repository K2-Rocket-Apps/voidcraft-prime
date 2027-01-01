package dev.voidcraft.contract.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** ADR-0182 Amendment 2: {@code voidcraft:far_hull_blocks}, strict both ways. */
class FarHullBlocksWireTest {

    static final BlockSection.Entry PLATE = new BlockSection.Entry(new BlockTypeId("voidcraft", "hull_plate"), true,
            Optional.empty());
    static final BlockSection.Entry STAIR = new BlockSection.Entry(new BlockTypeId("minecraft", "oak_stairs"), true,
            Optional.of(BlockFacing.WEST), BlockProperties.of(Map.of("half", "top", "shape", "straight")));

    /** A shell of {@code count} sections in a row, each with a random scatter of the two blocks. */
    static HullBlockShell shell(int count, double share, long seed) {
        Random random = new Random(seed);
        List<HullBlockShell.Section> sections = new ArrayList<>();
        int blocks = 0;
        for (int s = 0; s < count; s++) {
            short[] cells = new short[BlockSection.CELLS];
            int held = 0;
            for (int i = 0; i < cells.length; i++) {
                if (random.nextDouble() < share) {
                    cells[i] = (short) (1 + random.nextInt(2));
                    held++;
                }
            }
            if (held == 0) {
                cells[0] = 1;
                held = 1;
            }
            blocks += held;
            sections.add(new HullBlockShell.Section(new BlockCell(16 * s, -16, 0), cells, held));
        }
        return new HullBlockShell(BlockRegion.between(new BlockCell(0, -16, 0), new BlockCell(16 * count - 1, -1, 15)),
                List.of(PLATE, STAIR), sections, blocks);
    }

    @Test
    void aShellGoesAndComesBackBlockForBlock() {
        HullBlockShell shell = shell(40, 0.05, 1);
        List<byte[]> messages = FarHullBlocksWire.messages(77, 5, 2, FarHullBlocksWire.bodies(shell));
        assertTrue(messages.size() >= 2);
        FarHullBlocksWire.Piece first = FarHullBlocksWire.decodePiece(messages.get(0));
        assertEquals(77, first.id());
        assertEquals(5, first.incarnation());
        assertEquals(2, first.revision());
        assertEquals(0, first.index());
        FarHullBlocksWire.Header header = FarHullBlocksWire.decodeHeader(first.body());
        assertEquals(new BlockCell(0, -16, 0), header.min());
        assertEquals(40, header.sections());
        assertEquals(shell.blocks(), header.blocks());
        assertEquals("minecraft:oak_stairs", header.palette().get(1).block());
        assertEquals(Map.of("facing", "west", "half", "top", "shape", "straight"), header.palette().get(1).properties(),
                "the facing rides with the other properties, by the platform's own names");
        List<FarHullBlocksWire.Cells> back = new ArrayList<>();
        for (byte[] message : messages.subList(1, messages.size())) {
            FarHullBlocksWire.Piece piece = FarHullBlocksWire.decodePiece(message);
            assertTrue(message.length <= FarHullBlocksWire.MESSAGE_BYTES);
            back.addAll(FarHullBlocksWire.decodeSections(piece.body(), header));
        }
        assertEquals(40, back.size());
        for (int i = 0; i < back.size(); i++) {
            assertEquals(shell.sections().get(i).min(), back.get(i).min());
            assertArrayEquals(shell.sections().get(i).cells(), back.get(i).cells());
        }
    }

    @Test
    void aResolutionSizedShellIsAFewKilobytesAndATempestSizedOneFitsTheCap() {
        // A Resolution's skin: about 2,000 blocks over 24 sections (ADR-0148's log of a 29 x 12 x 51 hull, 1,807
        // exterior cells). Patterned, as a hull is, not noise.
        int small = total(FarHullBlocksWire.bodies(shell(24, 0.02, 2)));
        assertTrue(small < 16_000, "a Resolution in a few pieces: " + small + " bytes");
        // The Tempest's: 58,641 blocks over about 700 sections; random placement is the worst case for deflate.
        int big = total(FarHullBlocksWire.bodies(shell(700, 0.02, 3)));
        assertTrue(big < FarHullBlocksWire.MAX_BYTES, "the Tempest fits: " + big + " bytes");
    }

    private static int total(List<byte[]> bodies) {
        int sum = 0;
        for (byte[] body : bodies) {
            sum += body.length;
        }
        return sum;
    }

    @Test
    void overTheCapsIsRefusedWhenEncodedSayingWhich() {
        IllegalArgumentException blocks = assertThrows(IllegalArgumentException.class,
                () -> FarHullBlocksWire.bodies(shell(17, 1.0, 4)));
        assertTrue(blocks.getMessage().contains("blocks"), blocks.getMessage());
    }

    @Test
    void malformedPiecesAreRefusedWhole() {
        HullBlockShell shell = shell(3, 0.1, 5);
        List<byte[]> messages = FarHullBlocksWire.messages(1, 1, 1, FarHullBlocksWire.bodies(shell));
        byte[] header = messages.get(0);
        byte[] wrongVersion = header.clone();
        wrongVersion[0] = 9;
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodePiece(wrongVersion), "another version is refused");
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodePiece(new byte[FarHullBlocksWire.MESSAGE_BYTES + 1]));
        FarHullBlocksWire.Header ok = FarHullBlocksWire.decodeHeader(FarHullBlocksWire.decodePiece(header).body());
        byte[] batch = FarHullBlocksWire.decodePiece(messages.get(1)).body();
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeSections(java.util.Arrays.copyOf(batch, batch.length - 3), ok),
                "a cut batch");
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeHeader(batch), "a batch is no header");
        // A palette of one: every value 2 is outside it.
        FarHullBlocksWire.Header narrow = new FarHullBlocksWire.Header(ok.min(), ok.max(),
                List.of(ok.palette().get(0)), ok.sections(), ok.blocks());
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeSections(batch, narrow), "a value outside the palette");
        // Her bounds elsewhere: every section is outside them.
        FarHullBlocksWire.Header away = new FarHullBlocksWire.Header(new BlockCell(1_000, 0, 0),
                new BlockCell(1_010, 5, 5), ok.palette(), ok.sections(), ok.blocks());
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeSections(batch, away), "a section outside her bounds");
    }

    @Test
    void aDeflateBombIsRefusedBeforeItIsHeld() {
        byte[] zeros = new byte[8 << 20];
        java.util.zip.Deflater deflater = new java.util.zip.Deflater(9);
        deflater.setInput(zeros);
        deflater.finish();
        byte[] buffer = new byte[FarHullBlocksWire.PIECE_BYTES];
        int n = deflater.deflate(buffer);
        deflater.end();
        byte[] bomb = java.util.Arrays.copyOf(buffer, n);
        assertTrue(bomb.length < FarHullBlocksWire.PIECE_BYTES);
        HullBlockShell shell = shell(1, 0.1, 6);
        FarHullBlocksWire.Header header = FarHullBlocksWire.decodeHeader(FarHullBlocksWire.decodePiece(
                FarHullBlocksWire.messages(1, 1, 1, FarHullBlocksWire.bodies(shell)).get(0)).body());
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeSections(bomb, header));
        assertThrows(FarHullBlocksWire.MalformedFarHullBlocksException.class,
                () -> FarHullBlocksWire.decodeHeader(bomb));
    }
}

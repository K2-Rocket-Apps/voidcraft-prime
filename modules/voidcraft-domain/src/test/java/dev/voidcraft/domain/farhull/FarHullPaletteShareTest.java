package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The palette holds {@value FarHullLevel#MAX_PALETTE} colours, and the far hulls' blocks now come in 832 (the Cosco
 * alone needs 63, the Tempest 62: {@code FarHullPaletteRegistrationTest}). A hull that fits keeps every colour exactly;
 * one past it shares the nearest colours first, lit with lit and plain with plain, whatever order her blocks came in.
 */
@DisplayName("a far hull's palette when her blocks have more colours than it holds")
class FarHullPaletteShareTest {

    /** Each block's type names its own tint, in hex. */
    private static final FarHullPalette TINT = type -> Integer.parseInt(type.path(), 16);

    /**
     * One block of each tint, one to a cell, in the order given (which is the order the grid first meets them).
     *
     * @return block {@code i} of the list is at cell {@code (i % 16, i / 256, i / 16 % 16)}
     */
    private static FarHullGrid.Sealed fold(List<Integer> tints) {
        FarHullGrid grid = new FarHullGrid(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 15, 15)),
                TINT);
        List<BlockSection.Entry> palette = new ArrayList<>();
        palette.add(BlockSection.Entry.AIR);
        short[] indices = new short[BlockSection.CELLS];
        for (int i = 0; i < tints.size(); i++) {
            palette.add(new BlockSection.Entry(new BlockTypeId("test", Integer.toHexString(tints.get(i))), true,
                    Optional.empty()));
            indices[BlockSection.index(i % 16, i / 256, i / 16 % 16)] = (short) (i + 1);
        }
        grid.accept(BlockSection.of(new BlockCell(0, 0, 0), palette, indices));
        FarHullGrid.Sealed sealed = grid.seal();
        assertTrue(sealed.palette().length <= FarHullLevel.MAX_PALETTE + 1, "at most 63 colours");
        return sealed;
    }

    /** @return what the block of tint {@code i} of the list is drawn as */
    private static int drawn(FarHullGrid.Sealed sealed, int i) {
        return sealed.palette()[sealed.at(i % 16, i / 256, i / 16 % 16)];
    }

    /** @return {@code count} plain colours far from each other, darkest first */
    private static List<Integer> spread(int count, int lit) {
        List<Integer> tints = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tints.add(((i * 37) % 256) << 16 | ((i * 91) % 256) << 8 | (i * 53) % 256 | lit);
        }
        return tints;
    }

    private static int channelMove(int a, int b) {
        int move = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            move = Math.max(move, Math.abs((a >> shift & 255) - (b >> shift & 255)));
        }
        return move;
    }

    @Test
    @DisplayName("a hull that fits keeps every colour exactly")
    void aHullThatFitsIsUnchanged() {
        List<Integer> tints = spread(FarHullLevel.MAX_PALETTE, 0);
        FarHullGrid.Sealed sealed = fold(tints);
        for (int i = 0; i < tints.size(); i++) {
            assertEquals(tints.get(i), drawn(sealed, i), "block " + i);
        }
    }

    @Test
    @DisplayName("a window met after the palette filled with hull is still a window")
    void aWindowStaysLit() {
        List<Integer> tints = spread(80, 0);
        tints.add(0x8fb8d8 | FarHullLevel.LIT);
        FarHullGrid.Sealed sealed = fold(tints);
        assertEquals(0x8fb8d8 | FarHullLevel.LIT, drawn(sealed, 80), "the one window keeps its colour and its light");
    }

    @Test
    @DisplayName("plain hull met after the palette filled with lamps never becomes a lamp")
    void plainHullIsNeverALamp() {
        List<Integer> tints = spread(80, FarHullLevel.LIT);
        tints.add(0x707070);
        FarHullGrid.Sealed sealed = fold(tints);
        assertEquals(0x707070, drawn(sealed, 80), "the one plate keeps its colour and stays dark");
    }

    @Test
    @DisplayName("every block keeps its light, however many colours share")
    void lightIsNeverShared() {
        List<Integer> tints = new ArrayList<>(spread(150, 0));
        tints.addAll(spread(150, FarHullLevel.LIT).stream().map(t -> t ^ 0x0f0f0f).toList());
        FarHullGrid.Sealed sealed = fold(tints);
        for (int i = 0; i < tints.size(); i++) {
            assertEquals(tints.get(i) & FarHullLevel.LIT, drawn(sealed, i) & FarHullLevel.LIT, "block " + i);
        }
    }

    @Test
    @DisplayName("near colours share first: a Cosco with a few more shades moves none by more than 4 of 255")
    void nearColoursShare() {
        List<Integer> tints = spread(60, 0);
        // Ten more, each 6 from one of hers in one channel: the palette is full, and these are what share.
        for (int i = 0; i < 10; i++) {
            int near = tints.get(i * 5);
            tints.add(near + ((near & 255) < 128 ? 6 : -6));
        }
        FarHullGrid.Sealed sealed = fold(tints);
        for (int i = 0; i < tints.size(); i++) {
            assertTrue(channelMove(tints.get(i), drawn(sealed, i)) <= 4, "block " + Integer.toHexString(tints.get(i))
                    + " drawn " + Integer.toHexString(drawn(sealed, i)));
        }
        assertEquals(FarHullLevel.MAX_PALETTE + 1, sealed.palette().length, "shares no more than it must");
    }

    @Test
    @DisplayName("the same blocks give the same palette and cells whatever order they come in")
    void orderDoesNotMatter() {
        List<Integer> tints = new ArrayList<>(spread(120, 0));
        tints.addAll(spread(30, FarHullLevel.LIT));
        FarHullGrid.Sealed forward = fold(tints);
        List<Integer> backward = new ArrayList<>(tints);
        Collections.reverse(backward);
        FarHullGrid.Sealed reversed = fold(backward);
        assertArrayEquals(forward.palette(), reversed.palette());
        for (int i = 0; i < tints.size(); i++) {
            assertEquals(drawn(forward, i), drawn(reversed, tints.size() - 1 - i), "block " + i);
        }
    }
}

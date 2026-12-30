package dev.voidcraft.bootstrap.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #999's saved far-hull shapes, which let a hull no client has loaded be seen after a restart.
 *
 * <p>Red without the store: there is no file and nothing to read back. Red without the Windows fallback:
 * {@link #windowsRefusingTheAtomicReplaceStillWritesTheShape} throws the {@link AccessDeniedException} Windows gives
 * when an indexer holds the old file open (the AGENTS.md OS rule, ADR-0170 A6).
 */
class FarHullFileStoreTest {

    @TempDir
    Path world;

    private static FarHullShapes.Shape shape(int revision, boolean stealthed) {
        int[] quads = {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(2, 3, 0),
                FarHullLevel.packA(3, 4, 1, 1), FarHullLevel.packB(1, 1, 1)};
        FarHullLevel fine = new FarHullLevel(0, new ModelPoint(-2, 0, -2), 1f, 4, 4, 4,
                new int[] {0x707070, 0xffcc66 | FarHullLevel.LIT}, quads);
        FarHullLevel coarse = new FarHullLevel(1, new ModelPoint(-2, 0, -2), 2f, 2, 2, 2, new int[] {0x707070},
                new int[] {FarHullLevel.packA(1, 2, 0, 0), FarHullLevel.packB(2, 2, 0)});
        return new FarHullShapes.Shape(new ShipKey(42), new ShipEpoch(3), revision, List.of(fine, coarse), stealthed);
    }

    @Test
    void aShapeReadsBackExactly() throws IOException {
        FarHullFileStore store = new FarHullFileStore(world.resolve("voidcraft").resolve("far-hulls"));
        FarHullShapes.Shape written = shape(5, true);
        store.write(17L, written);
        Optional<FarHullShapes.Shape> read = store.read(17L);
        assertTrue(read.isPresent(), "the written shape reads back");
        FarHullShapes.Shape back = read.orElseThrow();
        assertEquals(written.ship(), back.ship());
        assertEquals(written.epoch(), back.epoch());
        assertEquals(5, back.revision());
        assertTrue(back.stealthed(), "a stealthed hull stays hidden while she is dormant");
        assertEquals(written.levels(), back.levels());
        assertFalse(Files.exists(store.fileOf(17L).resolveSibling(store.fileOf(17L).getFileName() + ".tmp")),
                "no temporary file is left behind");
    }

    @Test
    void anEngineIdAboveLongMaxValueHasAFileOfItsOwn() throws IOException {
        FarHullFileStore store = new FarHullFileStore(world);
        store.write(-1L, shape(1, false));
        assertTrue(store.fileOf(-1L).getFileName().toString().equals("hull-18446744073709551615.bin"));
        assertTrue(store.read(-1L).isPresent());
    }

    @Test
    void aDamagedOrForeignFileIsIgnoredNotThrown() throws IOException {
        FarHullFileStore store = new FarHullFileStore(world);
        store.write(9L, shape(2, false));
        byte[] whole = Files.readAllBytes(store.fileOf(9L));
        Files.write(store.fileOf(9L), Arrays.copyOf(whole, whole.length - 3));
        assertTrue(store.read(9L).isEmpty(), "a truncated file is no shape");
        byte[] trailing = Arrays.copyOf(whole, whole.length + 1);
        Files.write(store.fileOf(9L), trailing);
        assertTrue(store.read(9L).isEmpty(), "trailing bytes are no shape");
        whole[0] ^= 0x7f;
        Files.write(store.fileOf(9L), whole);
        assertTrue(store.read(9L).isEmpty(), "a file of another kind is no shape");
        assertTrue(store.read(10L).isEmpty(), "a missing file is no shape");
    }

    /**
     * Version 1 files were meshed with the rule that let any lit block win its cell at every level, which drew the
     * Cosco almost all window from afar (2026-12-28). They are not read back: the hull is drawn again only once she is
     * scanned anew.
     */
    @Test
    void aVersionOneShapeWithTheOldColoursIsNotReadBack() throws IOException {
        FarHullFileStore store = new FarHullFileStore(world);
        store.write(11L, shape(4, false));
        byte[] whole = Files.readAllBytes(store.fileOf(11L));
        assertEquals(2, whole[4], "the shape is written as version 2");
        whole[4] = 1;
        Files.write(store.fileOf(11L), whole);
        assertTrue(store.read(11L).isEmpty(), "a version 1 shape keeps its old colours, so it is ignored");
    }

    @Test
    void deletingForgetsTheHull() throws IOException {
        FarHullFileStore store = new FarHullFileStore(world);
        store.write(3L, shape(1, false));
        store.delete(3L);
        store.delete(3L);
        assertTrue(store.read(3L).isEmpty());
    }

    @Test
    void windowsRefusingTheAtomicReplaceStillWritesTheShape() throws IOException {
        List<List<CopyOption>> calls = new ArrayList<>();
        FarHullFileStore store = new FarHullFileStore(world, (from, to, options) -> {
            calls.add(List.of(options));
            if (Arrays.asList(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
                throw new AccessDeniedException(to.toString());
            }
            Files.move(from, to, options);
        });
        store.write(8L, shape(1, false));
        store.write(8L, shape(2, false));
        assertEquals(4, calls.size(), "each write tried the atomic replace, then the plain one");
        assertEquals(2, store.read(8L).orElseThrow().revision(), "the second write replaced the first");
    }

    @Test
    void linuxAtomicReplaceIsTheOnlyMove() throws IOException {
        List<CopyOption[]> calls = new ArrayList<>();
        FarHullFileStore store = new FarHullFileStore(world, (from, to, options) -> {
            calls.add(options);
            Files.move(from, to, options);
        });
        store.write(8L, shape(1, false));
        assertEquals(1, calls.size());
        assertArrayEquals(new CopyOption[] {StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE},
                calls.get(0));
    }
}

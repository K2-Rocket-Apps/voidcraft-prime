package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The far hulls' meshes: what they hold on the GPU, how much may go up in a frame, and when they are freed. */
class FarHullMeshesTest {

    /** A mesh whose size may change after it is held, as a lit one's did when it made its plain copy. */
    private static final class Fake implements FarHullRenderer.Mesh {
        long bytes;
        int closed;

        Fake(long bytes) {
            this.bytes = bytes;
        }

        @Override
        public long bytes() {
            return bytes;
        }

        @Override
        public void close() {
            closed++;
        }
    }

    private final FarHullMeshes<String> meshes = new FarHullMeshes<>(1000, 10);

    @Test
    @DisplayName("the bytes counted are those held now, even when a mesh's size changes after it went up")
    void bytesAreLive() {
        Fake a = new Fake(100);
        Fake b = new Fake(50);
        meshes.put("a", a, 10);
        meshes.put("b", b, 10);
        assertEquals(150, meshes.bytes());
        a.bytes = 400;
        assertEquals(450, meshes.bytes(), "grew after the upload");
        meshes.used("b", 20);
        meshes.endFrame(20, Set.of("b")::contains);
        assertEquals(50, meshes.bytes(), "a freed: what it held then, not when it went up, leaves the count");
        assertEquals(1, a.closed);
        meshes.clear();
        assertEquals(0, meshes.bytes());
        assertEquals(1, b.closed);
        assertEquals(0, meshes.size());
    }

    @Test
    @DisplayName("the budget is the frame's, over every group and every view drawn in it")
    void oneBudgetAFrame() {
        assertTrue(meshes.affords(600));
        meshes.put("main view, beyond", new Fake(1), 600);
        assertTrue(meshes.affords(400));
        meshes.put("main view, near", new Fake(1), 400);
        assertFalse(meshes.affords(1), "the main view's two groups spent it");
        assertFalse(meshes.affords(1), "a viewscreen in the same frame gets none of its own");
        meshes.endFrame(1, key -> true);
        assertTrue(meshes.affords(1000), "a new frame, a new budget");
    }

    @Test
    @DisplayName("one mesh larger than the budget still goes up, alone, so a huge hull is not never drawn")
    void oneLargeAlone() {
        assertTrue(meshes.affords(5000));
        meshes.put("huge", new Fake(1), 5000);
        assertFalse(meshes.affords(1));
    }

    @Test
    @DisplayName("a mesh put again in place of another frees the old one, and its bytes leave the count")
    void replacing() {
        Fake old = new Fake(100);
        Fake made = new Fake(70);
        meshes.put("a", old, 10);
        meshes.put("a", made, 10);
        assertEquals(1, old.closed);
        assertEquals(70, meshes.bytes());
        assertSame(made, meshes.mesh("a"));
        assertEquals(1, meshes.size());
    }

    @Test
    @DisplayName("a mesh unused for longer than it is kept is freed; one used is not")
    void unusedFreed() {
        Fake used = new Fake(1);
        Fake idle = new Fake(1);
        meshes.put("used", used, 1);
        meshes.put("idle", idle, 1);
        meshes.used("used", 15);
        meshes.used("idle", 4);
        meshes.endFrame(15, key -> true);
        assertNull(meshes.mesh("idle"), "15 - 4 > 10");
        assertSame(used, meshes.mesh("used"));
        assertEquals(1, idle.closed);
        assertEquals(0, used.closed);
    }

    @Test
    @DisplayName("a lit mesh holds the bytes of whichever forms it has, and says when it is of the wrong form")
    void litMesh() {
        Fake lit = new Fake(28 * 4 * 10);
        Fake plain = new Fake(16 * 4 * 10);
        LitFarHullRenderer.LitMesh both = new LitFarHullRenderer.LitMesh(10, lit, plain);
        assertEquals(28 * 4 * 10 + 16 * 4 * 10, both.bytes(), "every GPU byte it holds");
        LitFarHullRenderer.LitMesh litOnly = new LitFarHullRenderer.LitMesh(10, lit, null);
        LitFarHullRenderer.LitMesh plainOnly = new LitFarHullRenderer.LitMesh(10, null, plain);
        assertFalse(litOnly.staleFor(true));
        assertTrue(litOnly.staleFor(false), "the shader went: it must be made plain");
        assertFalse(plainOnly.staleFor(false));
        assertTrue(plainOnly.staleFor(true), "the shader came: it must be made lit");
        LitFarHullRenderer.LitMesh empty = new LitFarHullRenderer.LitMesh(0, null, null);
        assertFalse(empty.staleFor(true));
        assertFalse(empty.staleFor(false));
        assertEquals(0, empty.bytes());
        both.close();
        assertEquals(1, lit.closed);
        assertEquals(1, plain.closed);
    }
}

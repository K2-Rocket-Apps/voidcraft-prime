package dev.voidcraft.adapter.fabric.client.farhull;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The far hulls' meshes on the GPU (Issue #999): which are held, what they hold, how much may go up in one frame, and
 * when each is freed. Holds no GL itself, so that it can be checked without it. Render thread only.
 *
 * <p>The bytes are counted as the meshes hold them now, never as they held them when they went up. The budget is the
 * frame's, shared by every group and every view drawn in it, viewscreens included; one mesh larger than the whole
 * budget still goes up, alone, so that a huge hull is not never drawn.
 *
 * @param <K> what a mesh is the mesh of, compared by identity
 */
final class FarHullMeshes<K> {

    private final int quadsPerFrame;
    private final int keepFrames;
    private final Map<K, Entry> meshes = new IdentityHashMap<>();
    private int spent;

    private static final class Entry {
        private final FarHullRenderer.Mesh mesh;
        private long usedFrame;

        private Entry(FarHullRenderer.Mesh mesh) {
            this.mesh = mesh;
        }
    }

    /**
     * @param quadsPerFrame the most quads that go up in one frame
     * @param keepFrames frames a mesh is kept unused before it is freed
     */
    FarHullMeshes(int quadsPerFrame, int keepFrames) {
        this.quadsPerFrame = quadsPerFrame;
        this.keepFrames = keepFrames;
    }

    /** @return the mesh held for this, or null */
    FarHullRenderer.Mesh mesh(K key) {
        Entry entry = meshes.get(key);
        return entry == null ? null : entry.mesh;
    }

    /** @return whether this many quads may still go up in this frame */
    boolean affords(int quads) {
        return spent == 0 || spent + quads <= quadsPerFrame;
    }

    /** Holds a mesh just made of this many quads, in place of and freeing any held for the same, and spends them. */
    void put(K key, FarHullRenderer.Mesh mesh, int quads) {
        Entry old = meshes.put(key, new Entry(mesh));
        if (old != null && old.mesh != mesh) {
            old.mesh.close();
        }
        spent += quads;
    }

    /** Marks a mesh drawn in this frame. */
    void used(K key, long frame) {
        Entry entry = meshes.get(key);
        if (entry != null) {
            entry.usedFrame = frame;
        }
    }

    /**
     * Ends a frame: frees every mesh whose level is no longer held, or that nothing drew for longer than it is kept,
     * and gives the next frame its budget.
     */
    void endFrame(long frame, Predicate<K> live) {
        for (Iterator<Map.Entry<K, Entry>> it = meshes.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<K, Entry> entry = it.next();
            if (!live.test(entry.getKey()) || frame - entry.getValue().usedFrame > keepFrames) {
                entry.getValue().mesh.close();
                it.remove();
            }
        }
        spent = 0;
    }

    /** Frees every mesh. */
    void clear() {
        for (Entry entry : meshes.values()) {
            entry.mesh.close();
        }
        meshes.clear();
        spent = 0;
    }

    /** @return every GPU byte the held meshes hold now */
    long bytes() {
        long bytes = 0;
        for (Entry entry : meshes.values()) {
            bytes += entry.mesh.bytes();
        }
        return bytes;
    }

    /** @return how many meshes are held */
    int size() {
        return meshes.size();
    }
}

package dev.voidcraft.adapter.fabric.client.collision;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Render-thread index for one hull survey. Membership stays fixed. The caller
 * updates the cell's box or marks it absent before invalidating the mesh.
 * All affected sections must finish rebuilding before drawing either hull.
 */
public final class HullSections<T> {
    private static final int WIDTH = 8;

    public record Key(int x, int y, int z) {
        private static Key of(int x, int y, int z) {
            return new Key(Math.floorDiv(x, WIDTH), Math.floorDiv(y, WIDTH), Math.floorDiv(z, WIDTH));
        }
    }

    private static final class Section<T> {
        final List<T> cells = new ArrayList<>();
        final List<T> view = Collections.unmodifiableList(cells);
        boolean dirty = true;
    }

    private final Map<Key, Section<T>> sections = new LinkedHashMap<>();

    public void add(int x, int y, int z, T cell) {
        var section = sections.computeIfAbsent(Key.of(x, y, z), ignored -> new Section<>());
        section.cells.add(Objects.requireNonNull(cell));
        section.dirty = true;
    }

    public void changed(int x, int y, int z, boolean occlusionChanged) {
        dirty(x, y, z);
        if (!occlusionChanged) return;
        // Only faces across a section boundary can affect another mesh.
        if (Math.floorMod(x, WIDTH) == 0) dirty(x - 1, y, z);
        if (Math.floorMod(x, WIDTH) == WIDTH - 1) dirty(x + 1, y, z);
        if (Math.floorMod(y, WIDTH) == 0) dirty(x, y - 1, z);
        if (Math.floorMod(y, WIDTH) == WIDTH - 1) dirty(x, y + 1, z);
        if (Math.floorMod(z, WIDTH) == 0) dirty(x, y, z - 1);
        if (Math.floorMod(z, WIDTH) == WIDTH - 1) dirty(x, y, z + 1);
    }

    private void dirty(int x, int y, int z) {
        var section = sections.get(Key.of(x, y, z));
        if (section != null) section.dirty = true;
    }

    public void invalidate() {
        for (var section : sections.values()) section.dirty = true;
    }

    public void rebuild(BiConsumer<Key, List<T>> upload) {
        for (var entry : sections.entrySet()) {
            var section = entry.getValue();
            if (!section.dirty) continue;
            upload.accept(entry.getKey(), section.view);
            section.dirty = false;
        }
    }
}

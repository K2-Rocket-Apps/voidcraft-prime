package dev.voidcraft.adapter.fabric.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HullSectionsTest {
    private final HullSections<String> hull = new HullSections<>();
    private final List<String> built = new ArrayList<>();

    private List<String> draw() {
        built.clear();
        hull.rebuild((key, cells) -> built.addAll(cells));
        return built.stream().sorted().toList();
    }

    @Test
    void openingACornerRefreshesFaceNeighboursAcrossNegativeCoordinatesButNotDiagonals() {
        hull.add(-1, -1, -1, "origin");
        hull.add(0, -1, -1, "x");
        hull.add(-1, 0, -1, "y");
        hull.add(-1, -1, 0, "z");
        hull.add(0, 0, 0, "diagonal");
        assertEquals(5, draw().size());
        assertEquals(List.of(), draw());
        hull.changed(-1, -1, -1, true);
        hull.changed(-1, -1, -1, false);
        assertEquals(List.of("origin", "x", "y", "z"), draw());
        assertEquals(List.of(), draw());
        hull.changed(-1, -1, -1, false);
        assertEquals(List.of("origin"), draw());
        hull.changed(0, -1, -1, true);
        assertEquals(List.of("origin", "x"), draw());
    }

    @Test
    void interruptedUploadIsRetriedAndResourceReloadInvalidatesAllSections() {
        hull.add(0, 1, 1, "a");
        hull.add(1, 1, 1, "b");
        hull.add(128, 1, 1, "c");
        assertThrows(IllegalStateException.class, () -> hull.rebuild((key, cells) -> {
            throw new IllegalStateException("upload failed");
        }));
        assertEquals(List.of("a", "b", "c"), draw());
        hull.changed(1, 1, 1, true);
        assertEquals(List.of("a", "b"), draw());
        hull.invalidate();
        assertEquals(List.of("a", "b", "c"), draw());
    }
}

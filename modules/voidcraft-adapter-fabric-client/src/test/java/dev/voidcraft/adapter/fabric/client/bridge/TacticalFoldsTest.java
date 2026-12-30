package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.tactical.holo.BoxMesh;
import org.junit.jupiter.api.Test;

class TacticalFoldsTest {
    @Test
    void uninterruptedPlatesMergeIntoOneStrokePerEdge() {
        var mesh = BoxMesh.closeUp(100, 2, 12, (x, y, z) -> true);
        var folds = new TacticalFolds(mesh, .02, new double[] {1, .02, .12});
        assertEquals(12, folds.count());
        assertEquals(0, folds.concave());
    }

    @Test
    void recessKeepsItsDimInsideFold() {
        var mesh = BoxMesh.closeUp(2, 2, 2, (x, y, z) -> x == 0 || y == 0);
        var folds = new TacticalFolds(mesh, 1, new double[] {1, 1, 1});
        assertEquals(18, folds.count());
        assertEquals(1, folds.concave());
    }
}

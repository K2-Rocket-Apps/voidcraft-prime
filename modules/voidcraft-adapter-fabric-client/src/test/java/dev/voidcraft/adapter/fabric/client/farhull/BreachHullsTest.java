package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: the far hull of a ship a break-in shows from the corridor, held apart from the ordinary far hulls and drawn
 * where the picture puts her, from her shape alone.
 */
class BreachHullsTest {

    private static final long SHIP = 77;
    private static final double NOW = 50;

    /** L0: 3 m cells, 10 x 4 x 20 of them, from (100, 60, 200); L2: 12 m cells from a corner of its own. */
    private static final FarHullLevel FINE = level(0, new ModelPoint(100, 60, 200), 3f, 10, 4, 20);
    private static final FarHullLevel COARSE = level(2, new ModelPoint(94, 54, 194), 12f, 4, 2, 6);

    private static FarHullLevel level(int n, ModelPoint origin, float cell, int x, int y, int z) {
        return new FarHullLevel(n, origin, cell, x, y, z, new int[] {0x808080},
                new int[] {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(1, 1, 0)});
    }

    private static FarHullWire.Motion update() {
        return new FarHullWire.Motion(1, List.of(new FarHullEntry.Update(SHIP, 2, 5, WorldPoint.ORIGIN,
                ModelPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f, 0)));
    }

    private static void give(FarHullLevel level) {
        for (byte[] piece : FarHullWire.encodePieces(SHIP, 2, 5, level.level(), FarHullWire.encodeLevel(level))) {
            FarHullClient.takePiece(FarHullWire.decodePiece(piece));
        }
    }

    @AfterEach
    void empty() {
        FarHullClient.store().clear();
        FarHullClient.breachStore().clear();
    }

    @Test
    @DisplayName("a break-in's hulls are kept apart, so the far pass never draws them")
    void keptApart() {
        FarHullClient.takeBreach(update(), NOW);
        give(COARSE);
        // Red if the far pass's own store held her: it would draw her at the pose sent, which is none.
        assertTrue(FarHullClient.store().hulls().isEmpty());
        FarHullStore.Hull held = FarHullClient.breachStore().hull(SHIP).orElseThrow();
        assertEquals(COARSE.quadCount(), held.drawable(2).quadCount());
    }

    @Test
    @DisplayName("her size is her finest level's grid, and nothing while none has come")
    void size() {
        assertTrue(BreachHulls.size(SHIP).isEmpty());
        FarHullClient.takeBreach(update(), NOW);
        assertTrue(BreachHulls.size(SHIP).isEmpty(), "red if a size were made up before any of her came");
        give(COARSE);
        assertArrayEquals(new double[] {48, 24, 72}, BreachHulls.size(SHIP).orElseThrow(), 1e-9);
        give(FINE);
        assertArrayEquals(new double[] {30, 12, 60}, BreachHulls.size(SHIP).orElseThrow(), 1e-9);
    }

    @Test
    @DisplayName("the engine has her once it holds her with as many chunks as a far hull's handover asks")
    void engineHas() {
        assertFalse(BreachHulls.engineHas(false, 1.0));
        assertFalse(BreachHulls.engineHas(true, FarHullOwnership.NEAR_COVERAGE - 0.01));
        assertTrue(BreachHulls.engineHas(true, FarHullOwnership.NEAR_COVERAGE));
    }

    @Test
    @DisplayName("her middle is put at the centre, on her own axes")
    void middleAtTheCentre() {
        double[] centre = {5_600_000.5, 140, 5_600_300};
        double[][] axes = {{0, 0, -1}, {0, 1, 0}, {1, 0, 0}}; // her bow along world +x
        Matrix4d m = BreachHulls.placement(centre, axes, 1, 0, FINE, FINE, new Matrix4d());
        // The mesh's vertices are metres from the level's origin: her middle is half her grid along each axis.
        Vector3d middle = m.transformPosition(new Vector3d(15, 6, 30));
        assertEquals(centre[0], middle.x, 1e-6);
        assertEquals(centre[1], middle.y, 1e-6);
        assertEquals(centre[2], middle.z, 1e-6);
        Vector3d bow = m.transformPosition(new Vector3d(15, 6, 60));
        assertEquals(centre[0] + 30, bow.x, 1e-6, "red if her bow pointed anywhere but along the bow axis");
        Vector3d right = m.transformPosition(new Vector3d(30, 6, 30));
        assertEquals(centre[2] - 15, right.z, 1e-6);
    }

    @Test
    @DisplayName("a coarser level lands where her finest would")
    void coarserLandsWithTheFinest() {
        double[] centre = {10, 20, 30};
        double[][] axes = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        Matrix4d coarse = BreachHulls.placement(centre, axes, 1, 0, COARSE, FINE, new Matrix4d());
        // Model point (115, 66, 230), her finest grid's middle, is (21, 12, 36) from the coarse level's origin.
        Vector3d middle = coarse.transformPosition(new Vector3d(21, 12, 36));
        assertEquals(10, middle.x, 1e-6);
        assertEquals(20, middle.y, 1e-6);
        assertEquals(30, middle.z, 1e-6);
    }

    @Test
    @DisplayName("stretched along her bow about her middle, and rolled about it")
    void stretchAndRoll() {
        double[] centre = {0, 0, 0};
        double[][] axes = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        Matrix4d stretched = BreachHulls.placement(centre, axes, 3, 0, FINE, FINE, new Matrix4d());
        assertEquals(90, stretched.transformPosition(new Vector3d(15, 6, 60)).z, 1e-6);
        assertEquals(0, stretched.transformPosition(new Vector3d(15, 6, 30)).z, 1e-6, "about her middle");
        Matrix4d rolled = BreachHulls.placement(centre, axes, 1, Math.PI / 2, FINE, FINE, new Matrix4d());
        Vector3d right = rolled.transformPosition(new Vector3d(30, 6, 30));
        // WarpRenderMatrix's roll, Rz about her bow: her right turns to her up.
        assertEquals(0, right.x, 1e-6);
        assertEquals(15, right.y, 1e-6);
    }

    @Test
    @DisplayName("nothing is placed from a centre, axes or stretch that are not numbers")
    void refusesNonsense() {
        double[][] axes = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        assertFalse(BreachHulls.placeable(new double[] {0, Double.NaN, 0}, axes, 1, 0));
        assertFalse(BreachHulls.placeable(new double[] {0, 0, 0}, new double[][] {{1, 0, 0}, {0, 1, 0}}, 1, 0));
        assertFalse(BreachHulls.placeable(new double[] {0, 0, 0}, axes, Double.POSITIVE_INFINITY, 0));
        assertTrue(BreachHulls.placeable(new double[] {0, 0, 0}, axes, 1, 0));
    }
}

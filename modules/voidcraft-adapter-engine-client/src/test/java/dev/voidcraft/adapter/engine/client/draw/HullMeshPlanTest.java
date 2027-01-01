package dev.voidcraft.adapter.engine.client.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.FrozenSection;
import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HullMeshPlanTest {
    private static final ShipId SHIP = new ShipId(1, 2);
    private static final int P = ShipBand.ORIGIN_XZ;
    private static final CellBox BOX = new CellBox(P, 1280, P, P, 1280, P);
    private static final int AIR = 13;
    private static final int MID = (8 << 16) | (32 << 8) | 20;
    private static final int X = 1;
    private static final int Z = 256;
    private static final int Y = 65536;

    private static HullView hull(Map<Integer, FrozenSection> sections, int version) {
        return new HullView(SHIP, 1, 0, version, version, BOX, sections);
    }

    private static FrozenSection section(int number, int version, int cell, int state, int light, int look) {
        int[] states = new int[4096];
        Arrays.fill(states, AIR);
        states[cell] = state;
        byte[] lights = new byte[4096];
        lights[cell] = (byte) light;
        return new FrozenSection(number, version, states, lights, Map.of(cell, (byte) look));
    }

    private static Map<Integer, FrozenSection> cube() {
        var sections = new HashMap<Integer, FrozenSection>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = -1; y <= 1; y++) {
                    int number = MID + x * X + z * Z + y * Y;
                    sections.put(number, section(number, 1, 0x777, 12, 0, 0));
                }
            }
        }
        return sections;
    }

    private static Set<Integer> changed(int cell, int state, int light, int look) {
        var sections = cube();
        sections.put(MID, section(MID, 1, cell, 12, 0, 0));
        var first = hull(sections, 1);
        sections.put(MID, section(MID, 2, cell, state, light, look));
        return HullMeshPlan.between(first, hull(sections, 2), AIR).rebuild();
    }

    @Test
    void anInteriorEditNeedsJustOneShipSection() {
        assertEquals(Set.of(MID), changed(0x777, 42, 0, 0));
    }

    @Test
    void aFaceAnEdgeAndACornerAlsoRefreshTheirDiagonalNeighbours() {
        assertEquals(Set.of(MID, MID - X), changed(0x770, 42, 0, 0));
        assertEquals(Set.of(MID, MID + Z, MID + Y, MID + Z + Y), changed(0xff7, 42, 0, 0));
        assertEquals(Set.of(MID, MID + X, MID - Z, MID + Y, MID + X - Z, MID + X + Y, MID - Z + Y,
                MID + X - Z + Y), changed(0xf0f, 42, 0, 0));
    }

    @Test
    void aLookOrShipLightChangeRebuildsEvenWhenTheStateIsIdentical() {
        assertEquals(Set.of(MID, MID - Y), changed(0x077, 12, 0, 3));
        assertEquals(Set.of(MID, MID + X), changed(0x77f, 12, 0x40, 0));
    }

    @Test
    void removingTheLastSolidCellEvictsOneMeshAndExposesItsNeighbour() {
        var sections = cube();
        sections.put(MID, section(MID, 1, 0x707, 12, 0, 0));
        var first = hull(sections, 1);
        sections.remove(MID);
        var second = hull(sections, 2);
        var gone = HullMeshPlan.between(first, second, AIR);
        assertEquals(Set.of(MID), gone.remove());
        assertEquals(Set.of(MID - Z), gone.rebuild());
        sections.put(MID, section(MID, 3, 0x707, 12, 0, 0));
        assertEquals(Set.of(MID - Z, MID), HullMeshPlan.between(second, hull(sections, 3), AIR).rebuild());
    }

    @Test
    void noWrapAcrossTheEndOfAnAddressRow() {
        int at = MID | 255;
        var sections = new HashMap<Integer, FrozenSection>();
        sections.put(at, section(at, 1, 0x77f, 12, 0, 0));
        sections.put(at + 1, section(at + 1, 1, 0, 12, 0, 0));
        var first = hull(sections, 1);
        sections.put(at, section(at, 2, 0x77f, 30, 0, 0));
        assertEquals(Set.of(at), HullMeshPlan.between(first, hull(sections, 2), AIR).rebuild());
    }

    @Test
    void identicalHullsHaveDistinctMeshOwnersAndChangingOnlyNumbersDoesNoWork() {
        var first = hull(cube(), 1);
        var again = new HullView(SHIP, 2, 3, 4, 5, BOX, cube());
        var copy = new HullView(new ShipId(1, 3), 1, 0, 1, 1, BOX, first.sections());
        assertThrows(IllegalArgumentException.class, () -> HullMeshPlan.between(first, copy, AIR));
        assertTrue(HullMeshPlan.between(first, again, AIR).rebuild().isEmpty());
        assertTrue(changed(0x777, 12, 0, 0).isEmpty());
    }

    @Test
    void aThousandEditsOnlyNameTheShipAndItsLocalSections() {
        var first = hull(Map.of(MID, section(MID, 1, 0, AIR, 0, 0)), 1);
        for (int i = 0; i < 1000; i++) {
            var next = hull(Map.of(MID, section(MID, i + 2, i, 42, 0, 0)), i + 2);
            var plan = HullMeshPlan.between(first, next, AIR);
            assertEquals(SHIP, plan.ship());
            assertEquals(Set.of(MID), plan.rebuild());
            first = next;
        }
    }
}

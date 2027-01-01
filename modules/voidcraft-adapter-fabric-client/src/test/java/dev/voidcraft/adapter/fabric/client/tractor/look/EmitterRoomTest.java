package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** How wide an emitter may stand, and which way up. */
class EmitterRoomTest {

    /** Open space above an endless deck. */
    private static final EmitterRoom.Hull FLAT = (across, along, up) -> up < 0;

    private static EmitterRoom.Place place(int grade, EmitterRoom.Hull hull) {
        return EmitterRoom.place(grade, hull);
    }

    @Test
    void onAnOpenDeckEachClassHasItsOwnWidth() {
        assertEquals(List.of(2.0, 4.0, 5.0, 6.0, 7.0), java.util.stream.IntStream.range(0, 5)
                .mapToObj(grade -> place(grade, FLAT).width()).toList());
        assertEquals(0, place(1, FLAT).lift());
    }

    @Test
    void aWallBesideItMakesItSmaller() {
        assertEquals(new EmitterRoom.Place(1.0, 0), place(1, (across, along, up) -> up < 0 || across == 1));
        assertEquals(new EmitterRoom.Place(3.0, 0), place(3, (across, along, up) -> up < 0 || across == 2));
        assertEquals(new EmitterRoom.Place(1.0, 0), place(4, (across, along, up) -> true), "walled in");
    }

    @Test
    void setIntoTheHullItStandsOnTheHullsSkin() {
        // The Strake's belly: her emitter is a block of the plating.
        assertEquals(new EmitterRoom.Place(4.0, 1), place(1, (across, along, up) -> up <= 0));
        assertEquals(new EmitterRoom.Place(3.0, 1), place(4, (across, along, up) -> up <= 0 || across == 2));
        assertEquals(0, place(1, (across, along, up) -> up <= 0 || across == 0 && along == 0).lift(), "a lid on it");
    }

    @Test
    void halfItsFootMayHangOverAnEdgeAndNoMore() {
        assertEquals(7.0, place(4, (across, along, up) -> up < 0 && along < 2).width(), "the deck ends beside it");
        assertEquals(7.0, place(4, (across, along, up) -> up < 0 && along < 1).width(), "it stands on the edge");
        assertEquals(1.0, place(4, (across, along, up) -> up < 0 && across == 0 && along == 0).width(), "a mast");
    }

    @Test
    void itStandsOnItsOwnBlocksFloorAndLooksWhereTheBlockFaces() {
        Set<String> seen = new HashSet<>();
        int[][] ways = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] way : ways) {
            Matrix4f stand = EmitterRoom.stand(way[0], way[1], way[2], new EmitterRoom.Place(4.0, 0));
            Vector3f foot = stand.transformPosition(new Vector3f());
            Vector3f top = stand.transformPosition(new Vector3f(0.0f, 1.0f, 0.0f));
            for (int i = 0; i < 3; i++) {
                assertEquals(0.5f - 0.5f * way[i], foot.get(i), 1e-5f);
                assertEquals(0.5f - 0.5f * way[i] + 4.0f * way[i], top.get(i), 1e-5f);
            }
            assertTrue(stand.determinant() > 0.0f, "not mirrored");
            Vector3f skin = EmitterRoom.stand(way[0], way[1], way[2], new EmitterRoom.Place(4.0, 1))
                    .transformPosition(new Vector3f());
            assertEquals(new Vector3f(way[0], way[1], way[2]), skin.sub(foot), "a block further out");
            seen.add(top.toString());
        }
        assertEquals(6, seen.size());
    }

    @Test
    void nearItIsWholeAndFarOffItIsLight() {
        assertEquals(0, EmitterRoom.level(10.0, 4.0));
        assertEquals(1, EmitterRoom.level(40.0, 4.0));
        assertEquals(2, EmitterRoom.level(150.0, 4.0));
        assertEquals(1, EmitterRoom.level(120.0, 7.0), "a big one is seen from further");
    }
}

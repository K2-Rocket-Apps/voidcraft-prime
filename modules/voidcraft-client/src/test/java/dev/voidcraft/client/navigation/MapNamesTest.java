package dev.voidcraft.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Names on the star map never print over each other or over a body. */
class MapNamesTest {

    private static final MapNames.Area MAP = new MapNames.Area(0, 0, 800, 450);

    private static boolean over(MapNames.Want a, MapNames.Spot at, MapNames.Want b, MapNames.Spot bt) {
        return at.x() < bt.x() + b.width() && bt.x() < at.x() + a.width() && at.y() < bt.y() + b.height()
                && bt.y() < at.y() + a.height();
    }

    private static void apart(List<MapNames.Want> wants, List<MapNames.Spot> spots) {
        for (int i = 0; i < wants.size(); i++) {
            for (int j = i + 1; j < wants.size(); j++) {
                assertTrue(!over(wants.get(i), spots.get(i), wants.get(j), spots.get(j)),
                        wants.get(i) + " at " + spots.get(i) + " over " + wants.get(j) + " at " + spots.get(j));
            }
        }
    }

    @Test
    void aNameAloneStandsRightOfItsMark() {
        MapNames.Spot spot = new MapNames().place(List.of(new MapNames.Want("Mars", 254, 184, 9, 24, 9)),
                List.of(), MAP).get(0);
        assertEquals(263, spot.x());
        assertEquals(180, spot.y());
        assertEquals(0, spot.away());
    }

    @Test
    void sheIsByTheSunAndEveryNameCanStillBeRead() {
        // 30 Dec, live: YOU, SOL and MERCURY printed over one another, on the Sun's white disc.
        List<MapNames.Want> wants = List.of(new MapNames.Want("you", 398, 226, 7, 18, 9),
                new MapNames.Want("Sol", 400, 225, 16, 18, 9), new MapNames.Want("Mercury", 354, 236, 9, 42, 9),
                new MapNames.Want("Venus", 402, 184, 9, 60, 20));
        List<MapNames.Disc> discs = List.of(new MapNames.Disc(400, 225, 16), new MapNames.Disc(354, 236, 6),
                new MapNames.Disc(402, 184, 6));
        List<MapNames.Spot> spots = new MapNames().place(wants, discs, MAP);
        apart(wants, spots);
        for (int i = 0; i < wants.size(); i++) {
            double x = Math.max(spots.get(i).x(), Math.min(spots.get(i).x() + wants.get(i).width(), 400));
            double y = Math.max(spots.get(i).y(), Math.min(spots.get(i).y() + wants.get(i).height(), 225));
            assertTrue(Math.hypot(x - 400, y - 225) >= 16, wants.get(i).id() + " is printed on the Sun");
        }
    }

    @Test
    void aNameOverItsMarkEndsAboveIt() {
        // Both sides and the foot are taken by bodies: only over the mark is free.
        List<MapNames.Disc> round = List.of(new MapNames.Disc(425, 225, 14), new MapNames.Disc(375, 225, 14),
                new MapNames.Disc(400, 245, 10));
        MapNames.Spot spot = new MapNames().place(List.of(new MapNames.Want("Io", 400, 225, 9, 12, 9)), round, MAP)
                .get(0);
        assertEquals(394, spot.x());
        assertEquals(207, spot.y(), "9 clear of the mark, and its own 9 high");
    }

    @Test
    void aNameKeepsItsPlaceWhileItIsFree() {
        MapNames names = new MapNames();
        MapNames.Want sol = new MapNames.Want("Sol", 400, 225, 16, 18, 9);
        MapNames.Spot moved = names.place(List.of(new MapNames.Want("you", 410, 225, 7, 18, 9), sol), List.of(), MAP)
                .get(1);
        MapNames.Spot later = names.place(List.of(new MapNames.Want("you", 600, 225, 7, 18, 9), sol), List.of(), MAP)
                .get(1);
        assertTrue(moved.x() < 400, "it gave way to the left: " + moved);
        assertEquals(moved, later, "and does not hop back");
    }

    @Test
    void namesStayOnTheMap() {
        MapNames.Spot spot = new MapNames().place(List.of(new MapNames.Want("Pluto", 795, 200, 9, 30, 9)), List.of(),
                MAP).get(0);
        assertTrue(spot.x() + 30 <= 800, spot + "");
    }
}

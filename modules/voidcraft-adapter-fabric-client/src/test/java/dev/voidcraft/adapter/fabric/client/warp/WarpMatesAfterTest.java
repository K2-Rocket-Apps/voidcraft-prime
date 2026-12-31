package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * How long after her the last of her group goes, {@link WarpMates#after}: what her own going is lengthened by so that
 * those behind her are seen going too. On the group's own beats: 7 ticks a place (0.35 s), Riptide 4 (0.2 s). Pure.
 */
class WarpMatesAfterTest {

    /** A mate's beat is told and held as a float. */
    private static final double EPS = 1e-6;
    private static final double BEAT = 0.35;

    private static List<Warp.Mate> group(int ships, double beat) {
        List<Warp.Mate> all = new ArrayList<>();
        for (int place = 0; place < ships; place++) {
            all.add(new Warp.Mate(100 + place, place, place * beat));
        }
        return all;
    }

    @Test
    void nobodyGoesAfterOneWhoGoesAlone() {
        assertEquals(0, WarpMates.after(List.of(), 0), EPS, "no group");
        assertEquals(0, WarpMates.after(List.of(), 1.4), EPS, "no group, whatever her beat");
    }

    @Test
    void theLastToGoWaitsForNobody() {
        for (int n = 1; n <= Warp.Mate.PLACES; n++) {
            assertEquals(0, WarpMates.after(group(n, BEAT), (n - 1) * BEAT), EPS, "last of " + n);
        }
    }

    @Test
    void theFirstWaitsForTheWholeGroup() {
        for (int n = 2; n <= Warp.Mate.PLACES; n++) {
            assertEquals((n - 1) * BEAT, WarpMates.after(group(n, BEAT), 0), EPS, "first of " + n);
        }
        assertEquals(6 * 0.2, WarpMates.after(group(7, 0.2), 0), EPS, "Riptide's shorter beat");
    }

    @Test
    void oneInTheMiddleWaitsOnlyForThoseBehindHer() {
        List<Warp.Mate> seven = group(7, BEAT);
        for (int place = 0; place < 7; place++) {
            assertEquals((6 - place) * BEAT, WarpMates.after(seven, place * BEAT), EPS, "place " + place);
        }
    }

    @Test
    void thoseWhoWentBeforeHerAreNotWaitedFor() {
        // Only those who went before her are still beside her: nothing is added.
        List<Warp.Mate> before = group(7, BEAT).subList(0, 4);
        assertEquals(0, WarpMates.after(before, 5 * BEAT), EPS);
    }

    @Test
    void theOrderTheyAreToldInDoesNotMatter() {
        List<Warp.Mate> shuffled = new ArrayList<>(group(6, BEAT));
        java.util.Collections.reverse(shuffled);
        shuffled.add(1, shuffled.remove(4));
        assertEquals(4 * BEAT, WarpMates.after(shuffled, BEAT), EPS);
    }

    @Test
    void sheNeedNotBeOneOfThem() {
        // As WarpMates counts it: only those still beside her, never herself.
        List<Warp.Mate> others = List.of(new Warp.Mate(7, 2, 0.7), new Warp.Mate(9, 5, 1.75));
        assertEquals(1.75 - 0.35, WarpMates.after(others, 0.35), EPS);
    }
}

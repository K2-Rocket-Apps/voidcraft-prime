package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A grouped ship's crews are sent her group when it changes, and an unchanged one only now and then. */
final class WarpGroupRetellTest {

    private static Warp.Group group(double beat) {
        return new Warp.Group(7L, List.of(new Warp.Mate(7L, 0, 0.0, Warp.Mate.FORMATION),
                new Warp.Mate(9L, 1, beat, Warp.Mate.FORMATION)));
    }

    @Test
    void anUnchangedGroupIsSentOnceEveryRefreshNotEveryLook() {
        Warp.Group told = group(1.5);
        int sent = 0;
        // Looked at every 10 ticks for 30 s, as tellGroups does.
        for (long clock = 10; clock <= 600; clock += 10) {
            if (WarpRuntime.retellGroup(told, group(1.5), clock)) {
                sent++;
            }
        }
        assertEquals(600 / WarpRuntime.GROUP_REFRESH_TICKS, sent);
    }

    @Test
    void aNewOrChangedGroupIsSentAtOnce() {
        assertTrue(WarpRuntime.retellGroup(null, group(1.5), 13));
        assertTrue(WarpRuntime.retellGroup(group(1.5), group(2.0), 13));
        assertTrue(WarpRuntime.retellGroup(group(1.5), new Warp.Group(7L, List.of()), 13));
    }
}

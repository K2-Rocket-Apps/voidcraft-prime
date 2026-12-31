package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** ADR-0187 D20: a ship's own pace is kept while a chase times her transit, and follows what her crew change. */
class SlipstreamPaceTest {

    @Test
    void nothingWrittenIsHerOwnPace() {
        SlipstreamSolve.Run run = new SlipstreamSolve.Run(0, 0, 2.0);
        assertEquals(2.0, SlipstreamPace.own(run, null));
        assertSame(run, SlipstreamPace.natural(run, null, 50));
    }

    @Test
    void whatWasWrittenKeepsHerOwnPaceAndAFactorScalesIt() {
        SlipstreamSolve.Run kept = new SlipstreamSolve.Run(100, 400, 1.0);
        SlipstreamPace.Written written = new SlipstreamPace.Written(kept, 4.0);
        assertEquals(4.0, SlipstreamPace.own(kept, written));
        SlipstreamSolve.Run natural = SlipstreamPace.natural(kept, written, 120);
        assertEquals(new SlipstreamSolve.Run(120, 420, 4.0), natural);
        // Her crew halve her factor's speed: what is left of her transit is twice as long, and so is her own pace.
        SlipstreamSolve.Run halved = new SlipstreamSolve.Run(120, 420, 0.5);
        assertEquals(2.0, SlipstreamPace.own(halved, written), 1e-12);
    }

    @Test
    void herArrivalWaitsForTheBreakInAndIsLetGoAfter() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(0, 0, 1.0);
        // Out at 1,000; the break-in needs her till 1,100.
        assertEquals(OptionalLong.of(1_100), SlipstreamPace.hostEnd(her, null, OptionalLong.of(1_100), 500));
        assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(her, null, OptionalLong.of(900), 500),
                "room enough: left alone");
        assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(her, null, OptionalLong.empty(), 500));
        // Held: her transit was written to end at 1,100 from tick 500, at 500 permille.
        SlipstreamSolve.Run held = new SlipstreamSolve.Run(500, 500, 500.0 / 600);
        SlipstreamPace.Written written = new SlipstreamPace.Written(held, 1.0);
        assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(held, written, OptionalLong.of(1_100), 600));
        // The chase that needed it is gone: she goes on at her own pace.
        assertEquals(OptionalLong.of(600 + 417), SlipstreamPace.hostEnd(held, written, OptionalLong.empty(), 600));
    }

    /**
     * A slow host (a quarter of a permille a tick) whose break-in needs her no longer than her lane has her is left as
     * she is, tick after tick: her own end is her run's, not one reckoned again from where she is to the permille,
     * which (a retime starting her again from the whole permille) pushed her arrival a little later every time.
     */
    @Test
    void aSlowHostWhoseBreakInFitsIsNeverRewritten() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(100, 0, 0.25);
        for (long now = 100; now < 200; now++) {
            assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(her, null, OptionalLong.of(640), now),
                    "at " + now);
            assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(her, null, OptionalLong.empty(), now));
        }
        // Held to 5,000 and let go at 600: out where her own pace from where she is takes her, to the tick.
        SlipstreamSolve.Run held = new SlipstreamSolve.Run(500, 100, 900.0 / 4_500);
        SlipstreamPace.Written written = new SlipstreamPace.Written(held, 0.25);
        double at = 100 + 100 * 900.0 / 4_500;
        assertEquals(OptionalLong.of(600 + (long) Math.ceil((1000 - at) / 0.25)),
                SlipstreamPace.hostEnd(held, written, OptionalLong.empty(), 600));
        assertEquals(OptionalLong.empty(), SlipstreamPace.hostEnd(held, written, OptionalLong.of(5_000), 600));
    }
}

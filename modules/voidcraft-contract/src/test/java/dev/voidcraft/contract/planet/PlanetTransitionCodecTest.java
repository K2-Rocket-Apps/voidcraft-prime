package dev.voidcraft.contract.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Issue #41, ADR-0170 D7: the crew progress record's strict wire form. */
class PlanetTransitionCodecTest {
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private final PlanetTransitionCodec codec = new PlanetTransitionCodec();

    @Test
    void everyPhaseAndRefusalRoundTripsWithinTheBudget() {
        for (Phase phase : Phase.values()) {
            Refusal refusal = phase == Phase.REFUSED ? Refusal.OBSTRUCTED : Refusal.NONE;
            Progress progress = new Progress(7, EARTH, Intent.ENTER_ORBIT, phase, refusal, 2, 3, 9,
                    PlanetRegion.UPPER_ORBIT, "loading the destination: 3 of 9 chunks");
            byte[] bytes = codec.encode(progress);
            assertTrue(bytes.length <= PlanetTransitionCodec.MAX_BYTES);
            assertEquals(progress, codec.decode(bytes));
        }
        for (Refusal refusal : Refusal.values()) {
            if (refusal == Refusal.NONE) { continue; }
            Progress refused = new Progress(0, EARTH, Intent.LEAVE_ORBIT, Phase.REFUSED, refusal, 0, 0, 0,
                    PlanetRegion.SPACE, refusal.text());
            assertEquals(refused, codec.decode(codec.encode(refused)));
        }
        String widest = "é".repeat(Progress.MAX_DETAIL);
        Progress wide = new Progress(Long.MAX_VALUE, new CelestialKey("n".repeat(64), "p".repeat(64)),
                Intent.CANCEL, Phase.CANCELLED, Refusal.NONE, 8, Integer.MAX_VALUE, Integer.MAX_VALUE,
                PlanetRegion.SURFACE, widest);
        assertTrue(codec.encode(wide).length <= PlanetTransitionCodec.MAX_BYTES);
        assertEquals(wide, codec.decode(codec.encode(wide)));
    }

    @Test
    void malformedRecordsAreRefused() {
        byte[] good = codec.encode(new Progress(1, EARTH, Intent.ENTER_ORBIT, Phase.QUEUED, Refusal.NONE, 1, 0, 0,
                PlanetRegion.SPACE, ""));
        byte[] version = good.clone();
        version[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(version));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(good, good.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[PlanetTransitionCodec.MAX_BYTES + 1]));
        // The phase byte follows version, request and the two key strings.
        int phase = 1 + 8 + 2 + "voidcraft".length() + 2 + "sol/earth".length() + 1;
        byte[] unknownPhase = good.clone();
        unknownPhase[phase] = (byte) Phase.values().length;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(unknownPhase));
        byte[] refusedWithoutReason = good.clone();
        refusedWithoutReason[phase] = (byte) Phase.REFUSED.ordinal();
        assertThrows(IllegalArgumentException.class, () -> codec.decode(refusedWithoutReason));
        assertThrows(IllegalArgumentException.class, () -> new Progress(1, EARTH, Intent.ENTER_ORBIT, Phase.QUEUED,
                Refusal.NONE, 1, 5, 4, PlanetRegion.SPACE, ""));
    }
}

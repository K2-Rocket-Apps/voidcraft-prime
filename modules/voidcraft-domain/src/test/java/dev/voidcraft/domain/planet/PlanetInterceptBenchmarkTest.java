package dev.voidcraft.domain.planet;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0181: what one interception solve and one crossing prediction cost, for Earth, Luna and Mars, in the case the
 * runtime meets most (a hull ahead on the track) and the worst (no window: the whole horizon scanned). The runtime does
 * at most one solve per approach every 10 ticks and at most 16 approaches, so 16 worst-case solves in a tick is the
 * ceiling. Prints p50/p99/max; the bound only catches an order-of-magnitude regression.
 */
class PlanetInterceptBenchmarkTest {
    private static final PlanetIntercept.Band BAND = new PlanetIntercept.Band(-320, 575);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final PlanetInterceptTest.Orbit EARTH_ORBIT = new PlanetInterceptTest.Orbit(EARTH,
            Optional.empty(), 149_597_870_700.0 / 100_000, 240_000, 0, 24_000, WorldPoint.ORIGIN);
    private static final PlanetInterceptTest.Orbit LUNA_ORBIT = new PlanetInterceptTest.Orbit(
            PlanetProfiles.LUNA.body(), Optional.of(EARTH_ORBIT), 26_440_000_000.0 / 100_000, 36_000, 9_000, 36_000,
            WorldPoint.ORIGIN);
    private static final PlanetInterceptTest.Orbit MARS_ORBIT = new PlanetInterceptTest.Orbit(
            PlanetProfiles.MARS.body(), Optional.empty(), 227_939_200_000.0 / 100_000, 450_000, 200_000, 24_600,
            WorldPoint.ORIGIN);

    private static PlanetBinding binding(dev.voidcraft.model.planet.PlanetProfile profile) {
        return new PlanetBinding(profile.body(), 1, profile.surface(), profile.radiusBlocks(), 0, 0, 0);
    }

    private static WorldPoint along(PlanetInterceptTest.Orbit orbit, long tick, double ahead) {
        long travel = Math.round(ahead / orbit.velocity(tick).length() * 20);
        WorldPoint at = orbit.centre(tick + travel);
        return new WorldPoint(at.x(), 100, at.z());
    }

    @Test
    @DisplayName("one solve and one crossing prediction stay far inside a tick for Earth, Luna and Mars")
    void solveCost() {
        Object[][] bodies = {
            {"Earth", new PlanetBinding(EARTH, 1, OVERWORLD, 145_000, 5_800, 0, 0), EARTH_ORBIT},
            {"Luna", binding(PlanetProfiles.LUNA), LUNA_ORBIT},
            {"Mars", binding(PlanetProfiles.MARS), MARS_ORBIT},
        };
        PlanetIntercept.Capability capability = new PlanetIntercept.Capability(2.0,
                PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND);
        for (Object[] body : bodies) {
            String name = (String) body[0];
            PlanetBinding binding = (PlanetBinding) body[1];
            PlanetInterceptTest.Orbit orbit = (PlanetInterceptTest.Orbit) body[2];
            double capture = PlanetIntercept.captureRadius(binding);
            for (String kind : new String[] {"ahead", "unreachable", "crossing"}) {
                int runs = 2_000;
                long[] nanos = new long[runs];
                for (int i = -500; i < runs; i++) {
                    long now = 1_000 + Math.max(0, i) * 37L;
                    long start = System.nanoTime();
                    switch (kind) {
                        case "ahead" -> PlanetIntercept.solve(binding, orbit, along(orbit, now, capture + 40_000),
                                WorldVector.ZERO, capability, BAND, now);
                        case "unreachable" -> PlanetIntercept.solve(binding, orbit,
                                along(orbit, now, -(capture + 400_000)), WorldVector.ZERO, capability, BAND, now);
                        default -> PlanetIntercept.ticksToCapture(binding, orbit, along(orbit, now, capture + 2_000),
                                WorldVector.ZERO, now, 400);
                    }
                    if (i >= 0) { nanos[i] = System.nanoTime() - start; }
                }
                Arrays.sort(nanos);
                double p50 = nanos[runs / 2] / 1_000.0;
                double p99 = nanos[runs * 99 / 100] / 1_000.0;
                double max = nanos[runs - 1] / 1_000.0;
                System.out.println(String.format(Locale.ROOT,
                        "ADR-0181 intercept %s %-11s p50 %.1f us  p99 %.1f us  max %.1f us", name, kind, p50, p99,
                        max));
                assertTrue(p99 < 3_000.0, name + " " + kind + " p99 " + p99 + " us");
            }
        }
    }
}

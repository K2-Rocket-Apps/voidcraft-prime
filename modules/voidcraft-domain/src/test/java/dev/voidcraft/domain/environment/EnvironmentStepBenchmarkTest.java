package dev.voidcraft.domain.environment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.Shelter;
import dev.voidcraft.model.environment.ShelterField;
import dev.voidcraft.model.environment.ShelterKind;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ENV-6: what one server tick of the environmental sample costs for 1, 8 and 32 ships, four stars and the built-in
 * shelter count. Prints the measured figures; the bound only catches a regression of an order of magnitude.
 */
class EnvironmentStepBenchmarkTest {

    @Test
    @DisplayName("one tick samples 1, 8 and 32 ships well inside a tick's budget")
    void stepCost() {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        registry.defineSystem(new SystemDescriptor(sol, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(sol, CelestialKind.STAR, sol, CelestialPoint.ORIGIN, 696_000_000L));
        ShelterField shelters = new ShelterField(List.of(
                new Shelter("a:cradle", "c", ShelterKind.FIELD, 150_000, 128, 0, 6_000, 30_000, 1.0),
                new Shelter("a:arena", "a", ShelterKind.FIELD, 40_000, 128, 40_000, 700, 2_700, 1.0)));
        for (int ships : new int[] {1, 8, 32}) {
            EnvironmentRuntime runtime = new EnvironmentRuntime(new ShipEnvironmentBook(),
                    EnvironmentTuning.defaults(), StellarCatalog.builtIn(), false, shelters);
            List<EnvironmentRuntime.ShipPose> poses = new ArrayList<>();
            for (int i = 1; i <= ships; i++) {
                poses.add(new EnvironmentRuntime.ShipPose(new ShipKey(i), 579_000 + i * 100, 128, 0, true));
            }
            long tick = 0;
            for (int warm = 0; warm < 4_000; warm++) {
                runtime.tick(poses, registry, ++tick, tick, SectorLayout.standard());
            }
            int measured = 20_000;
            long start = System.nanoTime();
            for (int i = 0; i < measured; i++) {
                runtime.tick(poses, registry, ++tick, tick, SectorLayout.standard());
            }
            double microseconds = (System.nanoTime() - start) / 1_000.0 / measured;
            System.out.println(String.format(Locale.ROOT, "ENV-6 sample step, %d ships: %.2f us per tick", ships,
                    microseconds));
            assertTrue(microseconds < 1_000.0, ships + " ships cost " + microseconds + " us a tick");
        }
    }
}

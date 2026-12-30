package dev.voidcraft.bootstrap.environment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.environment.EnvironmentRuntime;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ENV-6 (#1032): the environment's whole share of a server tick for 1, 8 and 32 ships through {@link EnvironmentHost}:
 * hull survey, pose measurement, sampling with its periodic save, the harm interval and one crew member a ship. Fake
 * ship ports, and no shield bank, so shield billing is not in the figure. Prints what it measured; the bound only
 * catches a regression of an order of magnitude.
 */
class EnvironmentHostStepBenchmarkTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @TempDir
    Path root;

    @Test
    @DisplayName("the whole environment step for 1, 8 and 32 ships stays well inside a tick")
    void hostStepCost() {
        CelestialRegistry stars = new CelestialRegistry(RegistryLimits.standard());
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        stars.defineSystem(new SystemDescriptor(sol, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        stars.addBody(CelestialBody.anchored(sol, CelestialKind.STAR, sol, CelestialPoint.ORIGIN, 696_000_000L));
        MaterialCatalog materials = new MaterialCatalog();
        for (int count : new int[] {1, 8, 32}) {
            EnvironmentHost host = EnvironmentHost.open(
                    root.resolve("world" + count), root.resolve("config"), null);
            FakeShipWorld world = FakeShipWorld.withOnePlateShip();
            for (int i = 1; i < count; i++) {
                world.addPlateShip(SPACE, new WorldPoint(579_000 + i * 200, 128, 0), 1.0);
            }
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            ComputerCoreTypes.registerInto(types);
            ComponentRegistry registry = new ComponentRegistry(types);
            List<ShipHandle> ships = new ArrayList<>();
            world.directory().activeShips().forEach(ships::add);
            step(host, world, ships, registry, materials, stars, 1, 4_000);
            long start = System.nanoTime();
            step(host, world, ships, registry, materials, stars, 4_001, 20_000);
            double microseconds = (System.nanoTime() - start) / 1_000.0 / 20_000;
            System.out.println(String.format(Locale.ROOT, "ENV-6 host step, %d ships: %.2f us per tick", count,
                    microseconds));
            assertTrue(microseconds < 5_000.0, count + " ships cost " + microseconds + " us a tick");
        }
    }

    private static void step(EnvironmentHost host, FakeShipWorld world, List<ShipHandle> ships,
            ComponentRegistry registry, MaterialCatalog materials, CelestialRegistry stars, long from, int ticks) {
        for (long tick = from; tick < from + ticks; tick++) {
            List<EnvironmentRuntime.ShipPose> poses = new ArrayList<>(ships.size());
            for (ShipHandle ship : ships) {
                host.surveyHull(ship, world.blocks(), materials, tick);
                host.measure(ship, world.state()).ifPresent(poses::add);
            }
            host.sample(poses, stars, tick, tick, SectorLayout.standard());
            host.conduct(poses, tick, ship -> Optional.empty());
            TickStamp now = new TickStamp(tick);
            for (ShipHandle ship : ships) {
                host.absorb(ship, world.state(), (handle, face, energy, at) -> energy / 2,
                        (handle, face, energy) -> energy / 2, now);
                ShipKey key = ship.ship();
                host.crewStrike(new UUID(0L, key.value()), Optional.of(key), tick);
            }
        }
    }
}

package dev.voidcraft.bootstrap.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.bootstrap.shipmove.SpaceRelocationPlanner;
import dev.voidcraft.domain.environment.EnvironmentRuntime;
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
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The jar's shelters against the content that sits deep in Sol's damage zone. */
class ShelteredContentTest {

    @TempDir
    Path root;

    @Test
    @DisplayName("Cradle content, the default arrivals and the default match arena are fully screened")
    void contentIsScreened() {
        List<Shelter> shelters = shelters(MatchArena.DEFAULT);
        assertFull(shelters, SpaceRelocationPlanner.DEFAULT_ARRIVAL);
        // Sixteen capital hulls sent to the default arrival, spaced along +x.
        assertFull(shelters, new WorldPoint(150_000.5 + 16 * 300.0, 128.5, 3_000.5));
        assertFull(shelters, new WorldPoint(150_700, 140, 150));
        assertFull(shelters, new WorldPoint(149_600, 150, 250));
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                assertFull(shelters, new WorldPoint(40_000.5 + sx * MatchArena.HALF_X, 128 + MatchArena.HALF_Y,
                        40_000.5 + sz * MatchArena.HALF_Z));
            }
        }
    }

    @Test
    @DisplayName("an arena moved by the operator keeps its screen")
    void arenaShelterFollows() {
        MatchArena moved = MatchArena.at(MatchArena.SPACE, new WorldPoint(-20_000, 128, 70_000));
        assertFull(shelters(moved), new WorldPoint(-20_000, 128, 70_000));
    }

    @Test
    @DisplayName("an operator overlay removes and adds shelters; a broken overlay leaves the jar's")
    void overlay() throws Exception {
        Path directory = root.resolve("voidcraft");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(ShelterCatalog.OPERATOR_SHELTERS), """
                {"schema": 1, "shelters": [
                  {"id": "voidcraft:cradle_field", "enabled": false},
                  {"id": "server:hub", "label": "Hub screen", "kind": "station", "centre": [9000, 128, 9000],
                   "inner_radius_m": 500, "outer_radius_m": 2000, "cap_solar": 1.0}
                ]}
                """);
        List<String> ids = ShelterCatalog.load(directory).stream().map(Shelter::id).toList();
        assertEquals(List.of("server:hub"), ids);

        Files.writeString(directory.resolve(ShelterCatalog.OPERATOR_SHELTERS), "{\"schema\": 9}");
        assertEquals(List.of("voidcraft:cradle_field"),
                ShelterCatalog.load(directory).stream().map(Shelter::id).toList());
    }

    @Test
    @DisplayName("a ship at the default arrival stays warm; without the screen she cooks")
    void shelteredAndUnsheltered() {
        assertEquals(ThermalBand.WARM, tenMinutesAt(SpaceRelocationPlanner.DEFAULT_ARRIVAL,
                new ShelterField(shelters(MatchArena.DEFAULT))));
        assertEquals(ThermalBand.DAMAGE, tenMinutesAt(SpaceRelocationPlanner.DEFAULT_ARRIVAL,
                new ShelterField(List.of())));
    }

    private ThermalBand tenMinutesAt(WorldPoint at, ShelterField field) {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(sol, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(sol, CelestialKind.STAR, sol, CelestialPoint.ORIGIN, 696_000_000L));
        EnvironmentRuntime runtime = new EnvironmentRuntime(
                new ShipEnvironmentBook(), tuning, StellarCatalog.builtIn(), false, field);
        ShipKey ship = new ShipKey(1);
        var pose = new EnvironmentRuntime.ShipPose(ship, at.x(), at.y(), at.z(), true);
        for (long tick = 20; tick <= 12_000; tick += 20) {
            runtime.tick(List.of(pose), registry, tick, tick, SectorLayout.standard());
        }
        return ThermalBand.of(runtime.book().state(ship, tuning).hullCelsius(), tuning);
    }

    private List<Shelter> shelters(MatchArena arena) {
        List<Shelter> shelters = new ArrayList<>(ShelterCatalog.load(root.resolve("empty")));
        ShelterCatalog.arena(arena).ifPresent(shelters::add);
        return shelters;
    }

    private static void assertFull(List<Shelter> shelters, WorldPoint at) {
        double best = shelters.stream().mapToDouble(s -> s.weight(at.x(), at.y(), at.z())).max().orElse(0.0);
        assertTrue(best >= 1.0, "screened at " + at + " only " + best);
    }
}

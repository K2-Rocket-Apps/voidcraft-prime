package dev.voidcraft.persistence.navigation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationKnowledge;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.navigation.SurfaceSite;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0169 D6: navigation.dat round-trips, and a newer or broken file is never overwritten or silently lost. */
class NavigationStoreTest {

    private static final ShipKey SHIP = new ShipKey(5);

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    static NavigationSaveCodec.Saved sample() {
        RouteLeg warp = new RouteLeg(Optional.empty(), key("barnard"), LegMode.WARP, Optional.of(key("lane/x")),
                DistanceFrame.CELESTIAL_METRES, 5.6e16, 199, OptionalDouble.of(1.2e10), true, ChartLevel.SURVEYED,
                List.of(DisclosedFeature.known(FeatureCategory.HAZARD, "gravitational shear", 4, false),
                        DisclosedFeature.suspected(FeatureCategory.ANOMALY)), Optional.empty(), Optional.empty());
        RouteLeg orbit = new RouteLeg(Optional.of(key("barnard")), key("barnard/b/low"), LegMode.ORBIT_INSERTION,
                Optional.empty(), DistanceFrame.WORLD_METRES, 1234.5, 13, OptionalDouble.empty(), false,
                ChartLevel.CHARTED, List.of(), Optional.of(PlanetRegion.LOW_ORBIT), Optional.empty());
        RouteLeg descent = new RouteLeg(Optional.of(key("barnard/b/low")), key("barnard/b/site"), LegMode.DESCENT,
                Optional.empty(), DistanceFrame.WORLD_METRES, 9000, 120, OptionalDouble.empty(), false,
                ChartLevel.CHARTED, List.of(), Optional.empty(), Optional.of(new SurfaceSite(CubeFace.NEG_Z, 10, -20)));
        RoutePlan plan = new RoutePlan(SHIP, key("barnard/b/site"), RoutePreference.SAFEST, 7, 4400,
                List.of(warp, orbit, descent));
        return new NavigationSaveCodec.Saved(12, 0x5eedL,
                List.of(new NavigationKnowledge.Entry(SHIP, key("vael"), ChartLevel.CHARTED),
                        new NavigationKnowledge.Entry(new ShipKey(6), key("gone/forever"), ChartLevel.SURVEYED)),
                List.of(new RoutePlanBook.Confirmed(plan, PlanStatus.STALE, StaleReason.LANE_MISSING, 99, 8)));
    }

    @Test
    @DisplayName("every chart entry and plan, features and sites included, comes back exactly")
    void roundTrip() {
        NavigationSaveCodec.Saved saved = sample();
        NavigationSaveCodec.Saved back = NavigationSaveCodec.decode(NavigationSaveCodec.encode(saved));
        assertEquals(saved, back);
        assertEquals(key("gone/forever"), back.charts().get(1).key(), "a key the catalog lost is kept as it was");
    }

    @Test
    @DisplayName("save, close and load again through the store")
    void throughTheStore(@TempDir Path directory) {
        FileNavigationStore store = new FileNavigationStore(directory);
        assertEquals(FileNavigationStore.Outcome.ABSENT, store.load().outcome());
        store.save(NavigationSaveCodec.encode(sample()));
        store.close();
        FileNavigationStore again = new FileNavigationStore(directory);
        FileNavigationStore.Load load = again.load();
        assertEquals(FileNavigationStore.Outcome.LOADED, load.outcome());
        assertEquals(sample(), load.saved().orElseThrow());
        again.close();
    }

    @Test
    @DisplayName("a newer build's file is left byte for byte and nothing is saved over it")
    void newerSchemaKept(@TempDir Path directory) throws Exception {
        byte[] newer = ByteBuffer.allocate(32).putInt(NavigationSaveCodec.MAGIC).putInt(NavigationSaveCodec.SCHEMA + 1)
                .putLong(3).putLong(0).putInt(0).putInt(0).array();
        Files.write(directory.resolve(FileNavigationStore.FILE), newer);
        assertThrows(NavigationSaveCodec.NewerSchemaException.class, () -> NavigationSaveCodec.decode(newer));
        FileNavigationStore store = new FileNavigationStore(directory);
        FileNavigationStore.Load load = store.load();
        assertEquals(FileNavigationStore.Outcome.NEWER_SCHEMA_KEPT, load.outcome());
        assertTrue(store.savesRefused());
        store.save(NavigationSaveCodec.encode(sample()));
        store.close();
        assertArrayEquals(newer, Files.readAllBytes(directory.resolve(FileNavigationStore.FILE)));
    }

    @Test
    @DisplayName("a corrupt file is set aside, not deleted, and the next save starts a fresh one")
    void corruptSetAside(@TempDir Path directory) throws Exception {
        byte[] encoded = NavigationSaveCodec.encode(sample());
        byte[] truncated = java.util.Arrays.copyOf(encoded, encoded.length - 7);
        Files.write(directory.resolve(FileNavigationStore.FILE), truncated);
        FileNavigationStore store = new FileNavigationStore(directory);
        assertEquals(FileNavigationStore.Outcome.SET_ASIDE, store.load().outcome());
        assertArrayEquals(truncated, Files.readAllBytes(directory.resolve(FileNavigationStore.FILE + ".unreadable")));
        store.save(encoded);
        store.close();
        assertArrayEquals(encoded, Files.readAllBytes(directory.resolve(FileNavigationStore.FILE)));
    }
}

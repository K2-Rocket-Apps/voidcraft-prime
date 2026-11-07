package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 8, mode 5: a station's landing sites, read from its world blocks within a budget. */
class StationSiteCatalogTest {

    static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    /** A world of solid cells, everything else clear and loaded, and a ready flag. */
    static final class World implements TransportStations {
        final Set<BlockCell> solid = new HashSet<>();
        final Set<BlockCell> people = new HashSet<>();
        boolean ready = true;
        long reads;
        int demands;

        @Override
        public List<Station> near(DimensionKey dimension, WorldPoint at, double rangeMetres, int limit) {
            return List.of();
        }

        @Override
        public void demand(Station station, long holdTicks) {
            demands++;
        }

        @Override
        public boolean ready(Station station) {
            return ready;
        }

        @Override
        public boolean floor(DimensionKey dimension, BlockCell cell) {
            reads++;
            return solid.contains(cell);
        }

        @Override
        public boolean clear(DimensionKey dimension, BlockCell cell) {
            reads++;
            return !solid.contains(cell);
        }

        @Override
        public boolean occupied(DimensionKey dimension, BlockCell feet) {
            return people.contains(feet);
        }

        /** A deck of plate, x and z from -r to r, at a height. */
        void deck(int y, int r) {
            for (int x = -r; x <= r; x++) {
                for (int z = -r; z <= r; z++) {
                    solid.add(new BlockCell(x, y, z));
                }
            }
        }
    }

    static final TransportStations.Station STATION = new TransportStations.Station(
            new CelestialKey("voidcraft", "cradle_station"), "CRADLE STATION", SPACE, new WorldPoint(0.5, 100.5, 0.5),
            16);

    private static StationSiteCatalog.Catalog build(StationSiteCatalog catalog, World world, long from) {
        for (long tick = from; tick < from + 500; tick++) {
            catalog.request(STATION, tick);
            catalog.tick(tick);
            Optional<StationSiteCatalog.Catalog> built = catalog.catalogOf(STATION.key());
            if (built.isPresent()) {
                return built.orElseThrow();
            }
        }
        throw new AssertionError("no catalog in 500 ticks");
    }

    @Test
    @DisplayName("a deck gives sites on its top, nearest the centre first, apart, within the budget each tick")
    void aDeck() {
        World world = new World();
        world.deck(99, 12);
        StationSiteCatalog catalog = new StationSiteCatalog(world);
        StationSiteCatalog.Catalog built = build(catalog, world, 0);
        assertFalse(built.sites().isEmpty());
        assertTrue(built.sites().size() <= StationSiteCatalog.MAX_SITES);
        for (StationSiteCatalog.Site site : built.sites()) {
            assertEquals(99, site.floor().y(), "on top of the deck: " + site);
            assertEquals(0, Math.floorMod(site.floor().x(), StationSiteCatalog.GRID));
        }
        StationSiteCatalog.Site first = built.sites().get(0);
        assertTrue(Math.abs(first.floor().x()) <= 2 && Math.abs(first.floor().z()) <= 2, "nearest first: " + first);
        for (int i = 0; i < built.sites().size(); i++) {
            for (int j = i + 1; j < built.sites().size(); j++) {
                BlockCell a = built.sites().get(i).floor();
                BlockCell b = built.sites().get(j).floor();
                double d = Math.sqrt(Math.pow(a.x() - b.x(), 2) + Math.pow(a.z() - b.z(), 2));
                assertTrue(d >= StationSiteCatalog.SEPARATION - 1e-9, a + " and " + b);
            }
        }
        assertEquals(1, built.revision());
        assertTrue(catalog.probes() > 0);
    }

    @Test
    @DisplayName("no reads at all while the station is not built or not resident")
    void nothingReadUntilReady() {
        World world = new World();
        world.deck(99, 12);
        world.ready = false;
        StationSiteCatalog catalog = new StationSiteCatalog(world);
        for (long tick = 0; tick < 100; tick++) {
            catalog.request(STATION, tick);
            catalog.tick(tick);
        }
        assertEquals(0, world.reads);
        assertTrue(catalog.catalogOf(STATION.key()).isEmpty());
    }

    @Test
    @DisplayName("a cell with a block over it, or a low ceiling, is no site; a station nobody asks about is forgotten")
    void ceilingsAndForgetting() {
        World world = new World();
        world.deck(99, 12);
        world.deck(101, 12);
        StationSiteCatalog catalog = new StationSiteCatalog(world);
        StationSiteCatalog.Catalog built = build(catalog, world, 0);
        assertTrue(built.sites().stream().noneMatch(site -> site.floor().y() == 99), "one cell of headroom is not two");
        catalog.tick(10_000);
        assertEquals(0, catalog.held());
    }

    @Test
    @DisplayName("each tick reads at most the budget")
    void budget() {
        World world = new World();
        world.deck(99, 12);
        StationSiteCatalog catalog = new StationSiteCatalog(world);
        long last = 0;
        for (long tick = 0; tick < 20; tick++) {
            catalog.request(STATION, tick);
            catalog.tick(tick);
            assertTrue(world.reads - last <= StationSiteCatalog.PROBES_PER_TICK + 1, "tick " + tick);
            last = world.reads;
        }
    }
}

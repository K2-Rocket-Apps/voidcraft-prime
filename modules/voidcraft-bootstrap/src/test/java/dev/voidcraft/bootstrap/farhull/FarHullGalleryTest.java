package dev.voidcraft.bootstrap.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Issue #999's far-ship gallery: where each ship stands, and that they are started one at a time.
 *
 * <p>Red without {@link FarHullGallery}: nothing places hulls kilometres away to judge. Red if the heading were read
 * the wrong way round: a player facing +z (yaw 0) would find the gallery behind them.
 */
class FarHullGalleryTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void theGalleryStandsAlongTheHeadingAtItsDistances() {
        WorldPoint eye = new WorldPoint(100, 64, -50);
        List<WorldPoint> facingSouth = FarHullGallery.origins(eye, 0f);
        for (int i = 0; i < FarHullGallery.PLACES.size(); i++) {
            FarHullGallery.Place place = FarHullGallery.PLACES.get(i);
            WorldPoint at = facingSouth.get(i);
            assertEquals(-50 + place.metres(), at.z(), 1e-6, "yaw 0 faces +z");
            assertEquals(100 - place.sideways(), at.x(), 1e-6, "set to one side");
            assertEquals(64, at.y(), 1e-9);
            double distance = at.distanceTo(eye);
            assertTrue(distance >= place.metres() && distance < place.metres() * 1.2, place + " at " + distance);
        }
        List<WorldPoint> facingWest = FarHullGallery.origins(eye, 90f);
        assertEquals(100 - 1_000, facingWest.get(0).x(), 1e-6, "yaw 90 faces -x");
        assertTrue(FarHullGallery.PLACES.stream().anyMatch(place -> place.kind().equals("cosco")));
        assertTrue(FarHullGallery.PLACES.stream().mapToDouble(FarHullGallery.Place::metres).max().orElse(0) >= 10_000);
    }

    @Test
    void shipsAreStartedOneAtATimeAndABusySpawnWaits() {
        FarHullGallery gallery = new FarHullGallery();
        UUID player = UUID.randomUUID();
        List<String> told = gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, player);
        assertEquals(FarHullGallery.PLACES.size() + 1, told.size());
        assertTrue(gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, player).get(0).contains("still being built"),
                "a second gallery is not queued over the first");
        FakeSpawns spawns = new FakeSpawns();
        for (int tick = 0; tick < 100; tick++) {
            gallery.tick(spawns);
        }
        assertTrue(spawns.started.isEmpty(), "nothing starts while the spawn service is busy");
        for (int ship = 0; ship < FarHullGallery.PLACES.size(); ship++) {
            spawns.busy = false;
            for (int tick = 0; tick < 20; tick++) {
                gallery.tick(spawns);
            }
        }
        assertEquals(FarHullGallery.PLACES.stream().map(FarHullGallery.Place::kind).toList(), spawns.started);
        assertEquals(0, gallery.remaining());
    }

    /**
     * Fault 3 of the 2026-12-28 run: the live script waited a fixed time for the gallery, and could not tell a Tempest
     * that never finished from one that was slow. The gallery says once, in one plain line, when every ship it
     * started has stood or failed.
     */
    @Test
    void theGallerySaysOnceWhenEveryShipStands() {
        FarHullGallery gallery = new FarHullGallery();
        gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, UUID.randomUUID());
        FakeSpawns spawns = new FakeSpawns();
        spawns.busy = false;
        spawns.buildsFor = 3;
        runUntilQuiet(gallery, spawns);

        assertEquals(FarHullGallery.PLACES.size(), spawns.started.size());
        assertEquals(Optional.of("far-ship gallery: done, 5 of 5 stand"), gallery.finished());
        assertFalse(gallery.building());
        assertTrue(gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, UUID.randomUUID()).get(0)
                .startsWith("far-ship gallery queued"), "a finished gallery can be queued again");
        assertEquals(Optional.empty(), gallery.finished(), "and the new one is not finished yet");
    }

    @Test
    void theGalleryNamesEveryShipThatFailed() {
        FarHullGallery gallery = new FarHullGallery();
        gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, UUID.randomUUID());
        FakeSpawns spawns = new FakeSpawns();
        spawns.busy = false;
        spawns.buildsFor = 1;
        spawns.fails.put(5, "spawned ship 5 (USS Tempest) failed: step uss-tempest-assemble: timed out");
        runUntilQuiet(gallery, spawns);

        String line = gallery.finished().orElseThrow();
        assertTrue(line.startsWith("far-ship gallery: done, 4 of 5 stand; failed: tempest at 10000 m (spawned ship 5"
                + " (USS Tempest) failed: step uss-tempest-assemble: timed out)"), line);
    }

    @Test
    void aGalleryThatGaveUpWaitingStillSaysItIsDone() {
        FarHullGallery gallery = new FarHullGallery();
        gallery.start(SPACE, new WorldPoint(0, 100, 0), 0f, UUID.randomUUID());
        FakeSpawns spawns = new FakeSpawns();
        spawns.busy = false;
        spawns.busyAfter = 2;
        for (int tick = 0; tick < FarHullGallery.WAIT_TICKS + 200; tick++) {
            gallery.tick(spawns);
        }

        String line = gallery.finished().orElseThrow();
        assertTrue(line.startsWith("far-ship gallery: done, 2 of 5 stand; failed: endeavour at 4000 m (never started:"),
                line);
        assertTrue(line.contains("cosco at 8000 m (never started:") && line.contains("tempest at 10000 m (never"),
                line);
    }

    private static void runUntilQuiet(FarHullGallery gallery, FakeSpawns spawns) {
        for (int tick = 0; tick < 2_000 && gallery.finished().isEmpty(); tick++) {
            spawns.tick();
            gallery.tick(spawns);
        }
    }

    /** A spawn service that builds one ship at a time, each for a few of the gallery's looks. */
    private static final class FakeSpawns implements FarHullGallery.Spawns {
        final List<String> started = new ArrayList<>();
        final Map<Integer, String> fails = new HashMap<>();
        final Map<Integer, Integer> building = new HashMap<>();
        boolean busy = true;
        int buildsFor;
        int busyAfter = Integer.MAX_VALUE;

        void tick() {
            building.replaceAll((number, left) -> Math.max(0, left - 1));
        }

        @Override
        public int start(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
                Optional<UUID> player) {
            if (busy || started.size() >= busyAfter
                    || building.values().stream().anyMatch(left -> left > 0)) {
                throw new DevCommandException("spawned ship " + started.size() + " is still being built");
            }
            started.add(kind);
            int number = started.size();
            building.put(number, buildsFor);
            if (busyAfter == Integer.MAX_VALUE && buildsFor == 0) {
                busy = true;
            }
            return number;
        }

        @Override
        public Optional<FarHullGallery.Standing> standing(int number) {
            if (building.getOrDefault(number, 0) > 0) {
                return Optional.empty();
            }
            String why = fails.get(number);
            return Optional.of(new FarHullGallery.Standing(why == null, why == null ? "" : why));
        }
    }
}

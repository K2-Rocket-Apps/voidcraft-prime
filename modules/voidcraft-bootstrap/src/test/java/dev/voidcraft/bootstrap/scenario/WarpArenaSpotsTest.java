package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Seen live (2026-12-28, snapshots/evidence/play2/server.log, 15:42): the owner started {@code scenario warp}, and
 * three seconds later spawned an Endeavour 2 with {@code /voidcraftdev ship spawn}. It was put beside the player, just
 * inside the eight blocks the warp spawn keeps clear round her. The scenario was stopped and the spawned ship rightly
 * stayed; from then on every start of WARP failed at its first step with {@code ARENA_SPAWN_OCCUPIED}, because its
 * arena ({@link ScenarioBuild#fixedArena}) had exactly one place and nowhere else to go.
 *
 * <p>Her place in open space does not matter to her, so the warp scenarios take the first clear one of a fixed, bounded
 * set of places round it ({@link ScenarioBuild#openSpaceArena}), far enough apart that a ship as large as hers parked
 * in one is not in the next; the ship in the way is never touched. When every place is taken she is refused, naming
 * what is in the way and how to clear it. A match arena's place matters (ADR-0124), and it keeps its one place and its
 * refusal ({@code MatchArenaIntegrationTest.anOccupiedSpawnFailsTheMatchByName}).
 */
class WarpArenaSpotsTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a4e1");
    /** What the owner's server named in the way, word for word. */
    private static final String PARKED = "ship 16 (voidcraft-spawn-3-endeavour-2) spanning x 589..616 y 66..76"
            + " z 40041..40089";
    /** Where it stood. */
    private static final BlockRegion PARKED_AT = BlockRegion.between(new BlockCell(589, 66, 40041),
            new BlockCell(616, 76, 40089));

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Her drive as nobody arms it: she is built and the player brought to her, and nothing more is asked of it. */
    private static final WarpScenario.Orders IDLE = new WarpScenario.Orders() {
        @Override
        public List<String> navigation(String request) {
            return List.of("route confirmed");
        }

        @Override
        public List<String> drive(String request) {
            return List.of("ACCEPTED");
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return Warp.Progress.idle();
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }
    };

    /** The warp scenario, of one kind, on the in-process server. */
    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final WarpScenario scenario;
        final ScenarioManager manager;
        /** The most spawns the arena step judged in any one tick. */
        int mostJudgedInATick;

        Rig(Warp.Kind kind) {
            scenario = new WarpScenario(false, kind, IDLE);
            manager = new ScenarioManager(new ScenarioRegistry().register(scenario), harness.systems, stage);
            harness.step(null);
        }

        ScenarioRun start() {
            manager.start(scenario.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            return manager.active().orElseThrow();
        }

        /**
         * Steps until the run is past its arena or has stopped advancing, counting how many spawns each of the arena's
         * ticks judged. A run refused with nothing built does not rest at FAILED: the manager cleans it up in the same
         * tick, and it is CLEANED, which is not {@link ScenarioLifecycle#ended()}.
         */
        void passTheArena(ScenarioRun run) {
            for (int i = 0; i < ScenarioBuild.SURVEY_TIMEOUT + 10 && run.lifecycle().advancing() && inArena(run); i++) {
                int before = stage.obstructionExceptions().size();
                harness.step(manager);
                mostJudgedInATick = Math.max(mostJudgedInATick, stage.obstructionExceptions().size() - before);
            }
        }

        void untilRunning(ScenarioRun run) {
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }

        private static boolean inArena(ScenarioRun run) {
            return run.currentStep().map(step -> step.label().equals("arena")).orElse(true);
        }
    }

    private static List<BlockCell> spots() {
        return ScenarioBuild.openSpaceSpots(WarpScenario.CENTRE, List.of(WarpScenario.FOOTPRINT));
    }

    /** The region a spot keeps clear: her footprint moved there, and {@value ScenarioBuild#SPAWN_CLEARANCE} round. */
    private static BlockRegion clearAt(BlockCell spot) {
        int dx = spot.x() - WarpScenario.CENTRE.x();
        int dz = spot.z() - WarpScenario.CENTRE.z();
        int c = ScenarioBuild.SPAWN_CLEARANCE;
        return BlockRegion.between(WarpScenario.FOOTPRINT.min().offset(dx - c, -c, dz - c),
                WarpScenario.FOOTPRINT.max().offset(dx + c, c, dz + c));
    }

    private static Set<Long> chunksOf(BlockRegion region) {
        Set<Long> chunks = new HashSet<>();
        for (int cx = region.min().x() >> 4; cx <= region.max().x() >> 4; cx++) {
            for (int cz = region.min().z() >> 4; cz <= region.max().z() >> 4; cz++) {
                chunks.add((cx & 0xffffffffL) | ((long) cz << 32));
            }
        }
        return chunks;
    }

    private static boolean overlaps(BlockRegion a, BlockRegion b) {
        return a.max().x() >= b.min().x() && a.min().x() <= b.max().x() && a.max().y() >= b.min().y()
                && a.min().y() <= b.max().y() && a.max().z() >= b.min().z() && a.min().z() <= b.max().z();
    }

    @Test
    void herPlacesAreFixedBoundedAndFarEnoughApartForAShipAsLargeAsHers() {
        List<BlockCell> spots = spots();
        assertEquals(ScenarioBuild.OPEN_SPACE_SPOTS, spots.size(), spots::toString);
        assertEquals(WarpScenario.CENTRE, spots.get(0), "her own place is tried first");
        assertEquals(spots, spots(), "the same places in the same order every time");
        assertEquals(spots.size(), new HashSet<>(spots).size(), "no place twice: " + spots);
        int largest = Math.max(WarpScenario.FOOTPRINT.max().x() - WarpScenario.FOOTPRINT.min().x() + 1,
                WarpScenario.FOOTPRINT.max().z() - WarpScenario.FOOTPRINT.min().z() + 1);
        for (int i = 0; i < spots.size(); i++) {
            assertEquals(WarpScenario.CENTRE.y(), spots.get(i).y(), "every place is at her own height");
            for (int j = i + 1; j < spots.size(); j++) {
                BlockRegion a = clearAt(spots.get(i));
                BlockRegion b = clearAt(spots.get(j));
                // The gap between two places' clear regions, along whichever axis parts them.
                int gapX = Math.max(b.min().x() - a.max().x(), a.min().x() - b.max().x()) - 1;
                int gapZ = Math.max(b.min().z() - a.max().z(), a.min().z() - b.max().z()) - 1;
                assertTrue(Math.max(gapX, gapZ) >= largest, "a ship " + largest + " blocks long lying in "
                        + spots.get(i) + "'s clear region cannot also be in " + spots.get(j) + "'s");
                Set<Long> shared = chunksOf(a);
                shared.retainAll(chunksOf(b));
                assertEquals(Set.of(), shared, "releasing a refused place never lets go of another's chunks");
            }
        }
        assertFalse(overlaps(PARKED_AT, clearAt(spots.get(1))), "the owner's parked ship is not in the next place");
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aShipParkedInHerPlaceSendsHerToTheNextClearOneAndIsLeftAlone(Warp.Kind kind) {
        Rig rig = new Rig(kind);
        rig.stage.occupy(PARKED_AT, PARKED);
        ScenarioRun run = rig.start();
        rig.passTheArena(run);
        assertFalse(run.lifecycle().ended(), () -> "the run ended at its arena: " + run.failure());

        BlockCell next = spots().get(1);
        ArenaSite site = run.context().requireSite();
        assertEquals(next.x(), site.originX(), site::toString);
        assertEquals(next.z(), site.originZ(), site::toString);
        assertEquals(next.y() - 1, site.padY(), site::toString);
        Set<Long> refused = chunksOf(clearAt(spots().get(0)));
        refused.retainAll(rig.stage.forcedChunks(FakeShipWorld.OVERWORLD));
        assertEquals(Set.of(), refused, "every chunk forced to judge her own place was let go when it was refused");
        assertEquals(1, rig.mostJudgedInATick, "one place judged a tick, and only once its chunks have loaded");
        assertTrue(rig.transcript().contains("voidcraft-spawn-3-endeavour-2"),
                "the player is told why she is not in her own place:\n" + rig.transcript());

        rig.untilRunning(run);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), () -> run.failure() + "\n" + rig.transcript());
        // Everything after the arena follows the place chosen: she is built there, and the player brought to her.
        ScenarioShip her = run.context().ships().get(0);
        WorldPoint plate = new ScenarioReadouts(rig.harness.systems).world(her, her.plateCentre()).orElseThrow();
        assertEquals(next.x() + 0.5, plate.x(), 1.0, plate::toString);
        assertEquals(next.z() + 0.5, plate.z(), 1.0, plate::toString);
        assertEquals(List.of(), rig.stage.forcedChunks(FakeShipWorld.OVERWORLD).stream()
                .filter(refusedChunk -> chunksOf(clearAt(spots().get(0))).contains(refusedChunk)).toList());

        // Stopping her takes away her ship and nothing else: the parked one is not the scenario's to delete.
        int deletedBefore = rig.stage.deleted;
        rig.manager.stop();
        assertEquals(deletedBefore + 1, rig.stage.deleted, "only her own ship is deleted");
        assertTrue(rig.stage.obstruction(FakeShipWorld.OVERWORLD, PARKED_AT, Optional.empty()).isPresent());
    }

    @Test
    void whenEveryPlaceIsTakenSheIsRefusedNamingWhatIsInTheWayAndHowToClearIt() {
        Rig rig = new Rig(Warp.Kind.NORMAL);
        List<BlockCell> spots = spots();
        rig.stage.occupy(PARKED_AT, PARKED);
        for (int i = 1; i < spots.size() - 1; i++) {
            rig.stage.occupy(clearAt(spots.get(i)), "ship " + (20 + i) + " (voidcraft-spawn-4-drone) spanning a drone");
        }
        rig.stage.occupy(clearAt(spots.get(spots.size() - 1)), "ship 30 (Kestrel) spanning the player's own build");
        ScenarioRun run = rig.start();
        rig.passTheArena(run);

        // She has nowhere to go: the arena fails the run, and as nothing was built the manager cleans it up at once.
        assertEquals(ScenarioLifecycle.CLEANED, run.lifecycle(), () -> "she has nowhere to go: " + rig.transcript());
        String failure = run.failure();
        assertNotNull(failure, "the run failed, and was not merely stopped");
        assertTrue(failure.startsWith("step arena: "), failure);
        assertTrue(failure.contains("ARENA_SPAWN_OCCUPIED"), failure);
        assertTrue(failure.contains("all " + ScenarioBuild.OPEN_SPACE_SPOTS + " places"), failure);
        assertTrue(failure.contains("voidcraft-spawn-3-endeavour-2"), failure);
        assertTrue(failure.contains("voidcraft-spawn-4-drone"), failure);
        assertTrue(failure.contains("Kestrel"), failure);
        for (BlockCell spot : spots) {
            assertTrue(failure.contains("x=" + spot.x() + " z=" + spot.z()), "names " + spot + ": " + failure);
        }
        // What the player can do: the real command for a spawned ship, and plain words for anything else.
        assertTrue(failure.contains("/voidcraftdev ship despawn 3"), failure);
        assertTrue(failure.contains("/voidcraftdev ship despawn 4"), failure);
        assertTrue(failure.contains("fly or move"), failure);
        assertEquals(1, rig.mostJudgedInATick, "one place judged a tick");
        assertEquals(0, rig.stage.forcedChunks(), "every chunk forced to judge a place is let go");
        assertEquals(0, rig.stage.deleted, "nothing in the way is deleted");
        assertEquals(0, rig.stage.liveShips(), "and nothing was built");
    }

    /**
     * On a real server a place's chunks take time to load. The arena's watchdog starts over each time it moves on (a
     * place forced, a place refused), so {@link ScenarioBuild#SURVEY_TIMEOUT} bounds the wait for one place, not for
     * all nine: nine slow places take far longer than one timeout and she is still refused by name, not timed out.
     */
    @Test
    void ninePlacesThatEachLoadSlowlyAreAllJudgedAndSheIsRefusedNotTimedOut() {
        Rig rig = new Rig(Warp.Kind.NORMAL);
        List<BlockCell> spots = spots();
        rig.stage.occupy(PARKED_AT, PARKED);
        for (int i = 1; i < spots.size(); i++) {
            rig.stage.occupy(clearAt(spots.get(i)), "ship " + (20 + i) + " (voidcraft-spawn-4-drone) spanning a drone");
        }
        int chunksAPlace = chunksOf(clearAt(spots.get(0))).size();
        for (BlockCell spot : spots) {
            BlockRegion clear = clearAt(spot);
            for (int cx = clear.min().x() >> 4; cx <= clear.max().x() >> 4; cx++) {
                for (int cz = clear.min().z() >> 4; cz <= clear.max().z() >> 4; cz++) {
                    rig.stage.unload(cx, cz);
                }
            }
        }
        // The fake loads one chunk a look: each place's wait is most of a timeout, and nine of them many timeouts.
        int looks = (ScenarioBuild.SURVEY_TIMEOUT * 3 / 4) / chunksAPlace;
        rig.stage.loadsInBackgroundAfter(looks);
        ScenarioRun run = rig.start();

        int ticks = rig.harness.runUntil(rig.manager, 12 * ScenarioBuild.SURVEY_TIMEOUT,
                () -> !run.lifecycle().advancing());

        assertFalse(run.lifecycle().advancing(), "the arena came to an end");
        String failure = run.failure();
        assertNotNull(failure, rig::transcript);
        assertFalse(failure.contains("timed out"), failure);
        assertTrue(failure.contains("all " + ScenarioBuild.OPEN_SPACE_SPOTS + " places"), failure);
        assertTrue(ticks > 2 * ScenarioBuild.SURVEY_TIMEOUT,
                "the nine waits together were longer than any one timeout: " + ticks + " ticks");
        assertEquals(0, rig.stage.forcedChunks(), "every chunk forced to judge a place is let go");
    }

    @Test
    void aShipSpawnedBesideThePlayerWhileSheRunsLeavesHerAloneAndStaysWhenSheIsStopped() {
        Rig rig = new Rig(Warp.Kind.NORMAL);
        ShipSpawnService spawns = new ShipSpawnService(rig.harness.systems, rig.stage);
        rig.harness.spawns = spawns;
        ScenarioRun run = rig.start();
        rig.untilRunning(run);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), () -> run.failure() + "\n" + rig.transcript());
        List<ScenarioShip> ships = run.context().ships();
        ScenarioShip her = ships.get(0);
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        WorldPoint where = read.world(her, her.plateCentre()).orElseThrow();

        // As the owner did: an Endeavour 2 spawned where he stood, three seconds in.
        List<String> told = spawns.spawn("endeavour2", FakeShipWorld.OVERWORLD,
                new WorldPoint(602.5, FakeScenarioStage.SURFACE_Y + 1, 40_014.5), 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        rig.harness.runUntil(rig.manager, 6_000, () -> spawns.built(number) || spawns.count() == 0);
        assertTrue(spawns.built(number), spawns.spawned() + "\n" + rig.transcript());

        assertSame(run, rig.manager.active().orElseThrow(), "the same run");
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run::failure);
        assertEquals(ships, run.context().ships(), "with the same ship");
        WorldPoint now = read.world(her, her.plateCentre()).orElseThrow();
        assertEquals(where.x(), now.x(), 1e-6);
        assertEquals(where.z(), now.z(), 1e-6);
        List<ShipKey> keys = new ArrayList<>();
        ships.forEach(ship -> keys.add(ship.key()));
        assertFalse(keys.contains(spawns.ship(number).orElseThrow().key()), "the spawned ship is not hers");

        rig.manager.stop();
        rig.harness.step(rig.manager);
        assertTrue(spawns.built(number), "his own ship stays when she is stopped: " + spawns.spawned());
    }
}

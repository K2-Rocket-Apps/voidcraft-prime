package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ALICE;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ARENA;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.BOB;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.COUNTDOWN;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.RESULTS;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.told;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.bootstrap.match.MatchArenaLedger;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchHull;
import dev.voidcraft.bootstrap.match.MatchResult;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchSide;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Issue #315's in-process proof: the fixed arena, the bow-to-bow spawn layout, the bounds and their out-of-bounds rule,
 * the reset's retries and clean-state check over ten consecutive matches, and the crash sweep on the next "boot" of a
 * server killed mid-match.
 */
class MatchArenaIntegrationTest {

    private static MatchRuntimeIntegrationTest.Rig rig() {
        return new MatchRuntimeIntegrationTest.Rig();
    }

    private static List<String> start(MatchRuntimeIntegrationTest.Rig rig, int perSide, int seconds) {
        return rig.runtime.start(List.of(ALICE, BOB), OptionalInt.of(perSide), seconds > 0 ? OptionalInt.of(seconds)
                : OptionalInt.empty(), "the console");
    }

    private static ShipFrame frame(MatchRuntimeIntegrationTest.Rig rig, ShipKey ship) {
        return rig.harness.world.frameOf(ship);
    }

    /** Where the outer face of a ship's foremost block is in the world. */
    private static WorldPoint bowFace(MatchRuntimeIntegrationTest.Rig rig, ScenarioShip ship, MatchHull hull) {
        int bow = hull.bounds().max().z();
        ModelPoint local = new ModelPoint(ship.plateCentre().x() + 0.5, ship.plateCentre().y() + 0.5,
                ship.plateCentre().z() + bow + 1.0);
        return frame(rig, ship.key()).toWorld(local);
    }

    private static double degreesBetween(WorldVector a, WorldVector b) {
        double cos = (a.x() * b.x() + a.y() * b.y() + a.z() * b.z())
                / Math.sqrt((a.x() * a.x() + a.y() * a.y() + a.z() * a.z()) * (b.x() * b.x() + b.y() * b.y()
                        + b.z() * b.z()));
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))));
    }

    // ------------------------------------------------------------------ spawn layout

    @Test
    void shipsSpawnBowToBowAtTheConfiguredGapForEverySlot() {
        for (int perSide = 1; perSide <= 2; perSide++) {
            MatchRuntimeIntegrationTest.Rig rig = rig();
            start(rig, perSide, 0);
            rig.until(MatchState.COUNTDOWN, 6_000);
            List<ScenarioShip> ships = rig.runtime.run().orElseThrow().context().ships();
            assertEquals(2 * perSide, ships.size());
            for (int slot = 1; slot <= perSide; slot++) {
                MatchHull hull = slot == 1 ? MatchHull.ENDEAVOUR : MatchHull.STRAKE;
                ScenarioShip a = rig.runtime.run().orElseThrow().context().ship(hull.title() + " A" + slot);
                ScenarioShip b = rig.runtime.run().orElseThrow().context().ship(hull.title() + " B" + slot);
                WorldVector forwardA = frame(rig, a.key()).toWorld(FlightController.FORWARD);
                WorldVector forwardB = frame(rig, b.key()).toWorld(FlightController.FORWARD);
                double opposed = 180.0 - degreesBetween(forwardA, forwardB);
                assertTrue(opposed <= 5.0, "slot " + slot + ": forwards oppose within 5 degrees, off by " + opposed);
                assertTrue(degreesBetween(forwardA, new WorldVector(0, 0, 1)) <= 5.0, "side A faces south");
                assertTrue(degreesBetween(forwardB, new WorldVector(0, 0, -1)) <= 5.0, "side B faces north");
                // Each bow points at the other ship.
                WorldPoint faceA = bowFace(rig, a, hull);
                WorldPoint faceB = bowFace(rig, b, hull);
                WorldVector aToB = new WorldVector(faceB.x() - faceA.x(), faceB.y() - faceA.y(),
                        faceB.z() - faceA.z());
                assertTrue(degreesBetween(forwardA, aToB) <= 5.0, "A's bow points at B");
                assertEquals(MatchArena.SPAWN_GAP, faceB.z() - faceA.z(), 1e-6,
                        "slot " + slot + ": the bows are the configured gap apart");
                // And both stand inside the play volume, clear of its edge warning.
                for (ScenarioShip ship : List.of(a, b)) {
                    double depth = ARENA.depthInside(frame(rig, ship.key()).toWorld(ship.plateCentre()
                            .centreInModel()));
                    assertTrue(depth > ARENA.edgeWarning(), ship.name() + " spawns well inside: " + depth);
                }
            }
            assertTrue(rig.stage.turns() >= perSide, "side B's ships were turned by the engine's own command");
            assertEquals(0, rig.stage.padsStanding(), "no pad: the arena is in space, where nothing falls");
            rig.runtime.abort("the test");
            rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        }
    }

    // ------------------------------------------------------------------ bounds

    @Test
    void aShipThatLeavesTheArenaIsWarnedThenCountedOutUntilSheReturns() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1, 0);
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        ScenarioShip a = rig.runtime.run().orElseThrow().context().ship("Endeavour A1");
        ShipFrame start = frame(rig, a.key());
        BlockRegion volume = ARENA.volume();

        // Flown to within the edge warning, still inside: her crew are told, she stays loaded and in the fight.
        WorldPoint nearEdge = new WorldPoint(start.worldAnchor().x(), start.worldAnchor().y(),
                volume.max().z() + 1.0 - ARENA.edgeWarning() / 2.0);
        rig.harness.world.reposition(a.key(), nearEdge, start.rotation());
        rig.harness.step(null);
        assertTrue(told(rig, ALICE, "Endeavour A1 is within " + ARENA.edgeWarning() + " m of the arena's edge"),
                "her crew (Alice crews A1) are warned");
        assertFalse(told(rig, BOB, "Endeavour A1 is within"), "the other side is not told");
        assertTrue(alert(rig, a.key(), AlertLevel.CAUTION), "a CAUTION arena alert on her own consoles");
        assertEquals(dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE,
                rig.harness.world.directory().stateOf(a.key()).orElseThrow(), "she stays simulation-loaded");
        for (int i = 0; i < 40; i++) {
            WorldPoint drift = new WorldPoint(nearEdge.x(), nearEdge.y(), nearEdge.z() + i * 0.1);
            rig.harness.world.reposition(a.key(), drift, start.rotation());
            rig.harness.step(null);
            assertEquals(drift, frame(rig, a.key()).worldAnchor(), "her pose keeps updating near the edge");
        }
        assertEquals(MatchState.LIVE, rig.runtime.state());

        // Out of the volume: warned at once, counted out after 10 s, which opens her side's repair window.
        WorldPoint outside = new WorldPoint(nearEdge.x(), nearEdge.y(), volume.max().z() + 20.0);
        rig.harness.world.reposition(a.key(), outside, start.rotation());
        rig.harness.step(null);
        assertTrue(told(rig, ALICE, "Endeavour A1 has LEFT the arena"), "her crew are told she left");
        assertTrue(alert(rig, a.key(), AlertLevel.CRITICAL), "a CRITICAL arena alert");
        rig.harness.runUntil(null, MatchArena.OUT_OF_BOUNDS_TICKS + 5,
                () -> told(rig, BOB, "Endeavour A1 is OUT of the fight: outside the arena"));
        assertTrue(rig.runtime.status().stream().anyMatch(line -> line.contains("Side A repair window")),
                rig.runtime.status().toString());

        // Back inside before the window closes: back in the fight, and the match goes on.
        rig.harness.world.reposition(a.key(), start.worldAnchor(), start.rotation());
        rig.harness.step(null);
        assertTrue(told(rig, ALICE, "Endeavour A1 is back inside the arena"));
        rig.harness.step(null);
        assertFalse(rig.runtime.status().stream().anyMatch(line -> line.contains("Side A repair window")),
                "her return closes the window: " + rig.runtime.status());

        // Out again, and kept out past the 60 s window: side A loses.
        rig.harness.world.reposition(a.key(), outside, start.rotation());
        rig.until(MatchState.ENDED, MatchArena.OUT_OF_BOUNDS_TICKS + MatchDefinition.REPAIR_WINDOW_TICKS + 40);
        MatchResult result = rig.runtime.result().orElseThrow();
        assertEquals(MatchResult.Verdict.DEFEAT, result.verdict(MatchSide.A), result.describe());
        assertEquals(dev.voidcraft.model.combat.ShipCombatStatus.OPERATIONAL,
                rig.harness.combatStatus.status(a.key()), "her own ADR-0121 status is untouched");
        MatchRuntimeIntegrationTest.resetsCleanly(rig, rig.seats());
    }

    private static boolean alert(MatchRuntimeIntegrationTest.Rig rig, ShipKey ship, AlertLevel level) {
        return rig.harness.shipAlerts.view(ship, rig.harness.tick()).alerts().stream()
                .anyMatch(alert -> alert.kind() == ShipAlertKind.ARENA_BOUNDARY && alert.level() == level);
    }

    // ------------------------------------------------------------------ the reset

    @Test
    void delayedShipyardPurgeDoesNotCompeteWithTheNextMatch() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        rig.stage.purgeReady = false;
        start(rig, 1, 10);
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        rig.until(MatchState.ENDED, 10 * 20 + 5);
        rig.until(MatchState.IDLE, RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS + 5);
        assertEquals(2, rig.ledgerStore.load().orElseThrow().purges().size());
        assertTrue(rig.stage.purged.isEmpty());

        // The old claims become reclaimable during the next match's staging, as on a busy server.
        start(rig, 1, 10);
        rig.stage.purgeReady = true;
        rig.until(MatchState.COUNTDOWN, 6_000);
        assertTrue(rig.stage.purged.isEmpty(), "no synchronous storage purge during staging");
        rig.until(MatchState.LIVE, COUNTDOWN + 5);
        assertTrue(rig.stage.purged.isEmpty(), "no purge during countdown");
        rig.until(MatchState.ENDED, 10 * 20 + 5);
        assertTrue(rig.stage.purged.isEmpty(), "no purge during the live battle");
        rig.until(MatchState.IDLE, RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS + 5);
        for (int i = 0; i < 25; i++) {
            rig.harness.step(null);
        }
        assertEquals(4, rig.stage.purged.size(), "both matches' claims are reclaimed after play");
        assertTrue(rig.ledgerStore.load().isEmpty(), "no pending claims are lost or left behind");
        assertEquals(0, rig.runtime.faults());
    }

    @Test
    void tenConsecutiveMatchesEachLeaveACleanArena() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        Set<ShipKey> every = new LinkedHashSet<>();
        for (int n = 1; n <= 10; n++) {
            start(rig, n % 2 == 0 ? 2 : 1, 10);
            rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
            rig.runtime.run().orElseThrow().context().ships().forEach(ship -> every.add(ship.key()));
            // #336's crew, by stand-in: two seated NPCs tagged as the match will tag them.
            rig.stage.summonTagged(MatchRuntime.CREW_TAG, rig.runtime.crewTag());
            rig.stage.summonTagged(MatchRuntime.CREW_TAG, rig.runtime.crewTag());
            assertEquals(2, rig.stage.countTaggedEntities(MatchRuntime.CREW_TAG));
            rig.until(MatchState.ENDED, 10 * 20 + 5);
            assertEquals(MatchResult.Kind.DRAW, rig.runtime.result().orElseThrow().kind());
            rig.until(MatchState.IDLE, RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS + 5);
            // Each deleted ship's saved shipyard is purged within a second of her deletion (ADR-0124 D7).
            for (int i = 0; i < 25; i++) {
                rig.harness.step(null);
            }
            assertEquals(every.size(), rig.stage.purged.size(),
                    "match " + n + ": every deleted ship's shipyard purged");
            assertTrue(rig.runtime.lastProblems().isEmpty(), "match " + n + ": " + rig.runtime.lastProblems());
            assertEquals(0, rig.stage.liveShips(), "match " + n + ": ships");
            assertEquals(0, rig.stage.forcedChunks(), "match " + n + ": forced chunks");
            assertEquals(0, rig.stage.countTaggedEntities(MatchRuntime.CREW_TAG), "match " + n + ": crew entities");
            List<String> orphans = new ArrayList<>();
            HarnessShipRecords records = new HarnessShipRecords(rig.harness);
            for (ShipKey key : every) {
                records.recordsOf(key).forEach(store -> orphans.add(key + " " + store));
            }
            assertEquals(List.of(), orphans, "match " + n + ": per-ship records of ships that no longer exist");
            assertTrue(rig.ledgerStore.load().isEmpty(), "match " + n + ": the ledger is emptied by a clean reset");
            assertTrue(told(rig, ALICE, "the arena is clean"), "match " + n);
        }
        assertEquals(10 * 2 + 5 * 2, every.size(), "1 a side in odd matches, 2 a side in even");
        assertEquals(0, rig.runtime.faults());
    }

    @Test
    void theResetRetriesADeletionAndNamesAShipThatWillNotGo() {
        // One refusal, then the engine deletes her: the retry answers the first deletion's problem.
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1, 0);
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        ShipKey stuck = rig.runtime.run().orElseThrow().context().ship("Endeavour B1").key();
        rig.stage.refuseDeletion(stuck);
        rig.runtime.abort("the test");
        assertEquals(MatchState.RESETTING, rig.runtime.state());
        rig.stage.allowDeletion(stuck);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
        assertEquals(0, rig.stage.liveShips());

        // Never deleted: named after three tries, and left in the ledger for the next boot's sweep.
        start(rig, 1, 0);
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        ShipKey never = rig.runtime.run().orElseThrow().context().ship("Endeavour A1").key();
        rig.stage.refuseDeletion(never);
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS + 5);
        assertTrue(rig.runtime.lastProblems().stream().anyMatch(problem -> problem.startsWith(
                "MATCH_SHIP_UNDELETABLE: engine ship " + never.value())), rig.runtime.lastProblems().toString());
        assertTrue(rig.runtime.lastProblems().stream().anyMatch(problem -> problem.startsWith("ARENA_NOT_CLEAN")),
                "the clean-state check names her too: " + rig.runtime.lastProblems());
        assertTrue(rig.ledgerStore.load().orElseThrow().ships().containsKey(never.value()),
                "the ledger keeps her for the crash sweep");
        assertEquals(1, rig.stage.liveShips());

        // The next boot: the engine lets her go now, and the sweep removes her before any match.
        rig.stage.allowDeletion(never);
        MatchRuntimeIntegrationTest.Rig reboot = new MatchRuntimeIntegrationTest.Rig(rig.harness, rig.stage,
                MatchRuntime.STANDARD_STAGING, n -> MatchDefinition.alphaFleetBattle(n).withPacing(COUNTDOWN,
                        RESULTS), rig.ledgerStore, ARENA);
        sweep(reboot);
        assertEquals(0, rig.stage.liveShips());
        assertTrue(reboot.ledgerStore.load().isEmpty());
    }

    // ------------------------------------------------------------------ the crash sweep

    @Test
    void theCrashSweepRemovesWhatAServerKilledMidMatchLeft() {
        MatchRuntimeIntegrationTest.Rig dead = rig();
        start(dead, 2, 0);
        dead.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        List<ShipKey> keys = dead.runtime.run().orElseThrow().context().ships().stream().map(ScenarioShip::key)
                .toList();
        dead.stage.summonTagged(MatchRuntime.CREW_TAG, dead.runtime.crewTag());
        dead.stage.summonTagged(MatchRuntime.CREW_TAG, dead.runtime.crewTag());
        dead.stage.summonTagged("someone.elses.tag");
        int forced = dead.stage.forcedChunks();
        assertEquals(4, dead.stage.liveShips());
        assertTrue(forced > 0, "the match holds its ships' shipyards forced");
        MatchArenaLedger.Snapshot held = dead.ledgerStore.load().orElseThrow();
        assertEquals(4, held.ships().size(), "every ship is in the ledger before the crash");
        assertEquals(4, held.keys().size());
        assertEquals(forced, held.chunkCount(), "every forced chunk is in the ledger");

        // kill -9: nothing of the dead runtime's reset runs. The world (ships, forced chunks, entities) and the
        // ledger's file survive; a new runtime boots over them.
        MatchRuntimeIntegrationTest.Rig boot = new MatchRuntimeIntegrationTest.Rig(dead.harness, dead.stage,
                MatchRuntime.STANDARD_STAGING, n -> MatchDefinition.alphaFleetBattle(n).withPacing(COUNTDOWN,
                        RESULTS), dead.ledgerStore, ARENA);
        MatchRefusedException early = assertThrows(MatchRefusedException.class, () -> start(boot, 1, 0),
                "no match starts before the sweep is done");
        assertTrue(early.getMessage().contains("crash sweep"), early.getMessage());
        sweep(boot);
        assertEquals(0, boot.stage.liveShips(), "every match ship is deleted");
        assertEquals(0, boot.stage.forcedChunks(), "every chunk the match forced is released");
        assertEquals(0, boot.stage.countTaggedEntities(MatchRuntime.CREW_TAG), "every crew entity is removed");
        assertEquals(1, boot.stage.countTaggedEntities("someone.elses.tag"), "nobody else's entity is touched");
        HarnessShipRecords records = new HarnessShipRecords(boot.harness);
        for (ShipKey key : keys) {
            assertEquals(List.of(), records.recordsOf(key), key + "'s records");
        }
        for (int i = 0; i < 25; i++) {
            boot.harness.step(null);
        }
        assertEquals(4, boot.stage.purged.size(), "the dead match's four shipyards are purged too");
        assertTrue(boot.ledgerStore.load().isEmpty(), "the ledger is emptied once everything is gone");
        String summary = boot.runtime.status().stream().filter(line -> line.startsWith("Crash sweep:")).findFirst()
                .orElseThrow();
        assertTrue(summary.contains("match 1 was left by the last server") && summary.contains("deleted 4 ship(s)")
                && summary.contains("released " + forced + " forced chunk(s)") && summary.contains("removed 2 crew"),
                summary);

        // And the first match after it stages and resets like any other.
        start(boot, 1, 10);
        boot.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        boot.until(MatchState.IDLE, 10 * 20 + RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS + 10);
        assertTrue(boot.runtime.lastProblems().isEmpty(), boot.runtime.lastProblems().toString());
    }

    /** Steps a freshly booted runtime until its crash sweep has finished, and the arena has been checked. */
    private static void sweep(MatchRuntimeIntegrationTest.Rig boot) {
        for (int i = 0; i < 600 && boot.runtime.status().stream().anyMatch(line -> line.equals("Crash sweep: running"));
                i++) {
            boot.harness.step(null);
        }
        boot.harness.step(null);
        assertFalse(boot.runtime.status().contains("Crash sweep: running"), boot.runtime.status().toString());
    }

    @Test
    void whatTheSweepCouldNotRemoveSurvivesTheNextMatchAndItsResetRemovesIt() {
        MatchRuntimeIntegrationTest.Rig dead = rig();
        start(dead, 1, 0);
        dead.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        ShipKey stuck = dead.runtime.run().orElseThrow().context().ship("Endeavour B1").key();
        dead.stage.refuseDeletion(stuck);
        // Killed; on the next boot the engine still will not delete her.
        MatchRuntimeIntegrationTest.Rig boot = new MatchRuntimeIntegrationTest.Rig(dead.harness, dead.stage,
                MatchRuntime.STANDARD_STAGING, n -> MatchDefinition.alphaFleetBattle(n).withPacing(COUNTDOWN,
                        RESULTS), dead.ledgerStore, ARENA);
        sweep(boot);
        assertEquals(1, boot.stage.liveShips(), "the one the engine refused is still there");
        assertTrue(boot.runtime.status().stream().anyMatch(line -> line.contains("MATCH_SHIP_UNDELETABLE")),
                boot.runtime.status().toString());
        assertTrue(boot.ledgerStore.load().orElseThrow().ships().containsKey(stuck.value()),
                "the ledger keeps her");
        // A match started now writes her back with its own; it does not write over her.
        start(boot, 1, 10);
        assertTrue(boot.ledgerStore.load().orElseThrow().ships().containsKey(stuck.value()),
                "the next match's ledger still lists her");
        boot.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        boot.stage.allowDeletion(stuck);
        boot.until(MatchState.IDLE, 10 * 20 + RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS + 10);
        assertEquals(0, boot.stage.liveShips(), "that match's reset deleted her too");
        for (int i = 0; i < 25; i++) {
            boot.harness.step(null);
        }
        assertTrue(boot.ledgerStore.load().isEmpty(), boot.ledgerStore.load().toString());
        assertTrue(boot.runtime.lastProblems().isEmpty(), boot.runtime.lastProblems().toString());
    }

    @Test
    void theSweepFindsAMatchShipByNameWhenTheLedgerIsLost() {
        MatchRuntimeIntegrationTest.Rig dead = rig();
        start(dead, 1, 0);
        dead.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        assertEquals(2, dead.stage.liveShips());
        // The ledger is lost with the crash: only the engine's names say these were a match's.
        MatchArenaLedger.InMemory lost = new MatchArenaLedger.InMemory();
        MatchRuntimeIntegrationTest.Rig boot = new MatchRuntimeIntegrationTest.Rig(dead.harness, dead.stage,
                MatchRuntime.STANDARD_STAGING, n -> MatchDefinition.alphaFleetBattle(n), lost, ARENA);
        sweep(boot);
        assertEquals(0, boot.stage.liveShips(), "ships named voidcraft-match-* are deleted");
        assertTrue(boot.runtime.status().stream().anyMatch(line -> line.contains("deleted 2 ship(s)")),
                boot.runtime.status().toString());
    }

    // ------------------------------------------------------------------ the arena's one check

    @Test
    void anArenaThatCannotHoldAMatchIsRefusedByName() {
        // Space content inside the volume.
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        stage.reserve(BlockRegion.between(ARENA.centreCell().offset(-5, -5, -5), ARENA.centreCell().offset(5, 5, 5)),
                "voidcraft:first_rock");
        MatchRuntimeIntegrationTest.Rig refused = new MatchRuntimeIntegrationTest.Rig(harness, stage,
                MatchRuntime.STANDARD_STAGING, MatchDefinition::alphaFleetBattle, new MatchArenaLedger.InMemory(),
                ARENA);
        MatchRefusedException content = assertThrows(MatchRefusedException.class, () -> start(refused, 1, 0));
        assertTrue(content.getMessage().contains("ARENA_HOLDS_CONTENT: voidcraft:first_rock"), content.getMessage());
        assertTrue(refused.runtime.status().stream().anyMatch(line -> line.contains("REFUSED")),
                refused.runtime.status().toString());

        // A volume too small for two Strakes and their gap.
        MatchArena small = new MatchArena(FakeShipWorld.OVERWORLD, ARENA.centre(), 128, 64, 96, 160, 16, 200);
        MatchRuntimeIntegrationTest.Rig cramped = new MatchRuntimeIntegrationTest.Rig(new ScenarioHarness(), null,
                MatchRuntime.STANDARD_STAGING, MatchDefinition::alphaFleetBattle, new MatchArenaLedger.InMemory(),
                small);
        MatchRefusedException tight = assertThrows(MatchRefusedException.class, () -> start(cramped, 1, 0));
        assertTrue(tight.getMessage().contains("ARENA_TOO_SMALL"), tight.getMessage());

        // A volume past the build height.
        MatchArena high = MatchArena.at(FakeShipWorld.OVERWORLD, new WorldPoint(0.5, 250, 0.5));
        MatchRuntimeIntegrationTest.Rig roof = new MatchRuntimeIntegrationTest.Rig(new ScenarioHarness(), null,
                MatchRuntime.STANDARD_STAGING, MatchDefinition::alphaFleetBattle, new MatchArenaLedger.InMemory(),
                high);
        MatchRefusedException ceiling = assertThrows(MatchRefusedException.class, () -> start(roof, 1, 0));
        assertTrue(ceiling.getMessage().contains("ARENA_OUTSIDE_BUILD_HEIGHT"), ceiling.getMessage());
    }

    @Test
    void anOccupiedSpawnFailsTheMatchByName() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        BlockRegion spawn = dev.voidcraft.bootstrap.match.MatchSpawnLayout.of(ARENA,
                MatchDefinition.alphaFleetBattle(1)).get(1).footprint();
        rig.stage.occupy(spawn, "a parked ship");
        start(rig, 1, 0);
        rig.until(MatchState.IDLE, 400);
        assertTrue(rig.runtime.last().contains("ARENA_SPAWN_OCCUPIED: a parked ship"), rig.runtime.last());
        MatchRuntimeFaultTest.assertNothingLeft(rig);
    }
}

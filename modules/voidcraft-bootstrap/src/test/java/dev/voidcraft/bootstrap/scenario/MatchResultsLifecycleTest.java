package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.model.match.MatchResults;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class MatchResultsLifecycleTest {
    @Test
    void anArenaLossShowsEligibilityWithoutInventingDamageOrKillCredit() {
        var rig = new MatchRuntimeIntegrationTest.Rig();
        List<MatchResults> records = new ArrayList<>();
        rig.runtime.resultsSink(records::add, n -> List.of());
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 7_000);
        var red = rig.ship("Endeavour B1");
        var frame = rig.harness.world.frameOf(red);
        var volume = MatchRuntimeIntegrationTest.ARENA.volume();
        rig.harness.world.reposition(red, new dev.voidcraft.model.space.WorldPoint(frame.worldAnchor().x(),
                frame.worldAnchor().y(), volume.max().z() + 20), frame.rotation());
        rig.until(MatchState.ENDED, dev.voidcraft.bootstrap.match.MatchArena.OUT_OF_BOUNDS_TICKS
                + dev.voidcraft.bootstrap.match.MatchDefinition.REPAIR_WINDOW_TICKS + 40);
        MatchResults result = records.get(0);
        assertEquals("VICTORY", result.outcome());
        assertEquals(0, result.winner());
        assertEquals("OUT_OF_BOUNDS", result.ships().get(1).status());
        assertEquals(dev.voidcraft.model.combat.ShipCombatStatus.OPERATIONAL, rig.harness.combatStatus.status(red));
        assertTrue(result.sides().stream().allMatch(row -> row.totals().kills() == 0
                && row.totals().disables() == 0 && row.totals().hullDealt() == 0));
        var publicResult = rig.people.resultsReceived(MatchRuntimeIntegrationTest.ALICE).get(0);
        assertEquals("Opposing team stayed out of the fight", publicResult.cause());
        assertTrue(!publicResult.cause().contains("40000"), "arena coordinates are not disclosed");
    }

    @Test
    void realMatchDamageCommitsAttributeTwoHumansAndAiAndConserveEveryEnergyUnit() {
        var rig = new MatchRuntimeIntegrationTest.Rig();
        List<MatchResults> records = new ArrayList<>();
        rig.runtime.resultsSink(records::add, n -> List.of());
        rig.harness.damage.addOutcomeObserver(rig.runtime.ledger());
        List<dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome> commits = new ArrayList<>();
        rig.harness.damage.addOutcomeObserver(outcome -> {
            if (outcome.committed()) {
                commits.add(outcome);
            }
        });
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 7_000);
        var blue = rig.ship("Endeavour A1");
        var red = rig.ship("Endeavour B1");
        java.util.UUID npc = java.util.UUID.fromString("00000000-0000-0000-0000-000000319a11");
        var npcKey = dev.voidcraft.model.actor.ActorKeys.fromUuid(npc);
        rig.harness.sides.assignCrew(npcKey, blue);
        rig.runtime.ledger().registerActor(npcKey, java.util.Optional.empty(), "Helm — Lt. Vance (AI)", true, blue);
        MatchSidesIntegrationTest.blast(rig, red, MatchRuntimeIntegrationTest.ALICE, blue, 0);
        MatchSidesIntegrationTest.blast(rig, blue, MatchRuntimeIntegrationTest.BOB, red, 0);
        MatchSidesIntegrationTest.blast(rig, red, npc, blue, 1);
        assertEquals(3, commits.size(), "three hits committed through the production damage driver");
        rig.runtime.abort("conservation assertion");
        MatchResults result = records.get(0);
        long shield = commits.stream().mapToLong(outcome -> outcome.plan().orElseThrow().energy().shieldAbsorbed())
                .sum();
        long hull = commits.stream().mapToLong(outcome -> (long) outcome.plan().orElseThrow().energy().armorSpent()
                + outcome.plan().orElseThrow().energy().toughnessSpent()).sum();
        assertTrue(hull > 0, "the fixture must exercise real committed hull damage");
        assertEquals(hull, result.ships().stream().mapToLong(row -> row.totals().hullTaken()).sum());
        assertEquals(hull, result.ships().stream().mapToLong(row -> row.totals().hullDealt()).sum());
        assertEquals(hull, result.actors().stream().mapToLong(row -> row.totals().hullDealt()).sum());
        assertEquals(hull, result.actors().stream().mapToLong(row -> row.totals().hullTaken()).sum());
        assertEquals(hull, result.sides().stream().mapToLong(row -> row.totals().hullDealt()).sum());
        assertEquals(shield, result.sides().stream().mapToLong(row -> row.totals().shieldTaken()).sum());
        for (var actor : result.actors()) {
            var credited = commits.stream().filter(outcome -> outcome.queued().request().provenance().orElseThrow()
                    .actor().value() == actor.key()).toList();
            long own = credited.stream().mapToLong(outcome -> (long) outcome.plan().orElseThrow().energy().armorSpent()
                    + outcome.plan().orElseThrow().energy().toughnessSpent()).sum();
            assertEquals(own, actor.totals().hullDealt(), actor.name());
        }
        assertTrue(result.actors().stream().anyMatch(row -> row.ai() && row.name().contains("Lt. Vance")));
    }

    @Test
    void bothParticipantsReceiveOneFrozenResultAndResetUpdatesTheSameArchiveId() {
        var rig = new MatchRuntimeIntegrationTest.Rig();
        List<MatchResults> saved = new ArrayList<>();
        rig.runtime.resultsSink(saved::add, count -> List.of("history"));
        rig.start(OptionalInt.of(10));
        rig.until(MatchState.ENDED, 7_000);
        assertEquals(1, saved.size());
        assertEquals("DRAW", saved.get(0).outcome());
        assertEquals(2, saved.get(0).participants().size());
        assertEquals(1, rig.people.resultsReceived(MatchRuntimeIntegrationTest.ALICE).size());
        assertEquals(rig.people.resultsReceived(MatchRuntimeIntegrationTest.ALICE),
                rig.people.resultsReceived(MatchRuntimeIntegrationTest.BOB));
        assertEquals(200, saved.get(0).timings().liveTicks());
        rig.until(MatchState.IDLE, 1_000);
        assertEquals(2, saved.size(), "ended record, then final reset timing update");
        assertEquals(saved.get(0).matchId(), saved.get(1).matchId());
        assertEquals(saved.get(0).actors(), saved.get(1).actors(), "reset never rewrites combat totals");
        assertTrue(saved.get(1).timings().resetTicks() > 0);
        assertEquals(0, rig.runtime.ledger().actorCount());
        assertEquals(List.of("history"), rig.runtime.history(1));
        rig.start(OptionalInt.of(10));
        rig.runtime.abort("test");
        assertEquals("ABORTED", saved.get(2).outcome());
        assertTrue(!saved.get(0).matchId().equals(saved.get(2).matchId()), "IDs survive counter resets/restarts");
    }

    @Test
    void failedAndAbortedStagingAndShutdownEachProduceARecord() {
        var abort = new MatchRuntimeIntegrationTest.Rig();
        List<MatchResults> records = new ArrayList<>();
        abort.runtime.resultsSink(records::add, n -> List.of());
        abort.start(OptionalInt.empty());
        abort.runtime.abort("owner");
        assertEquals("ABORTED", records.get(0).outcome());
        assertTrue(records.get(0).cause().contains("owner"));
        var failure = new MatchRuntimeIntegrationTest.Rig((run, definition, arena, slots) -> List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "throw", "fail", r -> {
                    throw new IllegalStateException("required failure evidence");
                })), n -> dev.voidcraft.bootstrap.match.MatchDefinition.alphaFleetBattle(n));
        failure.runtime.resultsSink(records::add, n -> List.of());
        failure.start(OptionalInt.empty());
        failure.until(MatchState.IDLE, 40);
        assertTrue(records.stream().anyMatch(record -> record.outcome().equals("FAILED")
                && record.cause().contains("required failure evidence")));
        var shutdown = new MatchRuntimeIntegrationTest.Rig();
        shutdown.runtime.resultsSink(records::add, n -> List.of());
        shutdown.start(OptionalInt.empty());
        shutdown.runtime.shutdown();
        assertTrue(records.stream().anyMatch(record -> record.cause().contains("server stopped")));
    }

    @Test
    void shutdownKeepsTheTimeAlreadySpentResetting() {
        var rig = new MatchRuntimeIntegrationTest.Rig();
        List<MatchResults> records = new ArrayList<>();
        rig.runtime.resultsSink(records::add, n -> List.of());
        rig.start(OptionalInt.of(10));
        rig.until(MatchState.RESETTING, 7_000);
        long resetStarted = rig.runtime.stateSince().orElseThrow();
        // Advance the authoritative clock before the runtime next drains its pending reset.
        rig.harness.match = null;
        for (int i = 0; i < 7; i++) {
            rig.harness.step(null);
        }
        assertEquals(MatchState.RESETTING, rig.runtime.state());
        rig.runtime.shutdown();
        assertEquals(MatchState.IDLE, rig.runtime.state());
        long elapsed = rig.harness.systems.now().tick() - resetStarted;
        assertTrue(elapsed >= 7);
        assertEquals(elapsed, records.get(records.size() - 1).timings().resetTicks());
    }
}

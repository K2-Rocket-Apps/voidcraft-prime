package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchResult;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchSide;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.bootstrap.match.ServerTickCost;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Issue #313's in-process proof: the match runtime, composed with no developer flag, takes a match from an
 * operator's start through staging, countdown and a live fight that ends by itself, holds the result, resets with
 * nothing left behind, and runs the next match in the same process. Three matches: a VICTORY by the repair window,
 * a VICTORY by destruction (the other side's DEFEAT), and a time-limit DRAW.
 */
class MatchRuntimeIntegrationTest {

    static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-0000000313a1");
    static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-0000000313b0");
    /** Issue #315: the fixed arena, high above the fake's flat ground, where nothing falls. */
    static final MatchArena ARENA = MatchArena.at(FakeShipWorld.OVERWORLD,
            new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 60, 0.5));
    /** Short countdown and results hold, so a test spends its ticks on the fight. */
    static final int COUNTDOWN = 40;
    static final int RESULTS = 40;

    /** A runtime over a fresh harness, with two participants connected in survival. */
    static final class Rig {
        final ScenarioHarness harness;
        final FakeScenarioStage stage;
        final dev.voidcraft.bootstrap.match.MatchArenaLedger.Store ledgerStore;
        final FakeMatchParticipants people = new FakeMatchParticipants();
        final MatchRuntime runtime;
        long worstStagingTickNanos;
        /** Every crew seat any match has opened, seen tick by tick: the setup engineers' among them. */
        final java.util.Set<CrewSeat> seen = new java.util.LinkedHashSet<>();

        Rig() {
            this(MatchRuntime.STANDARD_STAGING, n -> MatchDefinition.alphaFleetBattle(n).withPacing(COUNTDOWN,
                    RESULTS));
        }

        Rig(MatchRuntime.Staging staging, java.util.function.IntFunction<MatchDefinition> definitions) {
            this(staging, definitions, new dev.voidcraft.bootstrap.match.MatchArenaLedger.InMemory(), ARENA);
        }

        /**
         * A runtime over a ledger store a test keeps, so a second rig built over the same store and stage is the
         * server after a crash.
         */
        Rig(MatchRuntime.Staging staging, java.util.function.IntFunction<MatchDefinition> definitions,
                dev.voidcraft.bootstrap.match.MatchArenaLedger.Store store, MatchArena arena) {
            this(new ScenarioHarness(), null, staging, definitions, store, arena);
        }

        Rig(ScenarioHarness harness, FakeScenarioStage stage, MatchRuntime.Staging staging,
                java.util.function.IntFunction<MatchDefinition> definitions,
                dev.voidcraft.bootstrap.match.MatchArenaLedger.Store store, MatchArena arena) {
            this(harness, stage, staging, definitions, store, arena, harness.systems);
        }

        /** A runtime whose scenarios see the harness through {@code systems}, so a test can watch what they do. */
        Rig(ScenarioHarness harness, FakeScenarioStage stage, MatchRuntime.Staging staging,
                java.util.function.IntFunction<MatchDefinition> definitions,
                dev.voidcraft.bootstrap.match.MatchArenaLedger.Store store, MatchArena arena,
                ScenarioSystems systems) {
            this.harness = harness;
            this.stage = stage == null ? new FakeScenarioStage(harness.world) : stage;
            this.ledgerStore = store;
            runtime = new MatchRuntime(systems, this.stage, people, arena, staging, definitions,
                    new dev.voidcraft.bootstrap.match.MatchArenaLedger(store), new HarnessShipRecords(harness));
            harness.match = runtime;
            people.join(ALICE, "survival");
            people.join(BOB, "survival");
            // The crash sweep and the arena's one check run on the first idle ticks.
            for (int i = 0; i < 3; i++) {
                harness.step(null);
            }
        }

        List<String> start(OptionalInt seconds) {
            return runtime.start(List.of(ALICE, BOB), OptionalInt.of(1), seconds, "the console");
        }

        /** Steps until the runtime reaches a state, timing every staging tick; fails if it never does. */
        void until(MatchState state, int ticks) {
            for (int i = 0; i < ticks && runtime.state() != state; i++) {
                boolean staging = runtime.state() == MatchState.STAGING;
                long began = System.nanoTime();
                harness.step(null);
                runtime.run().ifPresent(run -> seen.addAll(run.context().crew().seats()));
                if (staging) {
                    worstStagingTickNanos = Math.max(worstStagingTickNanos, System.nanoTime() - began);
                }
            }
            assertEquals(state, runtime.state(), runtime.status() + "\n" + String.join("\n", people.told(ALICE)));
        }

        ShipKey ship(String name) {
            return runtime.run().orElseThrow().context().ship(name).key();
        }

        /** @return every seat seen so far: each must be closed once the match is reset */
        List<CrewSeat> seats() {
            runtime.run().ifPresent(run -> seen.addAll(run.context().crew().seats()));
            return new ArrayList<>(seen);
        }
    }

    @Test
    void archivedTickPercentilesExcludeStagingAndReset() {
        Rig rig = new Rig();
        List<dev.voidcraft.model.match.MatchResults> records = new ArrayList<>();
        rig.runtime.resultsSink(records::add, count -> List.of());
        rig.start(OptionalInt.empty());
        rig.runtime.recordWholeTick(new ServerTickCost(1000, 0, 0));
        rig.until(MatchState.LIVE, 6_000);

        for (long nanos = 1; nanos <= 100; nanos++) {
            rig.runtime.recordWholeTick(new ServerTickCost(nanos, 0, 0));
        }
        rig.runtime.abort("operator");
        rig.runtime.recordWholeTick(new ServerTickCost(2000, 0, 0));
        rig.until(MatchState.IDLE, 600);

        assertEquals(2, records.size(), "ended result and final archive");
        var archived = records.get(1);
        assertEquals("ABORTED", archived.outcome());
        assertEquals(new dev.voidcraft.model.match.MatchResults.TickStats(100, 50, 95, 99, 100), archived.ticks());
    }

    @Test
    void anOperatorRunsThreeMatchesThatEachEndAndResetByThemselves() {
        assertFalse(Boolean.getBoolean("voidcraft.devCommands"), "the runtime is proven without the dev flag");
        Rig rig = new Rig();
        assertEquals(MatchState.IDLE, rig.runtime.state());

        // ---- match 1: side B is mission-killed and not repaired inside the 60 s window: VICTORY for side A.
        List<String> started = rig.start(OptionalInt.empty());
        assertTrue(started.get(0).startsWith("Match 1 (FLEET BATTLE) is STAGING"), started.toString());
        MatchRefusedException second = assertThrows(MatchRefusedException.class, () -> rig.start(OptionalInt.empty()));
        assertTrue(second.getMessage().contains("one match per server"), second.getMessage());
        assertEquals("adventure", rig.people.modeOf(ALICE), "a participant is in Adventure for the match");
        assertEquals("adventure", rig.people.modeOf(BOB));
        rig.until(MatchState.COUNTDOWN, 6_000);
        assertEquals(2, rig.runtime.run().orElseThrow().context().ships().size());
        assertEquals(MatchSide.A, rig.runtime.sideOf("Endeavour A1").orElseThrow());
        assertEquals(MatchSide.B, rig.runtime.sideOf("Endeavour B1").orElseThrow());
        rig.until(MatchState.LIVE, COUNTDOWN + 5);
        List<CrewSeat> seats = rig.seats();
        assertTrue(rig.worstStagingTickNanos < 1_000_000_000L,
                "every staging tick under 1,000 ms: worst " + rig.worstStagingTickNanos / 1e6 + " ms");
        System.out.printf("Issue #313 staging, two Endeavours in-process: worst tick %.1f ms%n",
                rig.worstStagingTickNanos / 1e6);

        ShipKey red = rig.ship("Endeavour B1");
        armament(rig, red).forEach(record -> destroy(rig, record));
        rig.harness.runUntil(null, 60, () -> told(rig, ALICE, "Endeavour B1 is OUT of the fight"));
        assertEquals(ShipCombatStatus.MISSION_KILLED, rig.harness.combatStatus.status(red));
        assertTrue(told(rig, BOB, "Endeavour B1 is OUT of the fight: MISSION_KILLED"),
                "every participant hears it, not only the operator");
        assertEquals(MatchState.LIVE, rig.runtime.state(), "out of the fight opens a repair window; it is not over");
        rig.until(MatchState.ENDED, MatchDefinition.REPAIR_WINDOW_TICKS + 40);
        MatchResult first = rig.runtime.result().orElseThrow();
        assertEquals(MatchResult.Kind.VICTORY, first.kind(), first.describe());
        assertEquals(MatchResult.Verdict.VICTORY, first.verdict(MatchSide.A));
        assertEquals(MatchResult.Verdict.DEFEAT, first.verdict(MatchSide.B));
        assertTrue(first.cause().contains("no ship of Side B was operational for 60 s"), first.cause());
        assertTrue(told(rig, ALICE, "ENDED: VICTORY for Side A"));
        resetsCleanly(rig, seats);

        // ---- match 2, same process: side A's Endeavour loses every generator, DESTROYED at once: side A's DEFEAT.
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        seats = rig.seats();
        ShipKey blue = rig.ship("Endeavour A1");
        for (ComponentRecord record : rig.harness.registry.recordsOf(blue)) {
            if (record.typeId().equals(PowerTypes.GENERATOR)) {
                destroy(rig, record);
            }
        }
        rig.until(MatchState.ENDED, 100);
        MatchResult secondResult = rig.runtime.result().orElseThrow();
        assertEquals(ShipCombatStatus.DESTROYED, rig.harness.combatStatus.status(blue));
        assertEquals(MatchResult.Verdict.DEFEAT, secondResult.verdict(MatchSide.A), secondResult.describe());
        assertEquals(MatchResult.Verdict.VICTORY, secondResult.verdict(MatchSide.B));
        assertTrue(secondResult.cause().contains("every ship of Side A is DESTROYED"), secondResult.cause());
        resetsCleanly(rig, seats);

        // ---- match 3: nobody is put out of the fight, and the 10 s time limit falls: a DRAW.
        rig.start(OptionalInt.of(10));
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        seats = rig.seats();
        rig.until(MatchState.ENDED, 10 * 20 + 5);
        MatchResult third = rig.runtime.result().orElseThrow();
        assertEquals(MatchResult.Kind.DRAW, third.kind(), third.describe());
        assertTrue(third.cause().contains("10 s time limit"), third.cause());
        assertEquals(MatchResult.Verdict.DRAW, third.verdict(MatchSide.A));
        resetsCleanly(rig, seats);

        for (UUID person : List.of(ALICE, BOB)) {
            assertFalse(rig.people.modeHistory(person).contains("creative"),
                    "no participant is ever put in Creative: " + rig.people.modeHistory(person));
            assertEquals("survival", rig.people.modeOf(person), "each is given their own mode back");
        }
        assertEquals(0, rig.runtime.faults());
    }

    /** Issue #664: staging, the countdown and the reset each start the match's ships over as recovery. */
    @Test
    void theCountdownAndTheResetStartEveryMatchShipOverAsRecovery() {
        dev.voidcraft.domain.collision.ContactEpisodeBook book =
                new dev.voidcraft.domain.collision.ContactEpisodeBook(1, java.util.Set.of());
        Rig rig = new Rig();
        java.util.function.LongSupplier now = () -> rig.harness.systems.now().tick();
        dev.voidcraft.bootstrap.collision.SoftContactGrants.install(() -> java.util.Optional.of(book), now);
        try {
            var grants = book.authorizations();
            rig.start(OptionalInt.of(10));
            rig.until(MatchState.COUNTDOWN, 6_000);
            long countdown = now.getAsLong();
            List<ShipKey> ships = List.of(rig.ship("Endeavour A1"), rig.ship("Endeavour B1"));
            for (ShipKey ship : ships) {
                var held = grants.grantsOf(ship, countdown).stream().filter(grant -> grant.cause()
                        == dev.voidcraft.model.collision.ContactAuthorization.Cause.MATCH_STAGING).toList();
                assertEquals(1, held.size(), "one staging grant: " + held);
                assertTrue(held.get(0).grantedTick() >= countdown - 1,
                        "the countdown granted it afresh: " + held + " at " + countdown);
                assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.RECOVERY,
                        grants.classify(ship, java.util.Optional.empty(), 3.0, countdown).kind());
                assertEquals(dev.voidcraft.model.collision.ContactAuthorization.Kind.IMPACT,
                        grants.classify(ship, java.util.Optional.empty(), 40.0, countdown).kind(),
                        "a 40 m/s crash during the countdown is still a crash");
            }
            List<CrewSeat> seats = rig.seats();
            rig.until(MatchState.ENDED, COUNTDOWN + 10 * 20 + 10);
            long beforeReset = now.getAsLong();
            resetsCleanly(rig, seats);
            for (ShipKey ship : ships) {
                assertTrue(grants.grantsOf(ship, now.getAsLong()).stream().anyMatch(grant -> grant.cause()
                        == dev.voidcraft.model.collision.ContactAuthorization.Cause.MATCH_STAGING
                        && grant.grantedTick() > beforeReset), "the reset ended her episodes and granted afresh");
            }
        } finally {
            dev.voidcraft.bootstrap.collision.SoftContactGrants.install(java.util.Optional::empty, () -> 0);
        }
    }

    /** ADR-0120 D4 rule 6: a match nobody is connected to for 60 s is abandoned and reset, with no winner. */
    @Test
    void aMatchNobodyIsConnectedToIsAbandoned() {
        Rig rig = new Rig();
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        List<CrewSeat> seats = rig.seats();
        rig.people.leave(ALICE);
        rig.people.leave(BOB);
        rig.until(MatchState.ENDED, MatchDefinition.ABANDON_TICKS + 5);
        assertEquals(MatchResult.Kind.ABANDONED, rig.runtime.result().orElseThrow().kind());
        rig.until(MatchState.IDLE, RESULTS + MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig, seats);
        assertTrue(rig.runtime.last().contains("ABANDONED"), rig.runtime.last());
    }

    /**
     * ADR-0120 D8 for every participant: one who starts in Creative is put in Adventure and gets Creative back; one
     * offline at the start is held as soon as they connect; and none is ever put in Creative.
     */
    @Test
    void everyParticipantIsHeldInAdventureWhenEverTheyConnect() {
        UUID carol = UUID.fromString("00000000-0000-0000-0000-0000000313c0");
        Rig rig = new Rig();
        rig.people.leave(BOB);
        rig.people.join(carol, "creative");
        rig.runtime.start(List.of(ALICE, BOB, carol), OptionalInt.of(1), OptionalInt.empty(), "the console");
        assertEquals("adventure", rig.people.modeOf(carol), "Creative is never kept for a match");
        assertEquals("survival", rig.people.modeOf(BOB), "offline at the start: not touched yet");
        rig.until(MatchState.COUNTDOWN, 6_000);
        rig.people.join(BOB, "survival");
        rig.harness.step(null);
        assertEquals("adventure", rig.people.modeOf(BOB), "held the tick they connect");
        rig.until(MatchState.LIVE, COUNTDOWN + 5);
        assertTrue(told(rig, BOB, "] LIVE:"), "a late joiner hears what follows: "
                + String.join("\n", rig.people.told(BOB)));
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertEquals("creative", rig.people.modeOf(carol), "her own mode back");
        assertEquals("survival", rig.people.modeOf(BOB));
        for (UUID person : List.of(ALICE, BOB)) {
            assertFalse(rig.people.modeHistory(person).contains("creative"), rig.people.modeHistory(person).toString());
        }
        // Creative only as her own mode, before the match and given back after it; never set by the match.
        assertEquals(List.of("creative", "adventure", "creative"), rig.people.modeHistory(carol));
    }

    /** ADR-0120 D7: a match and a developer battlefield never stand side by side. */
    @Test
    void aMatchAndADeveloperRunExcludeEachOther() {
        Rig rig = new Rig();
        ScenarioManager scenarios = new ScenarioManager(new ScenarioRegistry().register(new DogfightScenario()),
                rig.harness.systems, rig.stage);
        scenarios.exclusiveWith(rig.runtime::holding);
        rig.runtime.exclusiveWith(scenarios::holding);
        rig.start(OptionalInt.empty());
        ScenarioException refused = assertThrows(ScenarioException.class, () -> scenarios.start("dogfight",
                new ScenarioStartRequest(FakeShipWorld.OVERWORLD, ARENA.centre(), 0f, java.util.Optional.empty())));
        assertTrue(refused.getMessage().contains("match 1 is STAGING"), refused.getMessage());
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        scenarios.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD, ARENA.centre(), 0f,
                java.util.Optional.empty()));
        MatchRefusedException blocked = assertThrows(MatchRefusedException.class,
                () -> rig.start(OptionalInt.empty()));
        assertTrue(blocked.getMessage().contains("scenario dogfight"), blocked.getMessage());
        scenarios.stop();
    }

    /** Waits out the results hold and the reset, then checks the world holds nothing of the match. */
    static void resetsCleanly(Rig rig, List<CrewSeat> seats) {
        rig.until(MatchState.RESETTING, RESULTS + 5);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
        assertNothingLeft(rig, seats);
        assertTrue(told(rig, ALICE, "Reset complete"), String.join("\n", rig.people.told(ALICE)));
    }

    /**
     * Nothing of a match is left: no ship, force-load, pad, crew, claim, watch or held game mode, no observer moved
     * or guarded, and every seat any of its crews opened (its setup engineers') is closed.
     */
    static void assertNothingLeft(Rig rig, List<CrewSeat> seats) {
        MatchRuntimeFaultTest.assertNothingLeft(rig);
        assertEquals(0, rig.stage.worldBlocks(), "pad blocks");
        for (UUID person : List.of(ALICE, BOB)) {
            assertFalse(rig.stage.observerMoved(person), "nobody's camera was moved");
            assertFalse(rig.stage.observerGuarded(person), "no single-player arena guard");
        }
        assertFalse(seats.isEmpty(), "the setup engineers' seats were seen");
        for (CrewSeat seat : seats) {
            assertFalse(rig.harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }

    static List<ComponentRecord> armament(Rig rig, ShipKey ship) {
        List<ComponentRecord> armament = new ArrayList<>(rig.harness.registry.byCapability(ship,
                WeaponTypes.WEAPON_MOUNT));
        armament.addAll(rig.harness.registry.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY));
        assertFalse(armament.isEmpty());
        return armament;
    }

    /** One component destroyed in committed state, as a damage commit leaves it. */
    static void destroy(Rig rig, ComponentRecord record) {
        ComponentRecord live = rig.harness.registry.get(record.key(), record.ship()).orElseThrow();
        rig.harness.registry.update(live.key(), live.ship(), live.revision(),
                new ComponentHealth(0, live.health().maximum()), ComponentOperatingState.DESTROYED, live.extension(),
                ComponentCause.DAMAGE, rig.harness.tick()).orElseThrow();
    }

    static boolean told(Rig rig, UUID person, String fragment) {
        return rig.people.told(person).stream().anyMatch(line -> line.contains(fragment));
    }
}

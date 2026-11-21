package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchArenaLedger;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchHull;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchSide;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileDudEvent;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * Issue #494's controlled comparison. Equal production ENGAGE ALL crews, full initial resources,
 * both arena sides. The winner is observed, never forced by a block-count assertion. This is an
 * stationary frontal weapons trial, with a 60 m clear gap so both 128 m bow beams can reach.
 * Physics is held throughout; targeting, weapons, power, shields, point defense and damage run
 * unchanged. This is not a flight duel or a real-engine balance benchmark.
 */
class StrakeCombatComparisonTest {
    @Test
    void bothHullPairingsFightThroughTheProductionMatchAndCrewSystems() {
        for (boolean swap : List.of(false, true)) {
            compare(swap);
        }
    }

    private static void compare(boolean swap) {
        ScenarioHarness harness = new ScenarioHarness();
        harness.blockMass = ScenarioHarness.ENGINE_MASSES;
        harness.blockInertia = true;
        harness.world.integratePublishedWrenches(false);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        MatchRuntime.Staging staging = (run, definition, arena, slots) -> {
            var steps = new ArrayList<>(MatchRuntime.STANDARD_STAGING.steps(run, definition, arena, slots));
            steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "comparison-ready", "full initial resources",
                    2_400, StrakeCombatComparisonTest::ready, waiting -> "ships have not fully charged"));
            return steps;
        };
        var rig = new MatchRuntimeIntegrationTest.Rig(harness, stage, staging, ignored -> new MatchDefinition(
                "strake-comparison", "STRAKE COMPARISON", Map.of(
                        MatchSide.A, List.of(swap ? MatchHull.ENDEAVOUR : MatchHull.STRAKE),
                        MatchSide.B, List.of(swap ? MatchHull.STRAKE : MatchHull.ENDEAVOUR)),
                MatchDefinition.OutcomeRule.LAST_SIDE_OPERATIONAL, 40, 2_400, 200, 40, 1_200, 6_000, 200),
                new MatchArenaLedger.InMemory(), new MatchArena(MatchRuntimeIntegrationTest.ARENA.dimension(),
                        MatchRuntimeIntegrationTest.ARENA.centre(), 256, 128, 256, 60, 32, 200));
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_040);
        var context = rig.runtime.run().orElseThrow().context();
        var ships = List.copyOf(context.ships());
        assertEquals(2, ships.size());
        var read = new ScenarioReadouts(context.systems());
        var shots = new ArrayList<WeaponShotObserver.Shot>();
        var impacts = new ArrayList<ProjectileImpactEvent>();
        var duds = new ArrayList<ProjectileDudEvent>();
        harness.weapons.addShotObserver(shots::add);
        harness.projectiles.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }

            @Override
            public void onDud(ProjectileDudEvent event) {
                duds.add(event);
            }
        });
        for (ScenarioShip ship : ships) {
            // 10,782 and 2,410 until the Lumen computer fit-out gave each a computer core and a Computer Station, and
            // one block more each since ADR-0147 fitted the Automation Console. ADR-0148's emitters and cloaking
            // devices replace plating on the Strake; on the Endeavour her two keel emitters are new blocks and her
            // cloaking device replaces a deck plate. Each has one block more for her Defense Console. Issue #716's
            // dorsal flak cannon is one block more on the Endeavour; its feed replaces spine plate.
            assertEquals(ship.name().contains("Strake") ? 10_791 : 2_422,
                    harness.world.placedBlocks(ship.key()).size(), "the complete initial hull");
            for (var component : harness.registry.recordsOf(ship.key())) {
                assertEquals(component.health().maximum(), component.health().current(),
                        "every component starts intact: " + component.key());
            }
            context.systems().damage().watch(ship.key());
            System.out.printf("COMPARISON initial swap=%s ship=%s blocks=%d rounds=%d shields=%s%n", swap,
                    ship.name(), harness.world.placedBlocks(ship.key()).size(), read.roundsLoaded(ship.key()),
                    read.shieldSummary(ship.key()));
        }
        // Identical automated crews, same initial charge and fixed facing/range. No manual
        // targeting, synthetic hits, resource grants or predetermined winner.
        for (int i = 0; i < ships.size(); i++) {
            assertTrue(harness.engageAll.order(harness.world.handleOf(ships.get(i).key()), true,
                    EngagementRules.WEAPONS_FREE, new ActorKey(49_400L + i), harness.tick()));
        }
        rig.until(MatchState.ENDED, 2_405);
        for (ScenarioShip ship : ships) {
            ShipKey key = ship.key();
            long fired = shots.stream().filter(shot -> shot.source().equals(key)).count();
            long hits = shots.stream().filter(shot -> shot.source().equals(key)
                    && (shot.end() == WeaponShotObserver.End.FOREIGN_FIELD
                    || shot.end() == WeaponShotObserver.End.FOREIGN_HULL)
                    && shot.submitted().filter(answer -> answer.isAvailable()).isPresent()).count();
            System.out.printf("COMPARISON final swap=%s ship=%s shots=%d hits=%d blocks=%d rounds=%d"
                    + " shieldHits=%d damagePlans=%d status=%s automation=%s%n", swap, ship.name(), fired, hits,
                    harness.world.placedBlocks(key).size(), read.roundsLoaded(key), read.shieldTally(key).hits(),
                    read.damage(key).plans(), harness.combatStatus.status(key),
                    harness.engageAll.inspect(key, harness.tick()));
            assertTrue(fired > 0 && hits > 0, "both crews must acquire, fire and land real hits: " + ship.name());
            assertTrue(read.shieldTally(key).hits() > 0 || read.damage(key).plans() > 0,
                    "each target commits shield or hull consequences, not merely a geometric intersection");
        }
        System.out.printf("COMPARISON outcome swap=%s result=%s torpedoImpacts=%d duds=%d%n", swap,
                rig.runtime.result().orElseThrow().describe(), impacts.size(), duds.size());
        assertEquals(0, rig.runtime.faults());
    }

    private static boolean ready(ScenarioRun run) {
        var read = new ScenarioReadouts(run.context().systems());
        if (run.context().ships().size() != 2) {
            return false;
        }
        for (ScenarioShip ship : run.context().ships()) {
            for (ShieldRegion face : ShieldRegion.values()) {
                var state = read.region(ship.key(), face);
                if (state.isEmpty() || state.get().capacity() <= 0 || state.get().charge() < state.get().capacity()) {
                    return false;
                }
            }
            for (var record : run.context().systems().registry().recordsOf(ship.key())) {
                var extension = record.extension().orElse(null);
                if (extension instanceof WeaponExtension weapon
                        && (!read.weaponReady(ship.key(), record.key()) || weapon.state().capacitorCharge()
                        < WeaponTuning.forKind(weapon.kind(), record.grade()).capacitorCapacity())) {
                    return false;
                }
                if (extension instanceof MagazineExtension magazine && magazine.state().roundsLoaded()
                        != MagazineTuning.forKind(magazine.loadedKind(), record.grade()).capacity()) {
                    return false;
                }
                if (extension instanceof LauncherExtension && !read.launcherReady(ship.key(), record.key())) {
                    return false;
                }
            }
        }
        return true;
    }
}

package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Lifecycle correctness for the production wiring: unload, reload, restart, reconciliation, and
 * retirement all re-derive topology from authored blocks, and only the durable breach cells
 * survive.
 */
class CompartmentLifecycleTest {

    private static final ShipKey SHIP = new ShipKey(280L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static AtmosphereScenario sealedHull() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        return scenario;
    }

    private static ShipLifecycleTransition transition(
            ShipHandle before, ShipLifecycleState from, ShipLifecycleState to,
            LifecycleReason reason, AtmosphereScenario scenario) {
        ShipHandle after = new ShipHandle(before.ship(), before.epoch().next());
        return new ShipLifecycleTransition(
                before, after, from, to, reason, scenario.world.tick());
    }

    /** Drives ACTIVE -> QUIESCING -> SUSPENDED -> DISCOVERED -> ACTIVE on the scenario. */
    private static void unloadAndReload(AtmosphereScenario scenario) {
        ShipHandle handle = scenario.handle;
        ShipLifecycleTransition quiescing = transition(
                handle, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, scenario);
        scenario.world.publish(quiescing);
        ShipLifecycleTransition suspended = transition(
                quiescing.after(), ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                LifecycleReason.PERSISTENCE_ACKNOWLEDGED, scenario);
        scenario.world.publish(suspended);
        ShipLifecycleTransition discovered = transition(
                suspended.after(), ShipLifecycleState.SUSPENDED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, scenario);
        scenario.world.publish(discovered);
        ShipLifecycleTransition active = transition(
                discovered.after(), ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, scenario);
        scenario.world.publish(active);
        scenario.handle = active.after();
    }

    @Test
    @DisplayName("reload rebuilds an identical partition from authored blocks alone")
    void reloadReconstructsTopology() {
        AtmosphereScenario scenario = sealedHull();
        CompartmentPublishedView before = scenario.settle();
        CompartmentChecksum fingerprint = scenario.scheduler.checksum(SHIP).orElseThrow();

        unloadAndReload(scenario);
        CompartmentPublishedView after = scenario.settle();

        assertEquals(fingerprint, scenario.scheduler.checksum(SHIP).orElseThrow());
        assertEquals(before.compartments().size(), after.compartments().size());
        assertEquals(
                before.compartments().values().iterator().next().volumeCells(),
                after.compartments().values().iterator().next().volumeCells());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a breach survives reload because it is the one durable thing")
    void breachesSurviveReload() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        BlockCell hole = new BlockCell(0, 2, 2);
        blowHole(scenario, hole);
        assertTrue(scenario.settle().compartments().values().iterator().next().breached());
        List<BlockCell> durable = scenario.system.breachCells(SHIP);
        assertEquals(List.of(hole), durable);

        unloadAndReload(scenario);
        // Persistence hands the same cells back before the rebuild classifies them.
        scenario.system.installBreaches(SHIP, durable);
        CompartmentPublishedView reloaded = scenario.settle();

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(hole));
        assertEquals(1, reloaded.compartments().size());
        assertTrue(reloaded.compartments().values().iterator().next().breached());
        assertEquals(List.of(hole), scenario.system.breachCells(SHIP));
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a breach repaired while unloaded is dropped rather than punched back in")
    void repairedBreachesAreDroppedOnReload() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        BlockCell hole = new BlockCell(0, 2, 2);
        blowHole(scenario, hole);
        scenario.settle();
        List<BlockCell> durable = scenario.system.breachCells(SHIP);

        unloadAndReload(scenario);
        // The hull was rebuilt while the ship was unloaded.
        scenario.world.place(SHIP, hole, AtmosphereTypes.HULL_PLATING);
        scenario.system.installBreaches(SHIP, durable);
        CompartmentPublishedView reloaded = scenario.settle();

        assertEquals(
                CellSubstance.SOLID,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(hole));
        assertFalse(reloaded.compartments().values().iterator().next().breached());
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("reconciliation makes the view unsolvable and publication resumes after it")
    void reconcilingBlocksPublication() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();

        ShipLifecycleTransition reconciling = transition(
                scenario.handle, ShipLifecycleState.ACTIVE, ShipLifecycleState.RECONCILING,
                LifecycleReason.IDENTITY_CHANGE_HINT, scenario);
        scenario.world.publish(reconciling);
        scenario.handle = reconciling.after();
        scenario.world.advanceTick();
        scenario.system.applyStructureEvents(scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
        scenario.system.pumpTopology();

        assertFalse(scenario.system.published(SHIP).orElseThrow().ownershipValid());

        ShipLifecycleTransition active = transition(
                scenario.handle, ShipLifecycleState.RECONCILING, ShipLifecycleState.ACTIVE,
                LifecycleReason.STRUCTURE_LOCATED, scenario);
        scenario.world.publish(active);
        scenario.handle = active.after();
        CompartmentPublishedView resumed = scenario.settle();

        assertTrue(resumed.ownershipValid());
        assertEquals(1, resumed.compartments().size());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("retirement releases the mirror, the breaches, and the scheduler slot")
    void retirementReleasesEverything() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        blowHole(scenario, new BlockCell(0, 2, 2));
        scenario.settle();
        assertFalse(scenario.system.breachCells(SHIP).isEmpty());

        ShipLifecycleTransition retired = transition(
                scenario.handle, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.FATAL_ERROR, scenario);
        scenario.world.publish(retired);

        assertTrue(scenario.system.published(SHIP).isEmpty());
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        assertTrue(scenario.system.trackedShips().isEmpty());
        assertEquals(0, scenario.scheduler.shipCount());
    }

    @Test
    @DisplayName("an edit that lands while the ship is unloading is not applied to a dead mirror")
    void editsAfterUnloadAreIgnored() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        ShipHandle stale = scenario.handle;

        ShipLifecycleTransition quiescing = transition(
                scenario.handle, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, scenario);
        scenario.world.publish(quiescing);
        scenario.handle = quiescing.after();
        // A structure event still naming the superseded incarnation must not queue work.
        scenario.world.authoredEdit(stale, new BlockCell(0, 2, 2), dev.voidcraft.model.block
                .BlockTypeId.AIR);

        assertEquals(0L, scenario.system.pendingCells(SHIP));
    }

    private static void blowHole(AtmosphereScenario scenario, BlockCell cell) {
        List<BlockMutation> mutations = List.of(new BlockMutation.RemoveBlock(cell));
        scenario.world.silentEdit(SHIP, mutations);
        scenario.system.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        scenario.handle,
                        1L,
                        1L,
                        DamageKind.RAY,
                        "test-hit",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(10, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        List.of(cell),
                        List.of(),
                        false),
                scenario.world.tick());
    }
}

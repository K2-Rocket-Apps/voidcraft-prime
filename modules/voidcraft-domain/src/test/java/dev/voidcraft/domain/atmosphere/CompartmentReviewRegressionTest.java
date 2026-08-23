package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every defect two independent reviews found in Issue #28's first revision, pinned.
 *
 * <p>They share a shape worth naming: each one is a place where the <b>mirror disagreed with the
 * world</b> — a hull nobody had read yet, a door the registry knew about and the mirror did not, a
 * cell a shrinking extent stranded — and the original suite could not see any of them, because its
 * correctness gate floods the same mirror the engine used and every fixture settled in a single
 * pass. The fixtures below deliberately settle under a budget smaller than the extent, and assert
 * against the world rather than against the mirror.
 */
class CompartmentReviewRegressionTest {

    private static final ShipKey SHIP = new ShipKey(2820L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    private static final BlockCell HOLE = new BlockCell(0, 2, 2);

    private static AtmosphereScenario sealedHull() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        return scenario;
    }

    @Test
    @DisplayName("a staged breach survives a load whose mirror build takes many passes")
    void breachSurvivesAMultiPassLoad() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        // Stage the breach the way persistence does, before a single cell has been classified.
        scenario.system.installBreaches(SHIP, List.of(HOLE));
        scenario.world.silentEdit(SHIP, List.of(new BlockMutation.RemoveBlock(HOLE)));

        // A budget far below the extent: the review used to fire against a hull nobody had read.
        CompartmentPublishedView view = scenario.settle(4);

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(HOLE));
        assertEquals(List.of(HOLE), scenario.system.breachCells(SHIP));
        assertEquals(1, view.compartments().size());
        assertTrue(view.compartments().values().iterator().next().breached());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a two-layer penetration publishes one breach of area two at any cell budget")
    void breachAreaDoesNotDependOnTheBudget() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 8, 7, 6, AtmosphereTypes.HULL_PLATING);
        scenario.world.placeBox(
                SHIP, new BlockCell(1, 1, 1), 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(7, 6, 5));
        scenario.admit();
        scenario.settle();

        blowHoles(scenario, List.of(new BlockCell(0, 3, 3), new BlockCell(1, 3, 3)));
        CompartmentPublishedView view = scenario.settle(1);

        assertEquals(1, view.connections().size());
        CompartmentConnection breach = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.BREACH, breach.kind());
        assertEquals(2, breach.areaCells(), "both layers are one aperture, not two events");
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a door restored without an event still publishes the position the registry holds")
    void doorsAreReadBackFromTheRegistry() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        BlockCell doorCell = new BlockCell(4, 2, 2);
        scenario.world.placeBox(SHIP, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 5; z++) {
                scenario.world.place(SHIP, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.PRESSURE_DOOR);
        scenario.extent(ORIGIN, new BlockCell(8, 4, 4));
        scenario.admit();
        scenario.settle();
        ComponentKey door = scenario.placeDoor(doorCell, false);
        scenario.settle();
        scenario.system.setDoor(scenario.handle, door, true, scenario.world.tick()).orElseThrow();
        assertTrue(scenario.settle().connections().values().iterator().next().open());

        // Exactly what a restart does: the live set is dropped and restored, silently, and the
        // ship comes back under a new incarnation. ADR-0009 D8 makes drop/restore emit nothing.
        List<ComponentRecord> restored = scenario.registry.dropLiveState(SHIP);
        scenario.registry.restoreShip(SHIP, restored).orElseThrow();
        unloadAndReload(scenario);
        CompartmentPublishedView reloaded = scenario.settle();

        assertEquals(
                CellSubstance.DOOR_OPEN,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(doorCell));
        assertTrue(
                reloaded.connections().values().iterator().next().open(),
                "the registry says this door is open, so the topology must too");
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a door that changes ships leaves the old mirror and reaches the new one")
    void ownershipTransferMovesTheDoor() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        BlockCell doorCell = new BlockCell(4, 2, 2);
        scenario.world.placeBox(SHIP, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 5; z++) {
                scenario.world.place(SHIP, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.PRESSURE_DOOR);
        scenario.extent(ORIGIN, new BlockCell(8, 4, 4));
        scenario.admit();
        scenario.settle();
        ComponentKey door = scenario.placeDoor(doorCell, true);
        scenario.settle();
        assertEquals(
                CellSubstance.DOOR_OPEN,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(doorCell));

        ShipKey successorKey = new ShipKey(2821L);
        scenario.world.placeBox(successorKey, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
        scenario.addShip(successorKey, ORIGIN, new BlockCell(8, 4, 4));
        ComponentRecord live = scenario.registry.get(door, SHIP).orElseThrow();
        scenario.registry.transferOwnership(
                door,
                SHIP,
                live.revision(),
                successorKey,
                dev.voidcraft.model.component.ComponentCause.OWNERSHIP_RECONCILIATION,
                scenario.world.tick()).orElseThrow();
        scenario.settleAll(SHIP, successorKey);

        assertEquals(
                CellSubstance.DOOR_CLOSED,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(doorCell),
                "the losing ship must not keep an aperture no component backs");
        scenario.assertMatchesOracle(SHIP);
    }

    @Test
    @DisplayName("destroying a closed door opens the room through a breach, like plating does")
    void aDestroyedClosedDoorMintsABreach() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        BlockCell doorCell = new BlockCell(0, 2, 2);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.PRESSURE_DOOR);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        scenario.settle();
        scenario.placeDoor(doorCell, false);
        CompartmentPublishedView sealed = scenario.settle();
        assertEquals(1, sealed.compartments().size());

        blowHoles(scenario, List.of(doorCell));
        CompartmentPublishedView breached = scenario.settle();

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(doorCell));
        assertEquals(1, breached.compartments().size(), "the room keeps its identity");
        assertTrue(breached.compartments().values().iterator().next().breached());
        assertEquals(List.of(doorCell), scenario.system.breachCells(SHIP));
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a ship shot while its index is still building still gets its breach")
    void damageDuringTheInitialBuildStillBreaches() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        scenario.world.advanceTick();
        // One tiny pass: almost nothing has been classified when the shot lands.
        scenario.system.applyStructureEvents(scenario.world.tick(), 4);
        blowHoles(scenario, List.of(HOLE));

        CompartmentPublishedView view = scenario.settle(4);

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(HOLE));
        assertTrue(view.compartments().values().iterator().next().breached());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a whole-ship rebuild whose extent shrank still re-reads the cells it queued")
    void collapseKeepsQueuedCellsOutsideTheNewExtent() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        scenario.settle();

        // The whole x=5 face is mined, then the ship's extent shrinks past it — a face that is
        // gone is no longer part of the ship's bound.
        for (int y = 0; y <= 4; y++) {
            for (int z = 0; z <= 3; z++) {
                scenario.world.authoredEdit(
                        scenario.handle, new BlockCell(5, y, z), BlockTypeId.AIR);
            }
        }
        scenario.extent(ORIGIN, new BlockCell(4, 4, 3));
        // Any whole-ship trigger: reconciliation returning to ACTIVE is the production one.
        ShipHandle before = scenario.handle;
        ShipLifecycleTransition reconciling = new ShipLifecycleTransition(
                before,
                new ShipHandle(before.ship(), before.epoch().next()),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RECONCILING,
                LifecycleReason.IDENTITY_CHANGE_HINT,
                scenario.world.tick());
        scenario.world.publish(reconciling);
        ShipLifecycleTransition active = new ShipLifecycleTransition(
                reconciling.after(),
                new ShipHandle(before.ship(), reconciling.after().epoch().next()),
                ShipLifecycleState.RECONCILING,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.STRUCTURE_LOCATED,
                scenario.world.tick());
        scenario.world.publish(active);
        scenario.handle = active.after();
        scenario.settle();

        assertEquals(
                CellSubstance.AIR,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(new BlockCell(5, 2, 2)),
                "a mined face must not survive in the mirror as a phantom wall");
        assertTrue(
                scenario.system.published(SHIP).orElseThrow().compartments().isEmpty(),
                "an open hull is exterior, not a sealed room");
    }

    @Test
    @DisplayName("re-admitting a tracked ship under a newer epoch can still write its mirror")
    void reAdmissionRebindsTheScheduler() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(8, 4, 4));
        scenario.admit();
        assertEquals(1, scenario.settle().compartments().size());

        // A dividing wall appears, and the ship is re-admitted under a newer incarnation.
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 5; z++) {
                scenario.world.place(SHIP, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        scenario.handle = new ShipHandle(SHIP, scenario.handle.epoch().next());
        assertTrue(scenario.system.register(scenario.handle, scenario.world.tick()));
        CompartmentPublishedView view = scenario.settle();

        assertEquals(
                CellSubstance.SOLID,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(new BlockCell(4, 2, 2)),
                "a rebuild that cannot write its mirror is not a rebuild");
        assertEquals(2, view.compartments().size());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("two far-apart edits in one tick cost two cells, not the box between them")
    void distinctRegionsStayDistinct() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 13, 13, 13, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(12, 12, 12));
        scenario.admit();
        scenario.settle();

        scenario.world.authoredEdit(
                scenario.handle, new BlockCell(1, 1, 1), AtmosphereTypes.HULL_PLATING);
        scenario.world.authoredEdit(
                scenario.handle, new BlockCell(11, 11, 11), AtmosphereTypes.HULL_PLATING);
        long sampled = 0L;
        while (scenario.system.dirty(SHIP)) {
            scenario.world.advanceTick();
            sampled += scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
            scenario.system.pumpTopology();
        }

        assertEquals(2L, sampled, "one cell per edit, whatever their bounding box is");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a scattered damage burst costs its own cells, not the volume they span")
    void damageBurstsCostTheirCells() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 13, 13, 13, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(12, 12, 12));
        scenario.admit();
        scenario.settle();

        List<BlockCell> cells = List.of(
                new BlockCell(0, 1, 1), new BlockCell(0, 11, 11),
                new BlockCell(12, 1, 11), new BlockCell(6, 0, 6));
        blowHoles(scenario, cells);
        long sampled = 0L;
        while (scenario.system.dirty(SHIP)) {
            scenario.world.advanceTick();
            sampled += scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
            scenario.system.pumpTopology();
        }

        assertEquals(cells.size(), (int) sampled, "a plan names its cells; read those");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("beyond the retained-region capacity the queue degrades to one bounded box")
    void regionQueueDegradesRatherThanGrowing() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 13, 13, 13, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(12, 12, 12));
        CompartmentTopologySystem bounded = new CompartmentTopologySystem(
                scenario.scheduler,
                scenario.seals,
                scenario.world,
                scenario.registry,
                java.util.Optional.empty(),
                1,
                2);
        scenario.world.addStructureListener(bounded);
        bounded.register(scenario.handle, scenario.world.tick());
        for (int pass = 0; pass < 512 && bounded.dirty(SHIP); pass++) {
            scenario.world.advanceTick();
            bounded.applyStructureEvents(scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
            bounded.pumpTopology();
        }

        for (int i = 0; i < 8; i++) {
            scenario.world.authoredEdit(
                    scenario.handle, new BlockCell(i, i, i), AtmosphereTypes.HULL_PLATING);
        }
        assertTrue(
                bounded.pendingCells(SHIP) <= 13L * 13L * 13L,
                "the queue stays bounded by the ship rather than growing per edit");
        assertFalse(bounded.lastCause(SHIP).orElseThrow().wholeShip());
    }

    @Test
    @DisplayName("a split moves the breaches a damage commit staged in the same phase")
    void migrationMovesStagedBreaches() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        BlockCell sternMin = new BlockCell(16, 0, 0);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.world.placeBox(SHIP, sternMin, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(21, 4, 3));
        scenario.admit();
        scenario.settle();

        ShipKey successorKey = new ShipKey(2822L);
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    boolean shell = x == 16 || x == 21 || y == 0 || y == 4 || z == 0 || z == 3;
                    BlockCell cell = new BlockCell(x, y, z);
                    if (shell && !cell.equals(new BlockCell(16, 2, 2))) {
                        scenario.world.place(successorKey, cell, AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        ShipHandle successor = scenario.addShip(
                successorKey, sternMin, new BlockCell(21, 4, 3));
        // The shot lands in the same P8 as the split, so the cell is staged and not yet durable.
        blowHoles(scenario, List.of(new BlockCell(16, 2, 2)));
        scenario.world.setExtent(SHIP, dev.voidcraft.model.space.BlockRegion.between(
                ORIGIN, new BlockCell(5, 4, 3)));
        List<dev.voidcraft.model.atmosphere.RegionKey> moved = new ArrayList<>();
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    var region = dev.voidcraft.model.atmosphere.RegionKey.of(
                            new BlockCell(x, y, z));
                    if (!moved.contains(region)) {
                        moved.add(region);
                    }
                }
            }
        }
        scenario.system.migrate(
                scenario.handle, successor, moved, scenario.world.tick());
        scenario.settleAll(SHIP, successorKey);

        assertEquals(
                List.of(new BlockCell(16, 2, 2)),
                scenario.system.breachCells(successorKey),
                "a staged breach must travel with the hull it was blown in");
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        assertTrue(
                scenario.system.published(successorKey).orElseThrow()
                        .compartments().values().iterator().next().breached());
    }

    @Test
    @DisplayName("leaving the loaded set releases the scheduler slot and the solvable view")
    void unloadReleasesTheSlot() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        scenario.settle();
        blowHoles(scenario, List.of(HOLE));
        scenario.settle();
        assertEquals(1, scenario.scheduler.shipCount());

        ShipHandle handle = scenario.handle;
        ShipLifecycleTransition quiescing = new ShipLifecycleTransition(
                handle,
                new ShipHandle(handle.ship(), handle.epoch().next()),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                scenario.world.tick());
        scenario.world.publish(quiescing);
        scenario.handle = quiescing.after();

        assertEquals(0, scenario.scheduler.shipCount(), "an unloaded ship holds no tier slot");
        assertTrue(
                scenario.system.published(SHIP).isEmpty(),
                "a ship nobody is simulating publishes no view, solvable or otherwise");

        unloadFromQuiescing(scenario);
        CompartmentPublishedView reloaded = scenario.settle();
        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(HOLE),
                "the durable breach came back with the ship");
        assertTrue(reloaded.compartments().values().iterator().next().breached());
    }

    @Test
    @DisplayName("retiring a ship leaves its durable file to be deleted")
    void retirementIsRemembered() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        scenario.settle();
        blowHoles(scenario, List.of(HOLE));
        scenario.settle();

        ShipHandle handle = scenario.handle;
        scenario.world.publish(new ShipLifecycleTransition(
                handle,
                new ShipHandle(handle.ship(), handle.epoch().next()),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RETIRED,
                LifecycleReason.FATAL_ERROR,
                scenario.world.tick()));

        assertEquals(java.util.Set.of(SHIP), scenario.system.retiredShips());
        scenario.system.acknowledgeRetired(java.util.Set.of(SHIP));
        assertTrue(scenario.system.retiredShips().isEmpty());
    }

    @Test
    @DisplayName("breaches staged after the rebuild has swept past them still land")
    void lateStagedBreachesAreScheduled() {
        AtmosphereScenario scenario = sealedHull();
        scenario.admit();
        scenario.settle();
        scenario.world.silentEdit(SHIP, List.of(new BlockMutation.RemoveBlock(HOLE)));
        scenario.settle();
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());

        // Persistence hands the cells over after the sweep is long finished.
        assertEquals(1, scenario.system.installBreaches(SHIP, List.of(HOLE)));
        CompartmentPublishedView view = scenario.settle();

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(HOLE));
        assertTrue(view.compartments().values().iterator().next().breached());
    }

    /** QUIESCING -> SUSPENDED -> DISCOVERED -> ACTIVE, from a ship already quiescing. */
    private static void unloadFromQuiescing(AtmosphereScenario scenario) {
        ShipHandle handle = scenario.handle;
        ShipLifecycleTransition suspended = new ShipLifecycleTransition(
                handle,
                new ShipHandle(handle.ship(), handle.epoch().next()),
                ShipLifecycleState.QUIESCING,
                ShipLifecycleState.SUSPENDED,
                LifecycleReason.PERSISTENCE_ACKNOWLEDGED,
                scenario.world.tick());
        scenario.world.publish(suspended);
        ShipLifecycleTransition discovered = new ShipLifecycleTransition(
                suspended.after(),
                new ShipHandle(handle.ship(), suspended.after().epoch().next()),
                ShipLifecycleState.SUSPENDED,
                ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET,
                scenario.world.tick());
        scenario.world.publish(discovered);
        ShipLifecycleTransition active = new ShipLifecycleTransition(
                discovered.after(),
                new ShipHandle(handle.ship(), discovered.after().epoch().next()),
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                scenario.world.tick());
        scenario.world.publish(active);
        scenario.handle = active.after();
    }

    private static void unloadAndReload(AtmosphereScenario scenario) {
        ShipHandle handle = scenario.handle;
        ShipLifecycleTransition quiescing = new ShipLifecycleTransition(
                handle,
                new ShipHandle(handle.ship(), handle.epoch().next()),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                scenario.world.tick());
        scenario.world.publish(quiescing);
        ShipLifecycleTransition suspended = new ShipLifecycleTransition(
                quiescing.after(),
                new ShipHandle(handle.ship(), quiescing.after().epoch().next()),
                ShipLifecycleState.QUIESCING,
                ShipLifecycleState.SUSPENDED,
                LifecycleReason.PERSISTENCE_ACKNOWLEDGED,
                scenario.world.tick());
        scenario.world.publish(suspended);
        ShipLifecycleTransition discovered = new ShipLifecycleTransition(
                suspended.after(),
                new ShipHandle(handle.ship(), suspended.after().epoch().next()),
                ShipLifecycleState.SUSPENDED,
                ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET,
                scenario.world.tick());
        scenario.world.publish(discovered);
        ShipLifecycleTransition active = new ShipLifecycleTransition(
                discovered.after(),
                new ShipHandle(handle.ship(), discovered.after().epoch().next()),
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                scenario.world.tick());
        scenario.world.publish(active);
        scenario.handle = active.after();
    }

    private static void blowHoles(AtmosphereScenario scenario, List<BlockCell> cells) {
        List<BlockMutation> mutations = new ArrayList<>();
        for (BlockCell cell : cells) {
            mutations.add(new BlockMutation.RemoveBlock(cell));
        }
        scenario.world.silentEdit(SHIP, mutations);
        scenario.system.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        scenario.handle,
                        1L,
                        1L,
                        DamageKind.RAY,
                        "review-regression",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(4, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        cells,
                        List.of(),
                        false),
                scenario.world.tick());
    }
}

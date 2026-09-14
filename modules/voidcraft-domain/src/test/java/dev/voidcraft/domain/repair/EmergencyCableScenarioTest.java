package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.EmergencyCablePersistEntry;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 8's third required family: emergency-cable capacity, duplicate routes, damage,
 * expiry, unload/restart, and cleanup.
 *
 * <p>The cable deliberately owns almost nothing: its rating is a property of the discovered
 * conduit component and its connectivity is the ordinary power graph's, both covered in
 * {@code RepairRestorationIntegrationTest}. What this class pins is the part the repair system
 * does own — which cells may carry a cable, for how long, and what survives a restart or a
 * retirement.
 *
 * <p>Overload is <b>not</b> covered, here or anywhere, because it does not yet exist: ADR-0012 D6
 * makes allocation a declared-capacity contract rather than a flow solver, so nothing reads an
 * edge's rating and a cable rated 4 carries whatever its network asks of it.
 * {@code theCablesLowerRatingCarriesNoThroughputConsequenceYet} pins that fact rather than
 * leaving the gap to be rediscovered.
 */
class EmergencyCableScenarioTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(31L), new ShipEpoch(2L));
    private static final ShipHandle OTHER = new ShipHandle(new ShipKey(32L), new ShipEpoch(1L));
    private static final BlockTypeId CABLE = PowerTypes.EMERGENCY_CABLE_BLOCK;

    @Test
    void aSecondCableAtOneCellIsRefusedSoADuplicateRouteCannotBeStacked() {
        Fixture fixture = fixture(new EmergencyCableTuning(1_200, 64, 512, 16));
        BlockCell cell = new BlockCell(1, 0, 0);

        assertTrue(fixture.cables().install(SHIP, cell, new TickStamp(10L)));

        assertFalse(fixture.cables().canInstall(SHIP, cell), "one cell carries at most one cable");
        assertFalse(fixture.cables().install(SHIP, cell, new TickStamp(11L)));
        assertEquals(1, fixture.cables().snapshot(SHIP.ship()).size());
    }

    @Test
    void thePerShipAndServerWideCapsBothRefuseRatherThanGrowingRetainedState() {
        Fixture perShip = fixture(new EmergencyCableTuning(1_200, 2, 512, 16));
        assertTrue(perShip.cables().install(SHIP, new BlockCell(0, 0, 0), new TickStamp(1L)));
        assertTrue(perShip.cables().install(SHIP, new BlockCell(1, 0, 0), new TickStamp(1L)));

        assertFalse(perShip.cables().canInstall(SHIP, new BlockCell(2, 0, 0)));
        assertEquals(2, perShip.cables().snapshot(SHIP.ship()).size());

        Fixture serverWide = fixture(new EmergencyCableTuning(1_200, 64, 2, 16));
        assertTrue(serverWide.cables().install(SHIP, new BlockCell(0, 0, 0), new TickStamp(1L)));
        assertTrue(serverWide.cables().install(OTHER, new BlockCell(0, 0, 0), new TickStamp(1L)));

        assertFalse(serverWide.cables().canInstall(SHIP, new BlockCell(5, 0, 0)),
                "the server-wide budget must bound every ship together");
    }

    @Test
    void maintenanceExtendsFromTheLaterOfTheCurrentExpiryAndTheAuthoritativeTick() {
        Fixture fixture = fixture(new EmergencyCableTuning(100, 64, 512, 16));
        BlockCell cell = new BlockCell(2, 0, 0);
        fixture.cables().install(SHIP, cell, new TickStamp(10L));
        assertEquals(110L, fixture.cables().snapshot(SHIP.ship()).get(0).expiresAtTick());

        assertTrue(fixture.cables().maintain(SHIP, cell, new TickStamp(50L)));
        assertEquals(210L, fixture.cables().snapshot(SHIP.ship()).get(0).expiresAtTick(),
                "maintenance while live extends from the existing expiry");

        assertTrue(fixture.cables().maintain(SHIP, cell, new TickStamp(500L)));
        assertEquals(600L, fixture.cables().snapshot(SHIP.ship()).get(0).expiresAtTick(),
                "maintenance after a lapse extends from the current tick, not from stale history");
    }

    @Test
    void maintenanceOfACellThisServerDoesNotTrackIsRefused() {
        Fixture fixture = fixture(EmergencyCableTuning.defaults());

        assertFalse(fixture.cables().maintain(SHIP, new BlockCell(3, 0, 0), new TickStamp(10L)));
        assertFalse(fixture.cables().contains(SHIP, new BlockCell(3, 0, 0)));
    }

    @Test
    void expiryRemovesTheTemporaryBlockThroughAnOrdinaryMutationPlan() {
        Fixture fixture = fixture(new EmergencyCableTuning(10, 64, 512, 16));
        BlockCell cell = new BlockCell(4, 0, 0);
        fixture.blocks().place(cell, CABLE);
        fixture.cables().install(SHIP, cell, new TickStamp(1L));

        assertEquals(0, fixture.cables().expire(new TickStamp(10L)), "a live cable must not expire early");

        assertEquals(1, fixture.cables().expire(new TickStamp(11L)));
        assertEquals(BlockTypeId.AIR, fixture.blocks().typeAt(cell));
        assertEquals(1, fixture.blocks().committed().size());
        assertTrue(fixture.cables().snapshot(SHIP.ship()).isEmpty());
    }

    @Test
    void aCableAlreadyDestroyedByDamageIsForgottenWithoutCommittingARemovalPlan() {
        Fixture fixture = fixture(new EmergencyCableTuning(10, 64, 512, 16));
        BlockCell cell = new BlockCell(5, 0, 0);
        fixture.blocks().place(cell, CABLE);
        fixture.cables().install(SHIP, cell, new TickStamp(1L));
        // A hit removes the physical cable before its lifetime ran out.
        fixture.blocks().place(cell, BlockTypeId.AIR);

        assertEquals(0, fixture.cables().expire(new TickStamp(20L)),
                "there is no block left to remove, so nothing is committed");
        assertTrue(fixture.blocks().committed().isEmpty());
        assertTrue(fixture.cables().snapshot(SHIP.ship()).isEmpty(), "retained state must not outlive the block");
    }

    @Test
    void aCellRebuiltAsSomethingElseIsForgottenRatherThanHavingTheNewBlockRemoved() {
        Fixture fixture = fixture(new EmergencyCableTuning(10, 64, 512, 16));
        BlockCell cell = new BlockCell(6, 0, 0);
        fixture.blocks().place(cell, CABLE);
        fixture.cables().install(SHIP, cell, new TickStamp(1L));
        BlockTypeId permanent = new BlockTypeId("voidcraft", "power_conduit");
        fixture.blocks().place(cell, permanent);

        assertEquals(0, fixture.cables().expire(new TickStamp(20L)));
        assertEquals(permanent, fixture.blocks().typeAt(cell), "expiry must never mine a permanent repair");
        assertTrue(fixture.cables().snapshot(SHIP.ship()).isEmpty());
    }

    @Test
    void expiryStopsAtItsConfiguredPerTickBudgetAndFinishesOnLaterTicks() {
        int budget = 4;
        Fixture fixture = fixture(new EmergencyCableTuning(10, 64, 512, budget));
        int total = budget + 3;
        for (int index = 0; index < total; index++) {
            BlockCell cell = new BlockCell(index, 7, 0);
            fixture.blocks().place(cell, CABLE);
            fixture.cables().install(SHIP, cell, new TickStamp(1L));
        }

        assertEquals(budget, fixture.cables().expire(new TickStamp(50L)));
        assertEquals(total - budget, fixture.cables().snapshot(SHIP.ship()).size());

        assertEquals(total - budget, fixture.cables().expire(new TickStamp(51L)));
        assertTrue(fixture.cables().snapshot(SHIP.ship()).isEmpty());
    }

    @Test
    void restartRestoresOnlyTheCellsWhoseTemporaryBlockStillExists() {
        Fixture fixture = fixture(new EmergencyCableTuning(1_200, 64, 512, 16));
        BlockCell present = new BlockCell(8, 0, 0);
        BlockCell vanished = new BlockCell(9, 0, 0);
        fixture.blocks().place(present, CABLE);

        fixture.cables().installSnapshot(
                SHIP,
                List.of(new EmergencyCablePersistEntry(present, 300L), new EmergencyCablePersistEntry(vanished, 300L)),
                new TickStamp(1_000L));

        assertTrue(fixture.cables().contains(SHIP, present));
        assertFalse(fixture.cables().contains(SHIP, vanished), "a cell without its block must not be revived");
        assertEquals(1_300L, fixture.cables().snapshot(SHIP.ship()).get(0).expiresAtTick(),
                "a restored cable resumes its remaining lifetime against the current tick");
    }

    @Test
    void retiringAShipDropsItsCablesAndReportsTheFileToDelete() {
        Fixture fixture = fixture(EmergencyCableTuning.defaults());
        fixture.blocks().place(new BlockCell(10, 0, 0), CABLE);
        fixture.cables().install(SHIP, new BlockCell(10, 0, 0), new TickStamp(1L));
        fixture.cables().install(OTHER, new BlockCell(10, 0, 0), new TickStamp(1L));

        fixture.cables().onLifecycleTransition(new ShipLifecycleTransition(
                SHIP,
                new ShipHandle(SHIP.ship(), new ShipEpoch(SHIP.epoch().value() + 1L)),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED,
                new TickStamp(2L)));

        assertTrue(fixture.cables().snapshot(SHIP.ship()).isEmpty());
        assertTrue(fixture.cables().retiredShips().contains(SHIP.ship()));
        assertEquals(1, fixture.cables().snapshot(OTHER.ship()).size(), "another ship keeps its own cables");

        fixture.cables().acknowledgeRetired(java.util.Set.of(SHIP.ship()));
        assertTrue(fixture.cables().retiredShips().isEmpty());
    }

    @Test
    void aSnapshotIsAcknowledgedOnlyWhileItStillDescribesTheLiveRemainingLifetime() {
        Fixture fixture = fixture(new EmergencyCableTuning(100, 64, 512, 16));
        BlockCell cell = new BlockCell(11, 0, 0);
        fixture.blocks().place(cell, CABLE);
        fixture.cables().install(SHIP, cell, new TickStamp(10L));
        var snapshots = fixture.cables().snapshotDirty(new TickStamp(10L));
        assertEquals(1, snapshots.size());

        fixture.cables().maintain(SHIP, cell, new TickStamp(11L));
        fixture.cables().acknowledge(snapshots, new TickStamp(10L));

        assertFalse(fixture.cables().snapshotDirty(new TickStamp(11L)).isEmpty(),
                "a stale acknowledgement must not clear a change it never saw");
    }

    private static Fixture fixture(EmergencyCableTuning tuning) {
        RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP);
        AtomicLong planIds = new AtomicLong(1L);
        return new Fixture(
                new EmergencyCableSystem(tuning, blocks, planIds::getAndIncrement), blocks);
    }

    private record Fixture(EmergencyCableSystem cables, RepairFixtures.TestBlocks blocks) {
    }
}

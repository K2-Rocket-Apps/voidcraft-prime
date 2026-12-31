package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.presentation.EmissiveProjectionBudget.CellWrite;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #139: block glow is planned from the committed thermal view and the published power view. */
class BlockAppearancePlanTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final PowerNetworkId NET = new PowerNetworkId(3L);
    private static final PowerNodeId REACTOR = new PowerNodeId(11L);
    private static final PowerNodeId CONDUIT = new PowerNodeId(12L);
    private static final BlockCell REACTOR_CELL = new BlockCell(4, 2, 1);
    private static final BlockCell CONDUIT_CELL = new BlockCell(5, 2, 1);

    @Test
    @DisplayName("reactor heat and conduit load become bands at the blocks that carry them")
    void committedStateBecomesCellBands() {
        BlockAppearancePlan plan = BlockAppearancePlan.of(thermal(ThermalAlarmLevel.CRITICAL, 900, 500, 1000),
                published());
        assertEquals(3, plan.reactorBands().get(REACTOR_CELL));
        assertEquals(2, plan.conduitBands().get(CONDUIT_CELL));
    }

    @Test
    @DisplayName("an idle network and a cold reactor stay dark")
    void idleCommittedStateIsDark() {
        BlockAppearancePlan plan = BlockAppearancePlan.of(thermal(ThermalAlarmLevel.NOMINAL, 0, 0, 1000),
                published());
        assertEquals(0, plan.reactorBands().get(REACTOR_CELL));
        assertEquals(0, plan.conduitBands().get(CONDUIT_CELL));
    }

    @Test
    @DisplayName("a plan never invents a cell the published view does not contain")
    void planDoesNotInventCells() {
        BlockAppearancePlan plan = BlockAppearancePlan.of(
                ReactorThermalView.empty(SHIP), PowerPublishedView.empty(SHIP, 1L));
        assertTrue(plan.reactorBands().isEmpty());
        assertTrue(plan.conduitBands().isEmpty());
    }

    @Test
    @DisplayName("only changed cells are written, and only up to the budget")
    void changesAreBudgeted() {
        Map<BlockCell, Integer> previous = Map.of(CONDUIT_CELL, 0, REACTOR_CELL, 0);
        Map<BlockCell, Integer> next = Map.of(CONDUIT_CELL, 2, REACTOR_CELL, 3, new BlockCell(9, 9, 9), 1);
        List<BlockCell> writes = EmissiveProjectionBudget.changes(previous, next, 1);
        assertEquals(List.of(REACTOR_CELL), writes);
        assertEquals(3, EmissiveProjectionBudget.changes(previous, next, 8).size());
        assertTrue(EmissiveProjectionBudget.changes(next, next, 8).isEmpty());
    }

    @Test
    @DisplayName("a cell that left the plan is written back to dark")
    void departedCellIsCleared() {
        BlockCell gone = new BlockCell(1, 0, 0);
        Map<BlockCell, Integer> previous = Map.of(gone, 2, REACTOR_CELL, 1);
        Map<BlockCell, Integer> next = Map.of(REACTOR_CELL, 1);
        assertEquals(List.of(gone), EmissiveProjectionBudget.changes(previous, next, 8));
    }

    @Test
    @DisplayName("an isolated conduit, a generator with no reactor, and a consumer are not glowing cells")
    void onlyCommittedCarriersArePlanned() {
        PowerNodeId spare = new PowerNodeId(13L);
        PowerNodeId consumer = new PowerNodeId(14L);
        BlockCell spareCell = new BlockCell(6, 2, 1);
        BlockCell consumerCell = new BlockCell(7, 2, 1);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(REACTOR, new PowerNodeContribution(PowerNodeRole.GENERATOR, 100, REACTOR_CELL));
        contributions.put(CONDUIT, new PowerNodeContribution(PowerNodeRole.CONDUIT, 0, CONDUIT_CELL));
        contributions.put(spare, new PowerNodeContribution(PowerNodeRole.GENERATOR, 100, spareCell));
        contributions.put(consumer, new PowerNodeContribution(PowerNodeRole.CONSUMER, 10, consumerCell));
        PowerPublishedView view = new PowerPublishedView(
                SHIP, 1L, true, false,
                Map.of(REACTOR, NET),
                Map.of(NET, List.of(REACTOR)),
                Map.of(NET, new PowerNetworkAggregates(NET, 100, 0, 0, 1, 0, 1)),
                Map.of(),
                contributions);
        BlockAppearancePlan plan = BlockAppearancePlan.of(thermal(ThermalAlarmLevel.WARNING, 0, 500, 1000), view);
        assertEquals(2, plan.reactorBands().get(REACTOR_CELL));
        assertFalse(plan.reactorBands().containsKey(spareCell));
        assertEquals(0, plan.conduitBands().get(CONDUIT_CELL));
        assertFalse(plan.conduitBands().containsKey(consumerCell));
    }

    @Test
    @DisplayName("the same committed picture digests equal, and an alarm change does not")
    void digestTracksCommittedPicture() {
        ReactorThermalView cold = thermal(ThermalAlarmLevel.NOMINAL, 0, 0, 1000);
        ReactorThermalView warning = thermal(ThermalAlarmLevel.WARNING, 0, 0, 1000);
        PowerPublishedView view = published();
        assertEquals(BlockAppearancePlan.digest(cold, view), BlockAppearancePlan.digest(cold, view));
        assertNotEquals(BlockAppearancePlan.digest(cold, view), BlockAppearancePlan.digest(warning, view));
    }

    @Test
    @DisplayName("a ship's published power layout is digested once per published view, not once a tick")
    void theLayoutIsDigestedOncePerPublishedView() {
        BlockAppearancePlan.Fingerprints<ShipKey> fingerprints = new BlockAppearancePlan.Fingerprints<>();
        PowerPublishedView view = published();
        for (int tick = 0; tick < 1_000; tick++) {
            // The heat changes every tick; the layout does not.
            ReactorThermalView thermal = thermal(ThermalAlarmLevel.NOMINAL, tick % 700, tick % 900, 1000);
            assertEquals(BlockAppearancePlan.digest(thermal, view), fingerprints.of(SHIP, thermal, view),
                    "tick " + tick + " fingerprints exactly as the whole digest does");
        }
        assertEquals(1, fingerprints.layoutsDigested());

        PowerPublishedView republished = published();
        ReactorThermalView thermal = thermal(ThermalAlarmLevel.WARNING, 0, 0, 1000);
        assertEquals(BlockAppearancePlan.digest(thermal, republished), fingerprints.of(SHIP, thermal, republished));
        assertEquals(2, fingerprints.layoutsDigested(), "a newly published view is digested");

        ShipKey other = new ShipKey(8L);
        fingerprints.of(other, thermal, republished);
        assertEquals(3, fingerprints.layoutsDigested(), "each ship has her own");
        fingerprints.forget(SHIP);
        fingerprints.of(SHIP, thermal, republished);
        assertEquals(4, fingerprints.layoutsDigested(), "a forgotten ship starts again");
    }

    @Test
    @DisplayName("an unloaded cell does not spend the budget or block the cell behind it")
    void unloadedCellDoesNotStallTheQueue() {
        BlockCell first = new BlockCell(1, 0, 0);
        BlockCell second = new BlockCell(2, 0, 0);
        ArrayDeque<BlockCell> queue = new ArrayDeque<>(List.of(first, second));
        EmissiveProjectionBudget.Drain drain = EmissiveProjectionBudget.drain(queue, 1, cell ->
                cell.equals(first) ? CellWrite.UNLOADED : CellWrite.APPLIED);
        assertEquals(List.of(second), drain.applied());
        assertFalse(drain.blocked());
        assertEquals(List.of(first), List.copyOf(queue));
    }

    @Test
    @DisplayName("a failed write stays at the front and stops the drain")
    void failedWriteStopsTheDrain() {
        BlockCell first = new BlockCell(1, 0, 0);
        BlockCell second = new BlockCell(2, 0, 0);
        ArrayDeque<BlockCell> queue = new ArrayDeque<>(List.of(first, second));
        EmissiveProjectionBudget.Drain drain = EmissiveProjectionBudget.drain(queue, 2, cell ->
                cell.equals(first) ? CellWrite.FAILED : CellWrite.APPLIED);
        assertTrue(drain.applied().isEmpty());
        assertTrue(drain.blocked());
        assertEquals(first, queue.peekFirst());
    }

    private static ReactorThermalView thermal(ThermalAlarmLevel alarm, int heat, int load, int rating) {
        ReactorState state = new ReactorState(
                ReactorMode.RUNNING, 100, ReactorState.TARGET_AUTO, heat, 10, 0, 0, 0);
        ReactorStatus status = new ReactorStatus(
                REACTOR, state, 100, 40, 40, 1, 1, 0, alarm, ReactorAlarmCause.NONE,
                ReactorTuning.defaults().auxiliary(), 4);
        NetworkLoadStatus network = new NetworkLoadStatus(NET, load, rating, true, load > rating, 0);
        return new ReactorThermalView(SHIP, Map.of(REACTOR, status), Map.of(NET, network), 0);
    }

    private static PowerPublishedView published() {
        Map<PowerNodeId, PowerNodeContribution> contributions = Map.of(
                REACTOR, new PowerNodeContribution(PowerNodeRole.GENERATOR, 100, REACTOR_CELL),
                CONDUIT, new PowerNodeContribution(PowerNodeRole.CONDUIT, 0, CONDUIT_CELL));
        return new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                Map.of(REACTOR, NET, CONDUIT, NET),
                Map.of(NET, List.of(REACTOR, CONDUIT)),
                Map.of(NET, new PowerNetworkAggregates(NET, 100, 0, 0, 1, 0, 2)),
                Map.of(),
                contributions);
    }
}

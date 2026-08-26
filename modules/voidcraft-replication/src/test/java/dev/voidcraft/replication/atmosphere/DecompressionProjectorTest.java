package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityEffect;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionProjectorTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private static final ConnectionId CONNECTION = new ConnectionId(7L);
    private static final ComponentKey DOOR = new ComponentKey(8L);
    private final DecompressionProjector projector = new DecompressionProjector();
    private final DecompressionViewSource source = ship -> Optional.of(view());

    @Test
    @DisplayName("owners receive localized pressure, bulkhead, task, and affected-count state")
    void ownerProjection() {
        DecompressionShipProjection projection =
                projector.project(source, SHIP, ObserverRelation.OWNER, true);
        assertTrue(projection.available());
        assertTrue(projection.alarmActive());
        assertEquals(9L, projection.stateVersion());
        assertEquals(1, projection.affectedEntityCount());
        assertEquals("BREACH", projection.sources().get(0).kind());
        assertEquals("OBSTRUCTED", projection.bulkheads().get(0).outcome());
        assertEquals("CLEAR_BULKHEAD", projection.tasks().get(0).kind());
        assertEquals("atmosphere:bulkhead:obstructed", projection.tasks().get(0).causeRef());
        assertEquals(List.of("bulkhead"), projection.tasks().get(0).affectedSystems());
        assertEquals(List.of("clear obstruction"), projection.tasks().get(0).prerequisites());
        assertEquals(List.of("voidcraft:cutting_tool"), projection.tasks().get(0).equipment());
        assertEquals("BLOCKED", projection.tasks().get(0).accessibility());
    }

    @Test
    @DisplayName("enemy observers receive no breach, location, count, version, or bulkhead oracle")
    void enemyProjectionIsOmitted() {
        DecompressionShipProjection projection =
                projector.project(source, SHIP, ObserverRelation.UNAUTHORIZED, true);
        assertFalse(projection.available());
        assertEquals(0L, projection.stateVersion());
        assertTrue(projection.sources().isEmpty());
        assertTrue(projection.bulkheads().isEmpty());
        assertEquals(0, projection.affectedEntityCount());
    }

    @Test
    @DisplayName("an acknowledged unchanged state emits no payload")
    void changeOnlyProjection() {
        assertTrue(projector
                .projectChanged(source, SHIP, ObserverRelation.ALLIED, true, 9L)
                .isEmpty());
        assertTrue(projector
                .projectChanged(source, SHIP, ObserverRelation.ALLIED, true, 8L)
                .isPresent());
    }

    @Test
    @DisplayName("an entitled crew relation without Damage Control permission receives no state")
    void damageControlPermissionIsRequired() {
        assertFalse(projector
                .project(source, SHIP, ObserverRelation.OWNER, false)
                .available());
        assertTrue(projector
                .projectChanged(source, SHIP, ObserverRelation.OWNER, false, 0L)
                .isEmpty(), "an unauthorized observer gets no omitted-row traffic either");
    }

    @Test
    @DisplayName("an omitted projection rejects every metadata side channel")
    void omittedProjectionIsSelfValidating() {
        assertThrows(IllegalArgumentException.class, () -> omitted(true, "", 0, false));
        assertThrows(IllegalArgumentException.class, () -> omitted(false, "hidden", 0, false));
        assertThrows(IllegalArgumentException.class, () -> omitted(false, "", 1, false));
        assertThrows(IllegalArgumentException.class, () -> omitted(false, "", 0, true));
    }

    @Test
    @DisplayName("two entitled clients receive the same authoritative outcome")
    void twoClientsSeeOneOutcome() {
        assertEquals(
                projector.project(source, SHIP, ObserverRelation.OWNER, true),
                projector.project(source, SHIP, ObserverRelation.ALLIED, true));
    }

    @Test
    @DisplayName("network benchmark caps every variable list and reports all omissions")
    void networkProjectionIsBounded() {
        DecompressionShipView oversized = oversizedView(80);
        DecompressionViewSource oversizedSource = ship -> Optional.of(oversized);

        long started = System.nanoTime();
        DecompressionShipProjection projection = projector.project(
                oversizedSource, SHIP, ObserverRelation.OWNER, true);
        long elapsed = System.nanoTime() - started;

        assertEquals(DecompressionProjector.MAX_SOURCES, projection.sources().size());
        assertEquals(DecompressionProjector.MAX_BULKHEADS, projection.bulkheads().size());
        assertEquals(DecompressionProjector.MAX_TASKS, projection.tasks().size());
        assertEquals(80 - DecompressionProjector.MAX_SOURCES,
                projection.omittedSourceCount());
        assertEquals(80 - DecompressionProjector.MAX_BULKHEADS,
                projection.omittedBulkheadCount());
        assertEquals(80 - DecompressionProjector.MAX_TASKS,
                projection.omittedTaskCount());
        System.out.println("issue-30 network-projection input=80 sources="
                + projection.sources().size() + " bulkheads=" + projection.bulkheads().size()
                + " tasks=" + projection.tasks().size() + " elapsedNs=" + elapsed);
    }

    private static DecompressionShipView view() {
        DecompressionSource source = new DecompressionSource(
                CONNECTION,
                ConnectionKind.BREACH,
                new ModelPoint(4.5, 5.5, 6.5),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                2,
                90_000.0,
                1.0);
        BulkheadStatus bulkhead = new BulkheadStatus(
                DOOR,
                new BlockCell(4, 5, 6),
                DoorControlMode.AUTOMATIC,
                true,
                BulkheadOutcome.OBSTRUCTED,
                Optional.of(CONNECTION),
                12,
                12);
        DamageControlTask task = new DamageControlTask(
                DamageControlTaskKind.CLEAR_BULKHEAD,
                new BlockCell(4, 5, 6),
                Optional.of(CONNECTION),
                Optional.of(DOOR),
                1.0,
                new DamageControlTaskContext(
                        "atmosphere:bulkhead:obstructed",
                        List.of("bulkhead"),
                        List.of("clear obstruction"),
                        List.of("voidcraft:cutting_tool"),
                        DamageControlTaskAccessibility.BLOCKED,
                        "clear_bulkhead"));
        DecompressionEntityEffect effect = new DecompressionEntityEffect(
                new DecompressionEntityKey(1L, 2L),
                DecompressionEntityCategory.PLAYER,
                new ModelVector(0.5, 0, 0),
                2.0,
                1);
        return new DecompressionShipView(
                SHIP,
                new TickStamp(10L),
                5L,
                9L,
                DecompressionDegradeReason.NONE,
                List.of(source),
                List.of(effect),
                List.of(bulkhead),
                List.of(task),
                1,
                false,
                false,
                false);
    }

    private static DecompressionShipProjection omitted(
            boolean degraded, String reason, int omissions, boolean exhausted) {
        return new DecompressionShipProjection(
                false,
                0L,
                0L,
                degraded,
                reason,
                List.of(),
                List.of(),
                List.of(),
                0,
                omissions,
                0,
                0,
                exhausted);
    }

    private static DecompressionShipView oversizedView(int count) {
        List<DecompressionSource> sources = new ArrayList<>();
        List<BulkheadStatus> bulkheads = new ArrayList<>();
        List<DamageControlTask> tasks = new ArrayList<>();
        for (int index = 1; index <= count; index++) {
            ConnectionId connection = new ConnectionId(index);
            ComponentKey component = new ComponentKey(index);
            BlockCell cell = new BlockCell(index, 0, 0);
            sources.add(new DecompressionSource(
                    connection,
                    ConnectionKind.BREACH,
                    cell.centreInModel(),
                    new CompartmentId(1L),
                    Optional.empty(),
                    true,
                    1,
                    90_000.0,
                    1.0));
            bulkheads.add(new BulkheadStatus(
                    component,
                    cell,
                    DoorControlMode.AUTOMATIC,
                    true,
                    BulkheadOutcome.UNPOWERED,
                    Optional.of(connection),
                    12,
                    0));
            tasks.add(new DamageControlTask(
                    DamageControlTaskKind.SEAL_BREACH,
                    cell,
                    Optional.of(connection),
                    Optional.of(component),
                    1.0));
        }
        return new DecompressionShipView(
                SHIP,
                new TickStamp(20L),
                6L,
                10L,
                DecompressionDegradeReason.NONE,
                sources,
                List.of(),
                bulkheads,
                tasks,
                0,
                true,
                true,
                true);
    }
}

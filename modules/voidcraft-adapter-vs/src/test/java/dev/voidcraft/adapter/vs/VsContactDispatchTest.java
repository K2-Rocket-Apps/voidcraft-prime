package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.contact.ForceWindow;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.world.PhysLevel;

class VsContactDispatchTest {
    private final Map<Long, PhysShip> bodies = new HashMap<>();
    private final Map<Long, ShipHandle> handles = new HashMap<>();
    private int solves, failures, drains;
    private final DimensionKey key = new DimensionKey("minecraft", "overworld");
    private final Map<DimensionKey, Long> counters = new HashMap<>(Map.of(key, 33L));
    private String dimension = "overworld";
    private final PhysLevel level = (PhysLevel) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PhysLevel.class}, (obj, method, args) -> switch (method.getName()) {
                case "getDimension" -> dimension;
                case "getShipById" -> bodies.get((Long) args[0]);
                default -> throw new AssertionError(method.getName());
            });

    private ForceWindow.Slot install(long id) {
        handles.put(id, new ShipHandle(new ShipKey(id), ShipEpoch.INITIAL));
        var slot = new ForceWindow.Slot();
        bodies.put(id, (PhysShip) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PhysShip.class, ForceWindow.Body.class},
                (obj, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "isStatic" -> false;
                    case "queueEmpty" -> true;
                    case "contactSlot" -> slot;
                    case "drainReaction" -> {
                        drains++;
                        yield null;
                    }
                    default -> throw new AssertionError(method.getName());
                }));
        return slot;
    }

    private void drain(ForceWindow.Slot slot, int y) {
        slot.capture(List.of(new Vector3d(0, y, 0)), List.of(), List.of(), List.of(), List.of(), List.of());
        slot.drained();
    }

    private VsContactDispatch bind() {
        return VsContactDispatch.at(level, key, counters, 33, handles, handles::get);
    }

    @Test
    void losingOneSurveyedHullDoesNotTurnAnEncounterIntoGroundContact() {
        var first = install(9);
        var second = install(5);
        var survey = new HashMap<>(handles);
        try (var dispatch = VsContactDispatch.at(level, key, counters, 33, survey, handles::get)) {
            survey.remove(5L);
            assertFalse(dispatch.arm(bodies.get(9L), null, (l, r) -> true, () -> failures++));
            assertFalse(first.armed());
            assertFalse(second.armed());
        }
    }

    @Test
    void recycledHandleBetweenStructuralSurveyAndDispatchCannotInheritPaidCells() {
        var first = install(9);
        var second = install(5);
        var survey = Map.copyOf(handles);
        handles.put(9L, new ShipHandle(new ShipKey(9), new ShipEpoch(2)));
        try (var dispatch = VsContactDispatch.at(level, key, counters, 33, survey, handles::get)) {
            assertFalse(dispatch.arm(bodies.get(9L), bodies.get(5L), (l, r) -> true, () -> failures++),
                    () -> "rebound " + survey + " onto " + handles);
        }
        assertFalse(first.armed());
        assertFalse(second.armed());
        assertEquals(0, failures);
    }

    @Test
    void anotherDimensionCanTickBeforeTheHostDrainsOurForces() {
        var slot = install(9);
        var here = new DimensionKey("minecraft", "overworld");
        var other = new DimensionKey("minecraft", "the_end");
        var steps = new HashMap<DimensionKey, Long>();
        steps.put(here, 17L);
        for (var next : List.of(other, here)) {
            var dispatch = VsContactDispatch.at(level, here, steps, 17, handles, handles::get);
            var pair = new VsContactFilters.Pair(dimension, 9, handles.get(9L), 0, null);
            assertTrue(dispatch.armGround(pair, d -> 0L, (world, step, hull, loads) -> {
                solves++;
                return true;
            }, () -> failures++, () -> {}));
            steps.merge(next, 1L, Long::sum);
            drain(slot, 1);
            dispatch.close();
            assertEquals(1, solves);
            assertEquals(1, drains);
        }
        assertEquals(1, failures);
    }

    @Test
    void missingReturnReplacementEpochDimensionOrExpiredIntervalCancelBothSlots() {
        for (int i = 0; i < 6; i++) {
            dimension = "overworld";
            counters.put(key, 33L);
            var first = install(9);
            var second = install(5);
            var dispatch = bind();
            assertTrue(dispatch.arm(bodies.get(9L), bodies.get(5L), (left, right) -> {
                solves++;
                return true;
            }, () -> failures++));
            drain(first, 10);
            switch (i) {
                case 0 -> install(9);
                case 1 -> handles.put(5L, new ShipHandle(new ShipKey(5), new ShipEpoch(2)));
                case 2 -> dimension = "elsewhere";
                case 3 -> counters.put(key, 34L);
                case 4 -> dispatch.close();
                case 5 -> bodies.remove(5L);
            }
            drain(second, 20);
            dispatch.close();
            assertFalse(first.armed());
            assertFalse(second.armed());
            assertEquals(i + 1, failures);
            assertEquals(0, solves);
            assertEquals(0, drains);
        }
    }

    @Test
    void surveyOrderSurvivesReverseQueueOrderAndDuplicateArming() {
        var first = install(9);
        var second = install(5);
        var dispatch = bind();
        assertTrue(dispatch.arm(bodies.get(9L), bodies.get(5L), (left, right) -> {
            assertEquals(10, left.force().y);
            assertEquals(20, right.force().y);
            solves++;
            return true;
        }, () -> failures++));
        drain(second, 20);
        drain(first, 10);
        assertFalse(dispatch.arm(bodies.get(9L), null, (l, r) -> true, () -> failures++));
        dispatch.close();
        assertEquals(1, solves);
        assertEquals(2, drains);
        assertEquals(0, failures);
    }

    @Test
    void refusesUnboundOrAliasedShipsBeforeArming() {
        var first = install(9);
        var second = install(5);
        handles.put(5L, handles.get(9L));
        assertFalse(bind().arm(bodies.get(9L), bodies.get(5L), (l, r) -> true, () -> failures++));
        handles.clear();
        assertFalse(bind().arm(bodies.get(9L), null, (l, r) -> true, () -> failures++));
        assertFalse(first.armed());
        assertFalse(second.armed());
    }

    private final Map<String, Long> groundIds = new HashMap<>();

    private boolean ground(VsContactDispatch dispatch, long hit) {
        var pair = new VsContactFilters.Pair(dimension, 9, handles.get(9L), hit, null);
        return dispatch.armGround(pair, groundIds::get, (world, step, hull, load) -> {
            assertEquals(33, step);
            assertEquals(9, hull.getId());
            assertEquals(15, load.force().y);
            solves++;
            return true;
        }, () -> failures++, () -> {});
    }

    @Test
    void aShipBelowTheHullIsNotTheDimensionsGroundBody() {
        var slot = install(9);
        install(5);
        var hull = Map.of(9L, handles.get(9L));
        try (var dispatch = VsContactDispatch.at(level, key, counters, 33, hull, handles::get)) {
            assertFalse(dispatch.arm(bodies.get(9L), null, (a, b) -> true, () -> failures++));
            groundIds.put("nether", 5L);
            assertFalse(ground(dispatch, 5), "no ground identity for this dimension");
            groundIds.put(dimension, 0L);
            assertFalse(ground(dispatch, 5), "ray hit the other ship");
            groundIds.put(dimension, 5L);
            assertFalse(ground(dispatch, 5), "conflicting registration");
            assertFalse(slot.armed());
        }
    }

    @Test
    void groundRegistrationIsRecheckedBeforeTheShipQueueDrains() {
        for (int i = 0; i < 4; i++) {
            handles.clear();
            var slot = install(9);
            groundIds.put(dimension, 0L);
            try (var dispatch = bind()) {
                dispatch.afterReaction(() -> assertEquals(1, drains));
                assertTrue(ground(dispatch, 0));
                if (i == 0) groundIds.clear();
                if (i == 1) groundIds.put(dimension, 7L);
                if (i == 2) handles.put(0L, new ShipHandle(new ShipKey(5), ShipEpoch.INITIAL));
                drain(slot, 15);
                assertFalse(slot.armed());
                assertEquals(i == 3 ? 1 : 0, solves);
                assertEquals(solves, drains);
                assertEquals(Math.min(i + 1, 3), failures);
            }
        }
    }
}

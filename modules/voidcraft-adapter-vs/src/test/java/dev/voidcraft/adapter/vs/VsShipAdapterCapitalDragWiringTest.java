package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static dev.voidcraft.adapter.vs.Firings.at;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;
import org.valkyrienskies.core.api.ships.LoadedServerShip;

/**
 * The adapter's side of ADR-0082 and its Amendment 2: what {@code reconcileLifecycle} does for each loaded ship
 * every tick is {@link VsShipAdapter#disableCapitalAerodynamics}, over the ship's record, her bound and her
 * controller as the engine hands it. These run it over a stand-in ship, so the call into the per-ship state, the
 * gate and the replacement of a controller are held at the adapter and not only in the state class. (That
 * {@code reconcileLifecycle} calls it, and that the physics callback increments the count it is given, are held
 * only by the live soak: both need a running server.)
 */
class VsShipAdapterCapitalDragWiringTest {

    private static final AABBi CAPITAL = new AABBi(-67, 1, -84, 67, 86, 175);
    private static final AABBi ENDEAVOUR = new AABBi(-14, 0, -2, 13, 10, 46);
    private static final List<String> THREE_SWITCHES = List.of("disableDrag", "disableLift", "disableRotDrag");
    private static final long GATE = VsCapitalDragState.PHYSICS_FIRINGS_BEFORE_DRAIN;

    private static VsShipRecord record() {
        return new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"), 2,
                new TickStamp(0L));
    }

    /** A loaded ship that answers only the two questions the adapter asks of it, from what the test holds. */
    private static LoadedServerShip ship(AtomicReference<AABBic> bound, AtomicReference<DragController> controller) {
        return (LoadedServerShip) Proxy.newProxyInstance(LoadedServerShip.class.getClassLoader(),
                new Class<?>[] {LoadedServerShip.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getShipAABB" -> bound.get();
                    case "getDragController" -> controller.get();
                    default -> throw new UnsupportedOperationException("the adapter asked a ship for "
                            + method.getName());
                });
    }

    @Test
    @DisplayName("a capital hull's controller is switched off through the record, and drained once the gate opens")
    void aCapitalHullIsSwitchedOffAndDrainedThroughTheRecord() {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        for (int i = 0; i < 100; i++) {
            controller.blockChanged(i);
        }
        VsShipRecord record = record();
        LoadedServerShip ship = ship(new AtomicReference<>(CAPITAL), new AtomicReference<>(controller));

        assertTrue(
                VsShipAdapter.disableCapitalAerodynamics(ship, record, at(10)),
                "the call that switches it off says so");
        assertEquals(THREE_SWITCHES, controller.calls);
        assertTrue(record.capitalDrag().disabled());
        assertEquals(100, controller.queued(), "the gate is shut: the engine's own step may still be draining");

        assertFalse(VsShipAdapter.disableCapitalAerodynamics(ship, record, at(10 + GATE - 1)));
        assertEquals(100, controller.queued());
        assertFalse(VsShipAdapter.disableCapitalAerodynamics(ship, record, at(10 + GATE)));
        assertEquals(0, controller.queued(), "the gate is open: the tick drains the queue");
    }

    @Test
    @DisplayName("a hull below the capital size is left alone and her controller is never looked up")
    void aSmallHullIsLeftAlone() {
        VsShipRecord record = record();
        LoadedServerShip ship = ship(new AtomicReference<>(ENDEAVOUR), new AtomicReference<>(null));

        assertFalse(VsShipAdapter.disableCapitalAerodynamics(ship, record, at(0)));
        assertFalse(record.capitalDrag().disabled());
    }

    @Test
    @DisplayName("a controller the engine replaces is switched off again through the same path")
    void aReplacedControllerIsSwitchedOffAgain() {
        VsDisabledDragQueueTest.ShapedController first = new VsDisabledDragQueueTest.ShapedController();
        VsDisabledDragQueueTest.ShapedController second = new VsDisabledDragQueueTest.ShapedController();
        AtomicReference<DragController> held = new AtomicReference<>(first);
        VsShipRecord record = record();
        LoadedServerShip ship = ship(new AtomicReference<>(CAPITAL), held);

        assertTrue(VsShipAdapter.disableCapitalAerodynamics(ship, record, at(0)));
        held.set(second);
        assertTrue(VsShipAdapter.disableCapitalAerodynamics(ship, record, at(5)), "a new controller is switched off");

        assertEquals(THREE_SWITCHES, first.calls);
        assertEquals(THREE_SWITCHES, second.calls);
    }
}

package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a controller block's position says the lock around it is — and when it says nothing.
 *
 * <p>Every refusal here is a room somebody built, not an internal error, so each one is named
 * separately: "you put this in a corridor" and "this room has two doors to space" need two
 * different fixes and would be indistinguishable as one fault.
 */
class AirlockLayoutTest {

    private static final ShipKey SHIP = new ShipKey(129L);
    private static final CompartmentId LOCK = new CompartmentId(1L);
    private static final CompartmentId INTERIOR = new CompartmentId(2L);
    private static final CompartmentId OTHER = new CompartmentId(3L);
    private static final BlockCell LOCK_AIR = new BlockCell(0, 0, 0);
    private static final BlockCell CONTROLLER = new BlockCell(0, 1, 0);
    private static final int APERTURE_CAP = 16;

    @Test
    @DisplayName("a room with a door to space and a door inward is a lock")
    void aRoomWithBothDoorsIsALock() {
        AtmosphereTopologyStub.Builder builder = twoRoomLock();
        AirlockLayout layout =
                AirlockLayout.resolve(builder.build(), CONTROLLER, APERTURE_CAP);

        assertTrue(layout.resolved());
        assertEquals(AirlockStall.NONE, layout.stall());
        assertEquals(LOCK, layout.lock().orElseThrow());
        assertEquals(INTERIOR, layout.interior().orElseThrow());
        assertTrue(layout.exteriorDoor().orElseThrow().vacuum());
        assertFalse(layout.interiorDoor().orElseThrow().vacuum());
    }

    @Test
    @DisplayName("a controller standing in the lock's own air resolves the same lock")
    void aControllerInsideTheRoomResolvesTheSame() {
        AirlockLayout layout =
                AirlockLayout.resolve(twoRoomLock().build(), LOCK_AIR, APERTURE_CAP);

        assertTrue(layout.resolved());
        assertEquals(LOCK, layout.lock().orElseThrow());
    }

    @Test
    @DisplayName("a controller touching no compartment says so")
    void noCompartmentIsNamed() {
        AirlockLayout layout = AirlockLayout.resolve(
                twoRoomLock().build(), new BlockCell(50, 50, 50), APERTURE_CAP);

        assertFalse(layout.resolved());
        assertEquals(AirlockStall.NO_COMPARTMENT, layout.stall());
        assertTrue(layout.lock().isEmpty());
    }

    @Test
    @DisplayName("an ordinary room with no door to space is not a lock")
    void anOrdinaryRoomIsNotALock() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.NOT_AN_AIRLOCK, layout.stall());
    }

    @Test
    @DisplayName("a room open to space with no way inward is not a lock either")
    void aRoomWithOnlyAnOuterDoorIsNotALock() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .doorAt(false, true, List.of(new BlockCell(-1, 0, 0)), LOCK)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.NOT_AN_AIRLOCK, layout.stall());
    }

    @Test
    @DisplayName("two doors to space is refused rather than resolved by id order")
    void twoOuterDoorsAreAmbiguous() {
        CompartmentPublishedView view = twoRoomLock()
                .doorAt(false, true, List.of(new BlockCell(-2, 0, 0)), LOCK)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.AMBIGUOUS_LAYOUT, layout.stall());
    }

    @Test
    @DisplayName("two doors inward is refused for the same reason")
    void twoInnerDoorsAreAmbiguous() {
        CompartmentPublishedView view = twoRoomLock()
                .doorAt(false, false, List.of(new BlockCell(2, 0, 0)), LOCK, OTHER)
                .room(OTHER, 64, new BlockCell(20, 0, 0))
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.AMBIGUOUS_LAYOUT, layout.stall());
    }

    @Test
    @DisplayName("a controller bolted between two locks is refused rather than picking one")
    void twoCandidateLocksAreAmbiguous() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(OTHER, 2, new BlockCell(0, 2, 0))
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .doorAt(false, true, List.of(new BlockCell(-1, 0, 0)), LOCK)
                .doorAt(false, false, List.of(new BlockCell(1, 2, 0)), OTHER, INTERIOR)
                .doorAt(false, true, List.of(new BlockCell(-1, 2, 0)), OTHER)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.AMBIGUOUS_LAYOUT, layout.stall());
    }

    @Test
    @DisplayName("an aperture wider than the cycle drives is reported, not driven")
    void aHangarDoorIsRefused() {
        List<BlockCell> wide = new ArrayList<>();
        for (int index = 0; index <= APERTURE_CAP; index++) {
            wide.add(new BlockCell(-1, 0, index));
        }
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .doorAt(false, true, wide, LOCK)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.APERTURE_TOO_WIDE, layout.stall(),
                "a hangar door is a different mistake from a second door, and says so");
        assertFalse(layout.resolved());
    }

    @Test
    @DisplayName("a layout nobody tried to resolve is not a resolved one")
    void unresolvedIsNotResolved() {
        AirlockLayout none = AirlockLayout.unresolved();

        assertFalse(none.resolved(), "no lock was named, so nothing was resolved");
        assertEquals(AirlockStall.NONE, none.stall(), "and nothing failed either");
        assertTrue(none.lock().isEmpty());
    }

    @Test
    @DisplayName("a door that touches three rooms is refused, not driven against two of them")
    void aThreeSidedDoorIsAmbiguous() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .room(OTHER, 64, new BlockCell(20, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR, OTHER)
                .doorAt(false, true, List.of(new BlockCell(-1, 0, 0)), LOCK)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.AMBIGUOUS_LAYOUT, layout.stall(),
                "the pump closes a gap between two rooms while the interlock judges all three; "
                        + "they never agree, and the cycle would equalise forever");
    }

    @Test
    @DisplayName("an exterior door that also joins another room is refused for the same reason")
    void anExteriorDoorWithASecondRoomIsAmbiguous() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .room(OTHER, 64, new BlockCell(20, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .doorAt(false, true, List.of(new BlockCell(-1, 0, 0)), LOCK, OTHER)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.AMBIGUOUS_LAYOUT, layout.stall());
    }

    @Test
    @DisplayName("a vent to space is not a door and does not make a room a lock")
    void aVentIsNotADoor() {
        CompartmentPublishedView view = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .vent(dev.voidcraft.model.atmosphere.ConnectionKind.VENT, 1, LOCK)
                .build();

        AirlockLayout layout = AirlockLayout.resolve(view, CONTROLLER, APERTURE_CAP);

        assertEquals(AirlockStall.NOT_AN_AIRLOCK, layout.stall());
    }

    @Test
    @DisplayName("the interior compartment is the door's other endpoint, not the lock")
    void theInteriorIsTheOtherEndpoint() {
        AirlockLayout layout =
                AirlockLayout.resolve(twoRoomLock().build(), CONTROLLER, APERTURE_CAP);
        CompartmentConnection inner = layout.interiorDoor().orElseThrow();

        assertTrue(inner.endpoints().contains(LOCK));
        assertEquals(INTERIOR, layout.interior().orElseThrow());
    }

    private static AtmosphereTopologyStub.Builder twoRoomLock() {
        return new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(LOCK, 2, LOCK_AIR)
                .room(INTERIOR, 64, new BlockCell(10, 0, 0))
                .doorAt(false, false, List.of(new BlockCell(1, 0, 0)), LOCK, INTERIOR)
                .doorAt(false, true, List.of(new BlockCell(-1, 0, 0)), LOCK);
    }
}

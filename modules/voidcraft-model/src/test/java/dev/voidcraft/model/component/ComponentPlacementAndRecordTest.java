package dev.voidcraft.model.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentPlacementTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    @DisplayName("a zero forward vector is refused")
    void zeroForwardIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComponentPlacement(new BlockCell(0, 0, 0), ModelVector.ZERO));
    }

    @Test
    @DisplayName("world position is derived through ShipFrame; a transform change moves it")
    void worldPositionFollowsTheShipFrame() {
        ComponentPlacement placement =
                new ComponentPlacement(new BlockCell(4, 8, 4), new ModelVector(1, 0, 0));
        ShipFrame identity = new ShipFrame(
                OVERWORLD, new ModelPoint(8, 8, 8), new WorldPoint(100, 70, 200), Rotation.IDENTITY, 1.0);
        ShipFrame rotated = new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(100, 70, 200),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                1.0);

        WorldPoint atIdentity = placement.toWorld(identity);
        WorldPoint atRotated = placement.toWorld(rotated);

        assertEquals(placement.cell(), new BlockCell(4, 8, 4));
        assertNotEquals(atIdentity, atRotated);
        assertEquals(identity.toWorld(placement.modelCentre()), atIdentity);
        assertEquals(rotated.toWorld(new ModelVector(1, 0, 0)), placement.forwardInWorld(rotated));
    }
}

class ComponentRecordTest {

    @Test
    @DisplayName("DESTROYED requires zero health; OPERATIONAL and DEGRADED require remaining health")
    void healthAndOperatingStateMustAgree() {
        ComponentHealth dead = new ComponentHealth(0, 10);
        ComponentHealth alive = new ComponentHealth(5, 10);
        assertThrows(IllegalArgumentException.class,
                () -> record(dead, ComponentOperatingState.OPERATIONAL));
        assertThrows(IllegalArgumentException.class,
                () -> record(dead, ComponentOperatingState.DEGRADED));
        assertThrows(IllegalArgumentException.class,
                () -> record(alive, ComponentOperatingState.DESTROYED));
        record(dead, ComponentOperatingState.DESTROYED);
        record(dead, ComponentOperatingState.INOPERATIVE);
        record(alive, ComponentOperatingState.OPERATIONAL);
    }

    private static ComponentRecord record(ComponentHealth health, ComponentOperatingState state) {
        return new ComponentRecord(
                new ComponentKey(1L),
                new ShipKey(1L),
                new ComponentTypeId("voidcraft", "test/marker"),
                ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                health,
                state,
                new ComponentRevision(1L),
                Optional.empty(),
                new TickStamp(0L),
                ComponentCause.FIXTURE);
    }
}

class ComponentFaultCodeTest {

    @Test
    @DisplayName("every component fault code declares a class, so none is a placeholder")
    void everyCodeHasAClass() {
        for (ComponentFaultCode code : ComponentFaultCode.values()) {
            org.junit.jupiter.api.Assertions.assertNotNull(code.faultClass(), code.name());
        }
        // Nine since Issue #271 added UNSUPPORTED_GRADE, which register and restore both produce.
        assertEquals(9, ComponentFaultCode.values().length);
    }
}

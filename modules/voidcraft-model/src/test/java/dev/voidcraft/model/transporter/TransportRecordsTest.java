package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Validation of the transporter records (ADR-0152 contracts). */
class TransportRecordsTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final UUID ALICE = UUID.randomUUID();

    private static ActorMove move(UUID actor) {
        TransportAnchor from = new TransportAnchor.Ship(new ShipKey(1), new ModelPoint(4.5, 2, 6.5));
        TransportAnchor to = new TransportAnchor.Ship(new ShipKey(2), new ModelPoint(5.5, 2, 8.5));
        return new ActorMove(actor, from, to, new WorldPoint(100, 64, 100), WorldVector.ZERO, SPACE, 90);
    }

    @Test
    @DisplayName("a relocation plan refuses to move the same passenger twice")
    void planMovesEachPassengerOnce() {
        TransportOperationId op = new TransportOperationId(UUID.randomUUID(), 0);
        RelocationPlan plan = new RelocationPlan(op, List.of(move(ALICE), move(UUID.randomUUID())), 32);
        assertEquals(2, plan.moves().size());
        assertThrows(IllegalArgumentException.class,
                () -> new RelocationPlan(op, List.of(move(ALICE), move(ALICE)), 32));
    }

    @Test
    @DisplayName("anchors and moves refuse non-finite coordinates")
    void finiteOnly() {
        assertThrows(IllegalArgumentException.class,
                () -> new TransportAnchor.Ship(new ShipKey(1), new ModelPoint(Double.NaN, 0, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> new TransportAnchor.World(SPACE, new WorldPoint(0, Double.POSITIVE_INFINITY, 0)));
        assertThrows(IllegalArgumentException.class, () -> new LandingSlot(
                new TransportAnchor.World(SPACE, WorldPoint.ORIGIN), Double.NaN));
    }

    @Test
    @DisplayName("ids know their epoch, so an id from an earlier boot is recognisably stale")
    void epochs() {
        TransportOperationId id = new TransportOperationId(UUID.randomUUID(), 4);
        assertTrue(id.isOf(4));
        assertFalse(id.isOf(5));
        assertThrows(IllegalArgumentException.class, () -> new TransportOperationId(UUID.randomUUID(), -1));
        assertThrows(IllegalArgumentException.class, () -> new PadTarget(new ShipKey(1), new ComponentKey(2), -1));
    }

    @Test
    @DisplayName("every fault has a lang key, and only passenger faults are not the installation's")
    void faults() {
        for (TransportFaultCode code : TransportFaultCode.values()) {
            assertTrue(code.translationKey().startsWith("voidcraft.transporter.fault."));
        }
        assertFalse(TransportFaultCode.ACTOR_DEAD.isInstallationFault());
        assertTrue(TransportFaultCode.SHIELD_BLOCKED_DESTINATION.isInstallationFault());
        TransportFault fault = TransportFault.atRegion(TransportFaultCode.SHIELD_RESTORED, ShieldRegion.PORT);
        assertEquals(Optional.of(ShieldRegion.PORT), fault.region());
        assertEquals(TransportFault.MAX_DETAIL,
                new TransportFault(TransportFaultCode.STALE_OPERATION, Optional.empty(), "x".repeat(500))
                        .detail().length());
    }
}

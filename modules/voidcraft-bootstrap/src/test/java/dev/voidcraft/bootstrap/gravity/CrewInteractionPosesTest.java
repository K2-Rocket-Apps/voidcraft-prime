package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CrewInteractionPosesTest {

    private static final UUID PLAYER = new UUID(1, 2);
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private static final ModelPoint START = new ModelPoint(30_000_010.5, 11, 30_000_008.5);
    private final CrewInteractionPoses poses = new CrewInteractionPoses();

    @Test
    void aClientCannotEstablishItsOwnBaselineEvenWithAMembershipCompatibleReport() {
        assertFalse(poses.accept(PLAYER, SHIP, START, 1));
        poses.seed(PLAYER, SHIP, START, 1);
        assertTrue(poses.fresh(PLAYER, SHIP, 1, 4).isEmpty(), "a server anchor awaits a fresh report");
        assertFalse(poses.accept(PLAYER, SHIP, feet(15), 2), "16m membership slack grants no console reach");
        assertEquals(START, poses.anchor(PLAYER, SHIP).orElseThrow());
    }

    @Test
    void normalWalkingAndJumpingStayFreshInTheShipsFrame() {
        poses.seed(PLAYER, SHIP, START, 1);
        for (int tick = 2; tick < 80; tick++) {
            ModelPoint next = new ModelPoint(START.x() + (tick - 1) * 0.3,
                    START.y() + Math.sin(tick * 0.2) * 0.5, START.z());
            assertTrue(poses.accept(PLAYER, SHIP, next, tick));
            assertEquals(next, poses.fresh(PLAYER, SHIP, tick, 4).orElseThrow());
        }
    }

    @Test
    void repeatedPacketsInOneTickCannotBuyAdditionalMovementOrRefreshARefusedPose() {
        poses.seed(PLAYER, SHIP, START, 1);
        assertTrue(poses.accept(PLAYER, SHIP, feet(1), 1));
        assertTrue(poses.accept(PLAYER, SHIP, feet(2), 1));
        assertFalse(poses.accept(PLAYER, SHIP, feet(3), 1));
        assertTrue(poses.fresh(PLAYER, SHIP, 1, 4).isEmpty());
        assertEquals(feet(2), poses.anchor(PLAYER, SHIP).orElseThrow());
        assertTrue(poses.accept(PLAYER, SHIP, feet(2.5), 2));
    }

    @Test
    void stalePosesAndReportsForAnotherShipOrEpochCannotAuthorizeInteraction() {
        poses.seed(PLAYER, SHIP, START, 1);
        assertTrue(poses.accept(PLAYER, SHIP, START, 1));
        assertTrue(poses.fresh(PLAYER, SHIP, 5, 4).isPresent());
        assertTrue(poses.fresh(PLAYER, SHIP, 6, 4).isEmpty());
        ShipHandle other = new ShipHandle(new ShipKey(2), ShipEpoch.INITIAL);
        ShipHandle reloaded = new ShipHandle(SHIP.ship(), SHIP.epoch().next());
        for (ShipHandle wrong : new ShipHandle[] {other, reloaded}) {
            assertFalse(poses.accept(PLAYER, wrong, START, 2));
            assertTrue(poses.fresh(PLAYER, wrong, 2, 4).isEmpty());
        }
    }

    @Test
    void aLongReportGapDoesNotAccumulateAnUnlimitedTeleportBudget() {
        poses.seed(PLAYER, SHIP, START, 1);
        assertFalse(poses.accept(PLAYER, SHIP, feet(10), 200));
        assertTrue(poses.fresh(PLAYER, SHIP, 200, 4).isEmpty());
    }

    @Test
    void teleportLifecycleAndDisconnectInvalidateTheOldAnchor() {
        for (int invalidation = 0; invalidation < 3; invalidation++) {
            poses.seed(PLAYER, SHIP, START, 1);
            assertTrue(poses.accept(PLAYER, SHIP, START, 1));
            if (invalidation == 0) {
                poses.forget(PLAYER);
            } else if (invalidation == 1) {
                poses.forgetShip(SHIP.ship());
            } else {
                poses.retain(Set.of());
            }
            assertFalse(poses.accept(PLAYER, SHIP, START, 2));
            assertTrue(poses.fresh(PLAYER, SHIP, 2, 4).isEmpty());
        }
        poses.seed(PLAYER, SHIP, feet(100), 3);
        assertFalse(poses.accept(PLAYER, SHIP, START, 4), "a pre-teleport report cannot restore old feet");
        assertTrue(poses.accept(PLAYER, SHIP, feet(100), 4));
    }

    private static ModelPoint feet(double xOffset) {
        return new ModelPoint(START.x() + xOffset, START.y(), START.z());
    }
}

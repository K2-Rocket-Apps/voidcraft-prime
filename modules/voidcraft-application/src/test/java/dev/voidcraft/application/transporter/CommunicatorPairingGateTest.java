package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.transporter.CommunicatorPairingGate.Input;
import dev.voidcraft.application.transporter.CommunicatorPairingGate.Refusal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pairing does not consult hull-field occupancy or compartment publication. Each case is one click's facts.
 */
class CommunicatorPairingGateTest {

    private static final ShipKey HOME = new ShipKey(7);
    private static final ShipKey OTHER = new ShipKey(8);

    @Test
    @DisplayName("a player already carried by the ship pairs on the first click, before any compartment exists")
    void pairsImmediatelyWithoutTopology() {
        assertTrue(CommunicatorPairingGate.refusal(ready(HOME, HOME, true, true)).isEmpty());
    }

    @Test
    @DisplayName("a moving ship is the same question: the live carrying ship, not a stored sample")
    void movingShipUsesTheSuppliedCarryingShip() {
        assertTrue(CommunicatorPairingGate.refusal(ready(HOME, HOME, true, true)).isEmpty());
    }

    @Test
    @DisplayName("a core that is not active yet is unavailable, which is not a permission refusal")
    void shipyardWithoutAnActiveShipIsUnavailable() {
        assertEquals(Refusal.SHIP_UNAVAILABLE, refuse(input(true, true, Optional.empty(), false, false,
                Optional.empty(), false)));
    }

    @Test
    @DisplayName("an active ship whose frame cannot be read is unavailable, not out of reach and not unregistered")
    void missingFrameIsUnavailable() {
        assertEquals(Refusal.SHIP_UNAVAILABLE, refuse(input(true, true, Optional.of(HOME), false, false,
                Optional.of(HOME), true)));
    }

    @Test
    @DisplayName("a world block that is not a ship is unregistered")
    void worldBlockIsUnregistered() {
        assertEquals(Refusal.SHIP_UNREGISTERED, refuse(input(true, false, Optional.empty(), false, false,
                Optional.empty(), false)));
    }

    @Test
    @DisplayName("a block that is not a core is an invalid interaction even when every other fact would pass")
    void notACore() {
        assertEquals(Refusal.INVALID_INTERACTION, refuse(input(false, true, Optional.of(HOME), true, true,
                Optional.of(HOME), true)));
    }

    @Test
    @DisplayName("a player outside the ship, or carried by another ship, is not aboard")
    void outsideOrOtherShip() {
        assertEquals(Refusal.NOT_ABOARD, refuse(ready(HOME, null, true, true)));
        assertEquals(Refusal.NOT_ABOARD, refuse(ready(HOME, OTHER, true, true)));
    }

    @Test
    @DisplayName("a forged core position fails reach even when the player is carried by that ship")
    void forgedPositionIsOutOfReach() {
        assertEquals(Refusal.OUT_OF_REACH, refuse(ready(HOME, HOME, false, true)));
    }

    @Test
    @DisplayName("an unauthorized or revoked player at the core is a permission refusal, not a presence one")
    void unauthorizedIsPermission() {
        assertEquals(Refusal.NOT_PERMITTED, refuse(ready(HOME, HOME, true, false)));
    }

    @Test
    @DisplayName("two ships: the core's ship and the carrying ship must be the same one")
    void twoShips() {
        assertEquals(Refusal.NOT_ABOARD, refuse(ready(OTHER, HOME, true, true)));
        assertTrue(CommunicatorPairingGate.refusal(ready(OTHER, OTHER, true, true)).isEmpty());
    }

    @Test
    @DisplayName("reach uses the frame's world point; the raw shipyard cell is farther than any interaction")
    void reachUsesWorldNotShipyard() {
        DimensionKey overworld = new DimensionKey("minecraft", "overworld");
        ModelPoint shipyard = new ModelPoint(-28_669_955.5, 64.5, 1_200.5);
        WorldPoint floating = new WorldPoint(2_000.5, 80.5, 2_000.5);
        ShipFrame frame = new ShipFrame(overworld, shipyard, floating, Rotation.IDENTITY, 1.0);
        WorldPoint eye = new WorldPoint(2_002.0, 80.5, 2_000.5);
        WorldPoint coreWorld = frame.toWorld(shipyard);
        double allowed = CommunicatorReach.allowedMetres(false);
        assertTrue(CommunicatorReach.within(eye, coreWorld, allowed));
        assertTrue(coreWorld.minus(eye).length() < allowed);
        WorldPoint rawShipyard = new WorldPoint(shipyard.x(), shipyard.y(), shipyard.z());
        assertEquals(false, CommunicatorReach.within(eye, rawShipyard, allowed));
    }

    @Test
    @DisplayName("survival reach accepts a face click and rejects a core ten metres off in world space")
    void survivalReachBounds() {
        WorldPoint eye = new WorldPoint(0, 64, 0);
        double allowed = CommunicatorReach.allowedMetres(false);
        assertTrue(CommunicatorReach.within(eye, new WorldPoint(4.5, 64, 0), allowed));
        assertEquals(false, CommunicatorReach.within(eye, new WorldPoint(10, 64, 0), allowed));
        assertEquals(false, CommunicatorReach.within(eye, new WorldPoint(0, 64, 0), -1));
    }

    private static Refusal refuse(Input input) {
        return CommunicatorPairingGate.refusal(input).orElseThrow();
    }

    private static Input ready(ShipKey core, ShipKey carrying, boolean reach, boolean permitted) {
        return input(true, true, Optional.of(core), true, reach,
                carrying == null ? Optional.empty() : Optional.of(carrying), permitted);
    }

    private static Input input(boolean core, boolean shipyard, Optional<ShipKey> active, boolean frame, boolean reach,
            Optional<ShipKey> carrying, boolean permitted) {
        return new Input(core, shipyard, active, frame, reach, carrying, permitted);
    }
}

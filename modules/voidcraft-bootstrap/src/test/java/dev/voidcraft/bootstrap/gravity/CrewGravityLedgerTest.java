package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0079: what each client has been told, recorded only once it went out. */
class CrewGravityLedgerTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final long SHIP = 42L;

    private final CrewGravityLedger ledger = new CrewGravityLedger();

    /** A client that receives, or does not, and remembers what it got. */
    private static final class Client implements CrewGravityLedger.Wire {
        boolean registered = true;
        final List<CrewGravityPacket.Payload> received = new ArrayList<>();
        final List<Boolean> announced = new ArrayList<>();

        @Override
        public boolean send(CrewGravityPacket.Payload payload) {
            if (registered) {
                received.add(payload);
            }
            return registered;
        }

        @Override
        public void announce(boolean held) {
            announced.add(held);
        }
    }

    @Test
    void aStateTheClientCouldNotReceiveIsOfferedAgainUntilItArrives() {
        Client joining = new Client();
        joining.registered = false;

        ledger.evaluated(PLAYER, Optional.of(SHIP), joining);
        ledger.evaluated(PLAYER, Optional.of(SHIP), joining);
        assertTrue(ledger.told(PLAYER).isEmpty(), "nothing went out, so nothing is recorded");
        assertTrue(joining.announced.isEmpty());

        joining.registered = true;
        ledger.evaluated(PLAYER, Optional.of(SHIP), joining);

        assertEquals(List.of(new CrewGravityPacket.Payload(true, SHIP)), joining.received);
        assertEquals(Optional.of(SHIP), ledger.told(PLAYER));
        assertEquals(List.of(true), joining.announced);
    }

    @Test
    void anUnchangedStateIsSentOnce() {
        Client client = new Client();
        for (int i = 0; i < 5; i++) {
            ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        }
        ledger.evaluated(PLAYER, Optional.empty(), client);

        assertEquals(List.of(new CrewGravityPacket.Payload(true, SHIP), CrewGravityPacket.Payload.RELEASED),
                client.received);
        assertEquals(List.of(true, false), client.announced);
    }

    @Test
    void fallDistanceIsForgivenOnlyOnceSettledOnADeck() {
        Client client = new Client();

        // A player dropping down a shaft is caught by one evaluation in the deck's last cells.
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        assertFalse(ledger.settled(PLAYER), "the evaluation that caught a fall does not forgive it");

        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        assertTrue(ledger.settled(PLAYER), "held twice running: standing on her deck");

        ledger.evaluated(PLAYER, Optional.empty(), client);
        assertFalse(ledger.settled(PLAYER));
    }

    @Test
    void aPlacementWhereTheFieldHoldsNamesThePointAndOneWhereItDoesNotLetsGoAtOnce() {
        Client client = new Client();
        ModelPoint pad = new ModelPoint(2.5, 2.05, -5.5);

        ledger.placed(PLAYER, SHIP, Optional.of(pad), client);
        assertEquals(new CrewGravityPacket.Payload(true, SHIP, Optional.of(pad)), client.received.get(0));
        assertEquals(Optional.of(SHIP), ledger.told(PLAYER));

        // Ridden on to a pad no live field reaches: the stale hold is released now, not an
        // evaluation later, or the client would re-board them at the world point the move named.
        ledger.placed(PLAYER, SHIP, Optional.empty(), client);
        assertEquals(CrewGravityPacket.Payload.RELEASED, client.received.get(1));
        assertTrue(ledger.told(PLAYER).isEmpty());
        assertEquals(List.of(true, false), client.announced);
    }

    @Test
    void aPlacementOfAnUnheldPlayerWhereNoFieldHoldsSendsNothing() {
        Client client = new Client();

        ledger.placed(PLAYER, SHIP, Optional.empty(), client);

        assertTrue(client.received.isEmpty());
        assertTrue(client.announced.isEmpty());
    }

    @Test
    void playersWhoLeaveAreForgotten() {
        Client client = new Client();
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);

        ledger.retain(Set.of());

        assertTrue(ledger.told(PLAYER).isEmpty());
        assertFalse(ledger.settled(PLAYER));
    }

    @Test
    void aCorrectionWithoutAFrameReleasesTheOldHoldAndReacquiresTheSameShipWhenItRecovers() {
        Client client = new Client();
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        assertTrue(ledger.settled(PLAYER));

        ledger.correctionFailed(PLAYER, client);
        assertTrue(ledger.told(PLAYER).isEmpty());
        assertFalse(ledger.settled(PLAYER));
        assertEquals(CrewGravityPacket.Payload.RELEASED, client.received.get(1));

        // While the frame remains unavailable, no new hold can be acquired or local pose authorized.
        ledger.evaluated(PLAYER, Optional.empty(), client);
        ledger.evaluated(PLAYER, Optional.empty(), client);
        assertEquals(2, client.received.size());

        // Recovery must send again despite the identical engine ID, making the Hook's new-hold branch run.
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        assertEquals(Optional.of(SHIP), ledger.told(PLAYER));
        assertEquals(new CrewGravityPacket.Payload(true, SHIP), client.received.get(2));
        assertFalse(ledger.settled(PLAYER), "the pre-correction settled state cannot survive recovery");
    }

    @Test
    void anUnsendableCorrectionReleaseCannotKeepTheAnchorlessAcquisitionAlive() {
        Client client = new Client();
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        client.registered = false;

        ledger.correctionFailed(PLAYER, client);
        assertTrue(ledger.told(PLAYER).isEmpty());
        ledger.evaluated(PLAYER, Optional.of(SHIP), client);
        assertTrue(ledger.told(PLAYER).isEmpty(), "an unsent reacquisition must be retried");

        client.registered = true;
        ModelPoint correctedFeet = new ModelPoint(8.5, 11, -3.5);
        ledger.placed(PLAYER, SHIP, Optional.of(correctedFeet), client);
        assertEquals(Optional.of(SHIP), ledger.told(PLAYER));
        assertEquals(new CrewGravityPacket.Payload(true, SHIP, Optional.of(correctedFeet)), client.received.get(1));
    }
}

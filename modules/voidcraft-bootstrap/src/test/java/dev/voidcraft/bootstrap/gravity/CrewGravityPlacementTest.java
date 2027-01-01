package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.bootstrap.gravity.CrewGravityHook.Standing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Final review 2, findings 1 and 7 (2026-12-28): a server placement's decision ({@link CrewGravityHook#place}, which
 * {@code CrewGravityHook.placed} calls) and the release it names, which the hook logs as {@code gravity released ...
 * from placement}; and the release a server move whose ship could not be read names.
 */
class CrewGravityPlacementTest {

    private static final long HERS = 41L;
    private static final long OTHER = 77L;
    private static final ModelPoint FEET = new ModelPoint(0.5, 65.0, 2.5);

    private final UUID pilot = UUID.randomUUID();
    private final CrewGravityLedger ledger = new CrewGravityLedger();
    private final List<CrewGravityPacket.Payload> sent = new ArrayList<>();
    private final CrewGravityLedger.Wire client = new CrewGravityLedger.Wire() {
        @Override
        public boolean send(CrewGravityPacket.Payload payload) {
            sent.add(payload);
            return true;
        }

        @Override
        public void announce(boolean held) {
        }
    };

    /** A connection whose every send fails: the player's client is told nothing. */
    private final CrewGravityLedger.Wire down = new CrewGravityLedger.Wire() {
        @Override
        public boolean send(CrewGravityPacket.Payload payload) {
            return false;
        }

        @Override
        public void announce(boolean held) {
        }
    };

    private void heldBy(long ship) {
        ledger.evaluated(pilot, Optional.of(ship), client);
        assertEquals(Optional.of(ship), ledger.told(pilot));
    }

    private CrewGravityHook.Placement place(long ship, Optional<Verdict> there, boolean readable) {
        return CrewGravityHook.place(ledger, pilot, ship, there, readable, FEET, client);
    }

    @Test
    void anAcknowledgmentAndItsPositionEchoCanRepeatTheSentPointWhileTheHullMoves() {
        WorldPoint sent = new WorldPoint(100, 70, 5);
        WorldPoint ahead = new WorldPoint(105, 70, 5);
        WorldPoint now = new WorldPoint(110, 70, 5);
        Standing waiting = Standing.placed(null, HERS, sent, 10).carried(ahead);
        assertTrue(waiting.waiting(HERS, sent, 11), "vanilla accepts the teleport at its original target");
        waiting = waiting.carried(now);
        assertTrue(waiting.waiting(HERS, sent, 12), "the automatic PosRot reply repeats that target");
        assertTrue(waiting.waiting(HERS, now, 12), "the server can still correct to the current deck");
        assertFalse(waiting.waiting(HERS, ahead, 12), "a different movement is not the echo");
        waiting = Standing.placed(waiting, HERS, now, 13);
        assertFalse(waiting.waiting(HERS, sent, 14), "the newer correction supersedes the old one");
        assertTrue(waiting.waiting(HERS, now, 14));
        assertFalse(waiting.waiting(HERS, now, 30), "repeated corrections cannot renew the wait");
    }

    @Test
    void aCorrectionRidesWithTheDeckOnlyWhileWaitingForAReport() {
        WorldPoint at = new WorldPoint(5, 70, 5);
        Standing waiting = Standing.placed(null, HERS, at, 10);
        for (int tick = 10; tick < 30; tick++) {
            waiting = Standing.placed(waiting, HERS, at, tick);
            assertTrue(waiting.waiting(HERS, at, tick));
            assertFalse(waiting.waiting(OTHER, at, tick));
            WorldPoint next = new WorldPoint(at.x() + 5, at.y(), at.z());
            assertFalse(waiting.waiting(HERS, next, tick), "a player who moved has left that spot");
            waiting = waiting.carried(next);
            at = next;
        }
        assertFalse(Standing.placed(waiting, HERS, at, 30).waiting(HERS, at, 30));
        assertTrue(Standing.placed(waiting, OTHER, at, 30).waiting(OTHER, at, 30));
    }

    @Test
    void aFieldThatHoldsThemThereKeepsThemAndTellsTheirClientWhere() {
        heldBy(HERS);
        CrewGravityHook.Placement placement = place(HERS, Optional.of(Verdict.HELD), true);
        assertTrue(placement.held());
        assertEquals(Optional.of(HERS), placement.before(), "who held them is read before the ledger changes");
        assertEquals(Optional.empty(), placement.release());
        assertEquals(new CrewGravityPacket.Payload(true, HERS, Optional.of(FEET)), sent.get(sent.size() - 1));
    }

    /**
     * Final review 3, note 1: what a placement reports is what it decided, not what the ledger holds once a send
     * failed. {@code placed} seeds a player's interaction poses only for one the field keeps.
     */
    @Test
    void aPlacementThatLetsGoSaysSoEvenWhenTheirClientCouldNotBeTold() {
        heldBy(HERS);
        CrewGravityHook.Placement placement = CrewGravityHook.place(ledger, pilot, HERS, Optional.of(Verdict.NO_FIELD),
                true, FEET, down);
        assertFalse(placement.held(), "her field does not keep them");
        assertTrue(ledger.held(pilot), "their client was not told, so the ledger still says it holds them");
        assertEquals(Optional.empty(), placement.release(),
                "nobody was let go yet: the next evaluation tells their client, and names the release");
    }

    @Test
    void aPlacementThatKeepsThemSaysSoEvenWhenTheirClientCouldNotBeTold() {
        CrewGravityHook.Placement placement = CrewGravityHook.place(ledger, pilot, HERS, Optional.of(Verdict.HELD),
                true, FEET, down);
        assertTrue(placement.held(), "her field keeps them");
        assertFalse(ledger.held(pilot), "their client was not told yet");
        assertEquals(Optional.empty(), placement.release());
    }

    @ParameterizedTest
    @EnumSource(value = Verdict.class, names = {"FRAME_UNAVAILABLE", "DECK_UNREADABLE", "POWER_UNKNOWN"})
    void herOwnCrewAreKeptWhereItIsOnlyNotKnownYet(Verdict unknown) {
        heldBy(HERS);
        CrewGravityHook.Placement placement = place(HERS, Optional.of(unknown), true);
        assertTrue(placement.held(), unknown + " is graced by the evaluations after it, not let go here");
        assertTrue(ledger.held(pilot));
    }

    @Test
    void aFieldThatDoesNotHoldThemLetsGoAndSaysWhy() {
        heldBy(HERS);
        assertEquals(Optional.of(CrewHoldDecision.Release.NO_FIELD), place(HERS, Optional.of(Verdict.NO_FIELD), true)
                .release());
        assertFalse(ledger.held(pilot));
        assertEquals(CrewGravityPacket.Payload.RELEASED, sent.get(sent.size() - 1));
        heldBy(HERS);
        assertEquals(Optional.of(CrewHoldDecision.Release.NO_DECK), place(HERS, Optional.of(Verdict.NO_DECK), true)
                .release());
    }

    /** Finding 7: an evaluation names another ship's answer OTHER_SHIP, and so does a placement. */
    @Test
    void anotherShipWhoseFieldIsNotKnownYetIsOtherShip() {
        heldBy(OTHER);
        CrewGravityHook.Placement placement = place(HERS, Optional.of(Verdict.POWER_UNKNOWN), true);
        assertFalse(placement.held(), "her grace is for her own crew");
        assertEquals(Optional.of(CrewHoldDecision.Release.OTHER_SHIP), placement.release());
        assertEquals(Optional.of(OTHER), placement.before(), "the release is of the ship that held them");
        CrewHoldDecision.Outcome evaluation = new CrewHoldDecision().decide(pilot, Optional.of(OTHER),
                CrewHoldDecision.Evaluation.judged(HERS, Verdict.POWER_UNKNOWN));
        assertEquals(placement.release(), evaluation.release(), "the placement and an evaluation agree");
    }

    @Test
    void anotherShipWhoseFieldHoldsThemTakesThemWithoutARelease() {
        heldBy(OTHER);
        CrewGravityHook.Placement placement = place(HERS, Optional.of(Verdict.HELD), true);
        assertTrue(placement.held());
        assertEquals(Optional.empty(), placement.release());
        assertEquals(Optional.of(HERS), ledger.told(pilot));
    }

    @Test
    void oneWhoCouldNotBeJudgedIsLetGoForTheirStateOrHerAbsence() {
        heldBy(HERS);
        assertEquals(Optional.of(CrewHoldDecision.Release.PLAYER_STATE), place(HERS, Optional.empty(), true)
                .release());
        heldBy(HERS);
        assertEquals(Optional.of(CrewHoldDecision.Release.SHIP_GONE), place(HERS, Optional.empty(), false)
                .release());
    }

    @Test
    void oneNoFieldHeldIsNotReleased() {
        CrewGravityHook.Placement placement = place(HERS, Optional.of(Verdict.NO_FIELD), true);
        assertFalse(placement.held());
        assertEquals(Optional.empty(), placement.release(), "nothing let go of them");
        assertEquals(Optional.empty(), placement.before());
    }

    @Test
    void aServerMoveWhoseShipCouldNotBeReadLetsGoOfTheShipThatHeldThem() {
        CrewHoldDecision decision = new CrewHoldDecision();
        assertEquals(Optional.empty(), CrewGravityHook.correctionFailed(ledger, decision, pilot, client),
                "nobody held them: nothing is said");
        heldBy(HERS);
        assertEquals(Optional.of(HERS), CrewGravityHook.correctionFailed(ledger, decision, pilot, client));
        assertFalse(ledger.held(pilot));
        assertEquals(CrewGravityPacket.Payload.RELEASED, sent.get(sent.size() - 1));
    }
}

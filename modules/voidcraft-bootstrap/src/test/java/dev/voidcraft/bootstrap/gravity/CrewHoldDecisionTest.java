package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.bootstrap.gravity.CrewHoldDecision.Evaluation;
import dev.voidcraft.bootstrap.gravity.CrewHoldDecision.Outcome;
import dev.voidcraft.bootstrap.gravity.CrewHoldDecision.Release;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Issue #513: a release names its cause, and a read that could not be made is waited out, but not for ever. */
class CrewHoldDecisionTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000513");
    private static final long SHIP = 7L;

    private final CrewHoldDecision decision = new CrewHoldDecision();

    @Test
    void aMissingLocalReportWaitsWithoutTreatingOldWorldCoordinatesAsDeparture() {
        for (int i = 0; i < CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            Outcome held = decision.decide(PLAYER, Optional.of(SHIP), Evaluation.awaitingPose(SHIP, Verdict.HELD));
            assertEquals(Optional.of(SHIP), held.holding());
            assertTrue(held.graced());
        }
        Outcome expired = decision.decide(PLAYER, Optional.of(SHIP), Evaluation.awaitingPose(SHIP, Verdict.HELD));
        assertEquals(Optional.of(Release.UNREADABLE), expired.release());
    }

    @Test
    void missingReportsStillHonorDestroyedFloorAndLostPowerImmediately() {
        assertEquals(Optional.of(Release.NO_DECK), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.awaitingPose(SHIP, Verdict.NO_DECK)).release());
        assertEquals(Optional.of(Release.NO_FIELD), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.awaitingPose(SHIP, Verdict.NO_FIELD)).release());
        assertTrue(decision.decide(PLAYER, Optional.empty(),
                Evaluation.awaitingPose(SHIP, Verdict.HELD)).holding().isEmpty());
    }

    @Test
    void aNewLocalReportEndsTheTransientStreak() {
        for (int i = 0; i < CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            decision.decide(PLAYER, Optional.of(SHIP), Evaluation.awaitingPose(SHIP, Verdict.HELD));
        }
        assertFalse(decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.judged(SHIP, Verdict.HELD)).graced());
        assertTrue(decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.awaitingPose(SHIP, Verdict.HELD)).graced());
    }

    @Test
    void whoTheServerMovesWithHerShipStaysHeldUntilHerFieldCanBeRead() {
        assertTrue(CrewHoldDecision.placed(Optional.empty(), SHIP, Verdict.HELD), "put into a field");
        assertTrue(CrewHoldDecision.placed(Optional.of(SHIP), SHIP, Verdict.HELD));
        assertTrue(CrewHoldDecision.placed(Optional.of(SHIP), SHIP, Verdict.FRAME_UNAVAILABLE),
                "a warp moved her this tick, and nothing of hers is worked out yet");
        assertFalse(CrewHoldDecision.placed(Optional.empty(), SHIP, Verdict.FRAME_UNAVAILABLE), "never held");
        assertFalse(CrewHoldDecision.placed(Optional.of(SHIP + 1), SHIP, Verdict.FRAME_UNAVAILABLE), "by another ship");
        assertFalse(CrewHoldDecision.placed(Optional.of(SHIP), SHIP, Verdict.NO_FIELD));
        assertFalse(CrewHoldDecision.placed(Optional.of(SHIP), SHIP, Verdict.NO_DECK));
    }

    @Test
    void aHeldVerdictHoldsHer() {
        Outcome outcome = decision.decide(PLAYER, Optional.empty(), Evaluation.judged(SHIP, Verdict.HELD));
        assertEquals(Optional.of(SHIP), outcome.holding());
        assertTrue(outcome.release().isEmpty());
    }

    @Test
    void anUnreadableDeckIsWaitedOutForTheGraceThenReleasedAsUnreadable() {
        for (int i = 1; i <= CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            Outcome kept = decision.decide(PLAYER, Optional.of(SHIP),
                    Evaluation.judged(SHIP, i % 2 == 0 ? Verdict.DECK_UNREADABLE : Verdict.FRAME_UNAVAILABLE));
            assertEquals(Optional.of(SHIP), kept.holding(), "evaluation " + i + " is inside the grace");
            assertTrue(kept.graced());
        }
        Outcome released = decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE));
        assertTrue(released.holding().isEmpty());
        assertEquals(Optional.of(Release.UNREADABLE), released.release());
    }

    @Test
    void aReadableAnswerRestartsTheGrace() {
        for (int i = 0; i < CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            decision.decide(PLAYER, Optional.of(SHIP), Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE));
        }
        decision.decide(PLAYER, Optional.of(SHIP), Evaluation.judged(SHIP, Verdict.HELD));
        Outcome kept = decision.decide(PLAYER, Optional.of(SHIP), Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE));
        assertEquals(Optional.of(SHIP), kept.holding());
    }

    @Test
    void confirmedAnswersReleaseAtOnceWithTheirCause() {
        assertEquals(Optional.of(Release.NO_DECK), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.judged(SHIP, Verdict.NO_DECK)).release(), "walked off her, or her floor is gone");
        assertEquals(Optional.of(Release.NO_FIELD), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.judged(SHIP, Verdict.NO_FIELD)).release(), "her generator lost power or was destroyed");
        assertEquals(Optional.of(Release.SHIP_GONE), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.none(Release.SHIP_GONE)).release());
        assertEquals(Optional.of(Release.PLAYER_STATE), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.none(Release.PLAYER_STATE)).release());
        assertEquals(Optional.of(Release.NOT_ABOARD), decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.none(Release.NOT_ABOARD)).release());
    }

    @Test
    void anUnreadableAnswerForAnotherShipIsNoHold() {
        Outcome outcome = decision.decide(PLAYER, Optional.of(SHIP),
                Evaluation.judged(SHIP + 1, Verdict.DECK_UNREADABLE));
        assertTrue(outcome.holding().isEmpty());
        assertEquals(Optional.of(Release.OTHER_SHIP), outcome.release());
    }

    @Test
    void someoneNeverHeldIsNotReleased() {
        Outcome outcome = decision.decide(PLAYER, Optional.empty(), Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE));
        assertTrue(outcome.holding().isEmpty());
        assertTrue(outcome.release().isEmpty());
        assertFalse(outcome.graced(), "the grace keeps a hold; it never makes one");
    }

    @Test
    void aPlayerWhoLeftForgetsTheirStreak() {
        for (int i = 0; i < CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            decision.decide(PLAYER, Optional.of(SHIP), Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE));
        }
        decision.retain(Set.of());
        assertTrue(decision.decide(PLAYER, Optional.of(SHIP), Evaluation.judged(SHIP, Verdict.DECK_UNREADABLE))
                .graced());
    }

    @Test
    void aSmallShipWithoutAGeneratorDoesNotHideTheFieldOfTheShipTheyStandOn() {
        Evaluation shuttle = Evaluation.judged(SHIP + 1, Verdict.NO_FIELD);
        Evaluation capital = Evaluation.judged(SHIP, Verdict.HELD);
        assertEquals(Optional.of(SHIP), Evaluation.nearShips(List.of(shuttle, capital)).flatMap(Evaluation::ship));
        assertEquals(Optional.of(SHIP), Evaluation.nearShips(List.of(Evaluation.judged(SHIP + 1, Verdict.NO_DECK),
                Evaluation.none(Release.SHIP_GONE), capital)).flatMap(Evaluation::ship));
    }

    @Test
    void theClosestShipThatHoldsThemWinsAndOneNotReadYetIsWaitedFor() {
        Evaluation shuttle = Evaluation.judged(SHIP + 1, Verdict.HELD);
        Evaluation loading = Evaluation.judged(SHIP + 2, Verdict.DECK_UNREADABLE);
        Evaluation capital = Evaluation.judged(SHIP, Verdict.HELD);
        assertEquals(Optional.of(shuttle), Evaluation.nearShips(List.of(shuttle, capital)));
        assertEquals(Optional.of(loading), Evaluation.nearShips(List.of(loading, capital)));
        Evaluation dark = Evaluation.judged(SHIP + 1, Verdict.NO_FIELD);
        assertEquals(Optional.of(dark), Evaluation.nearShips(List.of(dark, Evaluation.judged(SHIP, Verdict.NO_DECK))),
                "with no field at all, the closest ship says why");
        assertTrue(Evaluation.nearShips(List.of()).isEmpty());
    }
}

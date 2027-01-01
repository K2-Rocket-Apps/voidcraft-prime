package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.gravity.PlacementBoarding.Step;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Final review 2, finding 1 (2026-12-28): the placement a client carries ({@link PlacementBoarding.Pending}, which
 * {@code CrewGravityClient} keeps), driven as the client drives it: a payload naming the placement, then one
 * {@link PlacementBoarding.Pending#tick} a tick of travel while her transform is still the old one, then a boarding.
 */
class PlacementBoardingTest {

    private static final long HERS = 9L;
    private static final ModelPoint FEET = new ModelPoint(22.5, 16.0, 8.5);
    /** How far the warp put her from where the client still draws her (bugs8.log). */
    private static final double JUMPED = 2_780_147.0;
    private static final double THERE = 0.05;

    private final PlacementBoarding.Pending pending = new PlacementBoarding.Pending();

    private void placed() {
        pending.onPayload(true, HERS, Optional.of(FEET));
    }

    private void waitFor(int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            assertEquals(Step.WAIT, pending.tick(JUMPED), "held still where the server put them, tick " + tick);
        }
    }

    @Test
    void aPlacementWaitsForHerNewTransformKeepingWhereItIsThenBoardsThere() {
        placed();
        waitFor(6);
        assertEquals(Optional.of(FEET), pending.on(HERS), "kept through the wait");
        assertEquals(6, pending.waited());
        assertEquals(Step.BOARD, pending.tick(THERE));
        assertEquals(0, pending.waited());
        pending.spent();
        assertEquals(Optional.empty(), pending.on(HERS), "used up by the boarding");
    }

    @Test
    void aSecondPlacementWaitsAfreshFromNothing() {
        placed();
        waitFor(PlacementBoarding.WAIT_TICKS - 1);
        placed();
        assertEquals(0, pending.waited(), "a new placement is a new wait");
        waitFor(PlacementBoarding.WAIT_TICKS);
        assertEquals(Step.GIVE_UP, pending.tick(JUMPED));
    }

    @Test
    void theNextWarpOfASessionWaitsAsLongAsTheFirst() {
        placed();
        waitFor(PlacementBoarding.WAIT_TICKS);
        assertEquals(Step.GIVE_UP, pending.tick(JUMPED), "given up on after a second");
        assertEquals(Optional.empty(), pending.on(HERS), "and forgotten");
        placed();
        waitFor(PlacementBoarding.WAIT_TICKS);
        assertEquals(Step.GIVE_UP, pending.tick(JUMPED));
    }

    @Test
    void staleWarpCannotCarryThePlayerBeforeTheNewDeckLoads() {
        placed();
        assertEquals(true, pending.waitForShip(HERS));
        assertEquals(false, PlacementBoarding.canCarry(JUMPED));
        waitFor(6);
        assertEquals(true, PlacementBoarding.canCarry(THERE));
        assertEquals(Step.BOARD, pending.tick(THERE));
        assertEquals(true, pending.waitForDeck(HERS, false));
        assertEquals(Optional.of(FEET), pending.carried(HERS));
        assertEquals(false, pending.waitForDeck(HERS, true));
        pending.spent();
        assertEquals(Optional.empty(), pending.carried(HERS));
    }

    @Test
    void anIncompleteDeckIsNeverBoardedEvenAfterTheWaitExpires() {
        ModelPoint edge = new ModelPoint(15.9, 16, 8.5);
        for (int tick = 0; tick < 650; tick++) {
            pending.onPayload(true, HERS, Optional.of(edge));
            assertEquals(tick < 600 ? Step.WAIT : Step.GIVE_UP, pending.deck(HERS, false));
        }
        pending.spent();
        assertEquals(Step.GIVE_UP, pending.deck(HERS, false));
        assertEquals(Step.BOARD, pending.deck(HERS, true));
    }

    @Test
    void refreshingAWarpPlacementDoesNotRestartTheDeckWait() {
        placed();
        for (int tick = 0; tick < 600; tick++) {
            assertEquals(true, pending.waitForDeck(HERS, false));
            pending.onPayload(false, 0, Optional.empty());
            placed();
        }
        assertEquals(false, pending.waitForDeck(HERS, false));
        assertEquals(Optional.empty(), pending.carried(HERS));
        pending.forget();
        placed();
        assertEquals(true, pending.waitForDeck(HERS, false));
    }

    @Test
    void correctingAStaleTransformCannotHoldSomeoneForever() {
        placed();
        for (int tick = 0; tick < 600; tick++) {
            if (tick % 10 == 0) {
                pending.onTeleport();
                placed();
            }
            switch (tick % 3) {
                case 0 -> assertEquals(true, pending.waitForShip(HERS));
                case 1 -> assertEquals(Step.WAIT, pending.tick(JUMPED));
                default -> {
                    assertEquals(Step.BOARD, pending.tick(THERE));
                    assertEquals(true, pending.waitForDeck(HERS, false));
                }
            }
        }
        pending.onTeleport();
        placed();
        assertEquals(Step.GIVE_UP, pending.tick(JUMPED));
        assertEquals(Optional.empty(), pending.carried(HERS));
        assertEquals(Optional.empty(), pending.on(HERS));
    }

    @Test
    void aMoveOrAReleaseForgetsIt() {
        placed();
        waitFor(3);
        pending.onTeleport();
        assertEquals(Optional.empty(), pending.on(HERS), "a server move after it");
        assertEquals(0, pending.waited());
        placed();
        pending.onPayload(true, HERS, Optional.empty());
        assertEquals(Optional.of(FEET), pending.on(HERS), "still held, no new place: kept");
        pending.onPayload(false, 0L, Optional.empty());
        assertEquals(Optional.empty(), pending.on(HERS), "let go");
        placed();
        pending.forget();
        assertEquals(Optional.empty(), pending.on(HERS), "a disconnect");
    }

    @Test
    void aPlacementOnAnotherShipIsNotBoardedOnThisOne() {
        placed();
        assertEquals(Optional.empty(), pending.on(HERS + 1));
        assertEquals(Optional.of(FEET), pending.on(HERS));
    }
}

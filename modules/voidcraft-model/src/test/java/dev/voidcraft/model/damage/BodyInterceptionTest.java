package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class BodyInterceptionTest {

    @Test
    void aSmallShotStopsInTheFirstBody() {
        BodyInterception.Result result = BodyInterception.distribute(6, List.of(
                new BodyInterception.Body(2, 0.5, 34), new BodyInterception.Body(1, 0.2, 34)), 1.0);
        assertEquals(1, result.shares().size());
        assertEquals(1L, result.shares().get(0).body().id());
        assertEquals(6, result.shares().get(0).absorbed());
        assertTrue(result.stopped());
        assertEquals(0.2, result.stoppedAt());
    }

    @Test
    void aShipBeamKillsEachBodyInTurnAndConservesTheRest() {
        BodyInterception.Result result = BodyInterception.distribute(120, List.of(
                new BodyInterception.Body(1, 0.1, 34), new BodyInterception.Body(2, 0.3, 50)), 1.0);
        assertEquals(34, result.shares().get(0).absorbed());
        assertEquals(50, result.shares().get(1).absorbed());
        assertEquals(36, result.remaining());
        int total = result.remaining();
        for (BodyInterception.Share share : result.shares()) {
            total += share.absorbed();
        }
        assertEquals(120, total);
        assertFalse(result.stopped());
    }

    @Test
    void aBodyBehindTheCutoffIsNotReached() {
        BodyInterception.Result result = BodyInterception.distribute(120, List.of(
                new BodyInterception.Body(1, 0.6, 34)), 0.5);
        assertTrue(result.shares().isEmpty());
        assertEquals(120, result.remaining());
    }

    @Test
    void energyAndHealthConvertOnOneScale() {
        assertEquals(72.0f, PersonnelCombatTuning.healthFor(120), 1.0e-4f);
        assertEquals(13.2f, PersonnelCombatTuning.healthFor(22), 1.0e-4f);
        assertEquals(34, PersonnelCombatTuning.energyFor(20.0));
        assertEquals(1, PersonnelCombatTuning.energyFor(0.1));
        assertEquals(12.0, PersonnelCombatTuning.stunThreshold(20.0), 1.0e-9);
    }
}

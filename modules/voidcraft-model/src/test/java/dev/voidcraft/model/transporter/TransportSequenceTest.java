package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.transporter.LockQualityMath.Band;
import dev.voidcraft.model.transporter.TransportSequence.Inputs;
import dev.voidcraft.model.transporter.TransportSequence.Step;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The guards of the operation state machine, {@link TransportSequence} (plan section 4.4, ADR-0152 D2). */
class TransportSequenceTest {

    private static final TransportTimingProfile STANDARD = TransportTimingProfile.STANDARD;
    private static final Inputs READY = new Inputs(Band.STABLE, true, true, true, false);

    private static Step next(TransportStage stage, int tick, Inputs inputs) {
        return TransportSequence.next(stage, tick, STANDARD, inputs);
    }

    @Test
    @DisplayName("a whole standard sequence runs stage by stage to COMPLETED, committing exactly at tick 32")
    void wholeSequence() {
        TransportStage stage = TransportStage.LOCKING;
        stage = ((Step.Advance) next(stage, -1, READY)).next();
        assertEquals(TransportStage.LOCKED, stage);
        stage = ((Step.Advance) next(stage, -1, READY)).next();
        assertEquals(TransportStage.ENERGIZING, stage);
        int commitAt = -1;
        for (int tick = 0; tick <= 60; tick++) {
            Step step = next(stage, tick, READY);
            if (step instanceof Step.Advance advance) {
                stage = advance.next();
                if (stage == TransportStage.COMMIT) {
                    commitAt = tick;
                }
            }
            assertEquals(STANDARD.stageAt(tick), stage, "tick " + tick);
        }
        assertEquals(32, commitAt);
        assertEquals(TransportStage.COMPLETED, stage);
    }

    @Test
    @DisplayName("a lock needs to be stable to be held, unless the operation is an emergency recall")
    void lockGuards() {
        Inputs unstable = new Inputs(Band.UNSTABLE, true, true, true, false);
        Inputs unstableEmergency = new Inputs(Band.UNSTABLE, true, true, true, true);
        assertEquals(new Step.Stay(), next(TransportStage.LOCKING, -1, unstable));
        assertEquals(new Step.Advance(TransportStage.LOCKED), next(TransportStage.LOCKING, -1, unstableEmergency));
        assertEquals(new Step.Advance(TransportStage.LOCKING), next(TransportStage.LOCKED, -1, unstable));
        assertEquals(new Step.Advance(TransportStage.LOCKING),
                next(TransportStage.LOCKED, -1, new Inputs(Band.REFUSED, true, true, true, true)));
    }

    @Test
    @DisplayName("energize is offered only with a full capacitor, and taken only when requested")
    void energizeGuards() {
        Inputs empty = new Inputs(Band.STABLE, false, true, true, false);
        assertFalse(TransportSequence.energizeOffered(empty));
        assertEquals(new Step.Stay(), next(TransportStage.LOCKED, -1, empty));
        Inputs notRequested = new Inputs(Band.STABLE, true, false, true, false);
        assertTrue(TransportSequence.energizeOffered(notRequested));
        assertEquals(new Step.Stay(), next(TransportStage.LOCKED, -1, notRequested));
    }

    @Test
    @DisplayName("no journal acknowledgement by tick 28 aborts before the commit; with it, the commit waits for 32")
    void journalDeadline() {
        Inputs noAck = new Inputs(Band.STABLE, true, true, false, false);
        assertEquals(new Step.Stay(), next(TransportStage.DEMATERIALIZING, 27, noAck));
        assertEquals(new Step.Abort(TransportFaultCode.JOURNAL_NOT_DURABLE),
                next(TransportStage.DEMATERIALIZING, 28, noAck));
        assertEquals(new Step.Stay(), next(TransportStage.DEMATERIALIZING, 31, READY));
        assertEquals(new Step.Advance(TransportStage.COMMIT), next(TransportStage.DEMATERIALIZING, 32, READY));
    }

    @Test
    @DisplayName("terminal stages stay put")
    void terminal() {
        assertEquals(new Step.Stay(), next(TransportStage.COMPLETED, 99, READY));
        assertEquals(new Step.Stay(), next(TransportStage.CANCELLED, 99, READY));
    }

    @Test
    @DisplayName("cooldown starts after every completion and after a cancel that spent capacitor energy, not before")
    void cooldownRule() {
        assertTrue(TransportSequence.startsCooldown(TransportStage.COMPLETING, TransportStage.COMPLETED));
        assertTrue(TransportSequence.startsCooldown(TransportStage.ENERGIZING, TransportStage.CANCELLED));
        assertTrue(TransportSequence.startsCooldown(TransportStage.DEMATERIALIZING, TransportStage.CANCELLED));
        assertFalse(TransportSequence.startsCooldown(TransportStage.LOCKED, TransportStage.CANCELLED));
        assertFalse(TransportSequence.startsCooldown(TransportStage.TARGETING, TransportStage.CANCELLED));
    }
}

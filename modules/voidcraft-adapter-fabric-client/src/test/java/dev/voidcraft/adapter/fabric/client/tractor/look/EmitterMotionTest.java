package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterMotion.Told;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import org.junit.jupiter.api.Test;

/** An emitter from one thing the server says of it to the next: nothing about it may jump. */
class EmitterMotionTest {

    private static final double FRAME = 1.0 / 60.0;

    private static Told told(TractorEmitterPhase phase, double progress) {
        return new Told(phase, progress, false, 0.0, 100.0);
    }

    @Test
    void anOpenEmitterFirstSeenIsAlreadyOpen() {
        EmitterMotion motion = new EmitterMotion();
        GravitonPose.State state = motion.at(told(TractorEmitterPhase.READY, 1.0), 50.0);
        assertEquals(1.0, state.open());
        assertTrue(state.sinceOpened() < 0.0, "it does not open again");
    }

    @Test
    void bootingOpensItAsFarAsTheServerSays() {
        EmitterMotion motion = new EmitterMotion();
        GravitonPose.State half = motion.at(told(TractorEmitterPhase.BOOTING, 0.5), 10.0);
        assertEquals(0.9, half.sinceOpened(), 1e-9, "half of the page's 1.8 s, however long the boot takes");
        assertEquals(1.0, half.open());
    }

    @Test
    void foldingBeginsWhereItStood() {
        EmitterMotion motion = new EmitterMotion();
        motion.at(told(TractorEmitterPhase.BOOTING, 0.4), 10.0);
        GravitonPose.State state = motion.at(told(TractorEmitterPhase.CLOSING, 0.0), 10.0 + FRAME);
        assertEquals(0.4, state.open(), 0.05, "it was 0.4 open");
        assertEquals(0.2, motion.at(told(TractorEmitterPhase.CLOSING, 0.5), 11.0).open(), 0.03, "half way down");
        assertEquals(0.0, motion.at(told(TractorEmitterPhase.CLOSING, 1.0), 12.0).open(), 1e-9);
    }

    @Test
    void whenTheServerForgetsItItFoldsInsteadOfVanishing() {
        EmitterMotion motion = new EmitterMotion();
        double now = 10.0;
        motion.at(told(TractorEmitterPhase.HOLDING, 1.0), now);
        double before = 1.0;
        for (int i = 0; i < 150; i++) {
            now += FRAME;
            double open = motion.at(told(TractorEmitterPhase.COLD, 1.0), now).open();
            assertTrue(open <= before && before - open < 0.02, "from " + before + " to " + open);
            before = open;
        }
        assertEquals(0.0, before, 1e-9);
    }

    @Test
    void aTripIsThePagesTrip() {
        EmitterMotion motion = new EmitterMotion();
        motion.at(told(TractorEmitterPhase.HOLDING, 1.0), 20.0);
        GravitonPose.State first = motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 20.1);
        assertEquals(0.0, first.sinceTripped(), 1e-9);
        assertFalse(first.beam());
        GravitonPose.State thrown = motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 20.2);
        assertEquals(1.0 + 0.3 * Math.exp(-0.5) * Math.sin(0.9), thrown.open(), 1e-9);
        assertEquals(1.0, motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 22.4).open(), 1e-4);
        assertEquals(0.0, motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 24.0).open(), 1e-9);
    }

    @Test
    void aFoldedEmitterThatTripsOrLosesPowerStaysFolded() {
        for (TractorEmitterPhase phase : new TractorEmitterPhase[] {TractorEmitterPhase.TRIPPED,
            TractorEmitterPhase.NO_POWER}) {
            EmitterMotion motion = new EmitterMotion();
            motion.at(told(TractorEmitterPhase.COLD, 1.0), 5.0);
            assertEquals(0.0, motion.at(told(phase, 1.0), 5.1).open(), 1e-9, phase.name());
        }
    }

    @Test
    void withoutPowerItStuttersThenSinksShutInTheDark() {
        EmitterMotion motion = new EmitterMotion();
        motion.at(told(TractorEmitterPhase.HOLDING, 1.0), 30.0);
        motion.at(told(TractorEmitterPhase.NO_POWER, 1.0), 30.0 + FRAME);
        GravitonPose.State early = motion.at(told(TractorEmitterPhase.NO_POWER, 1.0), 30.5);
        assertTrue(early.noPower());
        assertEquals(1.0, early.open(), 1e-9);
        assertTrue(early.flicker() == 0.15 || early.flicker() == 0.5, "" + early.flicker());
        GravitonPose.State late = motion.at(told(TractorEmitterPhase.NO_POWER, 1.0), 34.0);
        assertEquals(0.06, late.flicker());
        assertEquals(0.0, late.open(), 1e-9);
    }

    @Test
    void theRingNeverJumpsWhenItsSpeedDoes() {
        EmitterMotion motion = new EmitterMotion();
        double now = 100.0;
        motion.at(told(TractorEmitterPhase.READY, 1.0), now);
        double before = motion.turned();
        for (int i = 0; i < 400; i++) {
            now += FRAME;
            motion.at(told(i < 100 ? TractorEmitterPhase.READY : i < 300 ? TractorEmitterPhase.CHARGING
                    : TractorEmitterPhase.HOLDING, (i - 100) / 200.0), now);
            double step = motion.turned() - before;
            assertTrue(step > 0.0 && step <= 17.0 * FRAME + 1e-9, "step " + step + " at " + i);
            before = motion.turned();
        }
    }

    @Test
    void strainAndHeatGlideBetweenTheServersSteps() {
        EmitterMotion motion = new EmitterMotion();
        motion.at(new Told(TractorEmitterPhase.HOLDING, 1.0, false, 0.2, 300.0), 10.0);
        GravitonPose.State next = motion.at(new Told(TractorEmitterPhase.HOLDING, 1.0, false, 0.6, 700.0),
                10.0 + FRAME);
        assertTrue(next.strain() > 0.2 && next.strain() < 0.3, "" + next.strain());
        assertTrue(next.heat() > 300.0 && next.heat() < 400.0, "" + next.heat());
        assertEquals(0.6, motion.at(new Told(TractorEmitterPhase.HOLDING, 1.0, false, 0.6, 700.0), 12.0).strain(),
                0.01);
    }

    /** A viewer who asked for no flashes gets no stutter of the lights. */
    @Test
    void calmHoldsTheLightsStill() {
        EmitterMotion motion = new EmitterMotion();
        motion.at(told(TractorEmitterPhase.HOLDING, 1.0), 30.0);
        motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 30.0);
        for (int i = 0; i < 24; i++) {
            assertEquals(1.0, EmitterMotion.calm(motion.at(told(TractorEmitterPhase.TRIPPED, 1.0), 30.0 + i * FRAME))
                    .flicker(), 1e-9);
        }
    }
}

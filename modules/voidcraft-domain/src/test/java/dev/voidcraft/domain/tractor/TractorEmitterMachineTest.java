package dev.voidcraft.domain.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorEmitterMachine.Signal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorCycleTiming;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's emitter cycle, rule by rule, on the standard class's timing. */
class TractorEmitterMachineTest {

    private static final TractorCycleTiming T = TractorCycleTiming.STANDARD;
    private static final ShipKey HER = new ShipKey(2);
    private static final ShipKey OTHER = new ShipKey(3);
    private static final double SERVED = Double.NaN;

    /** Ticks the machine from {@code from} up to and including {@code to}; returns the last signal. */
    private static Signal run(TractorEmitterMachine m, long from, long to) {
        Signal last = Signal.NONE;
        for (long t = from; t <= to; t++) {
            last = m.tick(t, 1.0, 0.0, false);
            if (last != Signal.NONE && t < to) {
                return last;
            }
        }
        return last;
    }

    @Test
    @DisplayName("a cold press boots 1.8 s, charges 1.2 s, and fires 3.0 s after the press")
    void coldStart() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        assertEquals(60, T.coldStartTicks(), "1.8 s + 1.2 s");
        assertEquals(Signal.BOOT_STARTED, m.engage(TractorMode.HOLD, false, HER, 0));
        assertEquals(TractorEmitterPhase.BOOTING, m.phase());
        assertEquals(36, m.phaseTicks());
        assertEquals(Signal.NONE, run(m, 1, 35));
        assertEquals(0.5, m.progress(18), 1e-9);
        assertEquals(Signal.CHARGE_STARTED, m.tick(36, 1.0, 0.0, false));
        assertEquals(TractorEmitterPhase.CHARGING, m.phase());
        assertFalse(m.quick());
        assertEquals(Signal.NONE, run(m, 37, 59));
        assertEquals(Signal.FIRE, m.tick(60, 1.0, 0.0, false), "fires on tick 60");
        m.latched(10, 60);
        assertEquals(TractorEmitterPhase.LATCHING, m.phase());
        assertEquals(T.reachTicks() + 10, m.phaseTicks(), "the beam's reach, then the force ramp");
        assertEquals(Signal.NONE, m.tick(60 + T.reachTicks() + 10, 1.0, 0.0, false));
        assertEquals(TractorEmitterPhase.HOLDING, m.phase());
    }

    @Test
    @DisplayName("a standby still opening that is called with the hull held charges quick once it is open")
    void bootingStandbyCalledChargesQuick() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        assertEquals(Signal.BOOT_STARTED, m.arm(0));
        assertEquals(Signal.NONE, m.engage(TractorMode.HOLD, true, HER, 10), "it is opening already");
        assertEquals(Signal.NONE, run(m, 11, 35));
        assertEquals(Signal.CHARGE_STARTED, m.tick(36, 1.0, 0.0, false));
        assertTrue(m.quick(), "the ship holds the hull: a quick charge");
        assertEquals(T.quickTicks(), m.phaseTicks());
    }

    @Test
    @DisplayName("a quick start (a hull held or lost in the last 5 s) charges 1.0 s with no boot")
    void quickStart() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        assertEquals(Signal.CHARGE_STARTED, m.engage(TractorMode.PULL, true, HER, 0));
        assertTrue(m.quick());
        assertEquals(20, m.phaseTicks());
        assertEquals(Signal.NONE, run(m, 1, 19));
        assertEquals(Signal.FIRE, m.tick(20, 1.0, 0.0, false));
        assertEquals(TractorMode.PULL, m.orderMode());
    }

    @Test
    @DisplayName("Arm opens and waits READY; a press from READY only charges")
    void armThenEngage() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        assertEquals(Signal.BOOT_STARTED, m.arm(0));
        assertEquals(Signal.NONE, run(m, 1, 36));
        assertEquals(TractorEmitterPhase.READY, m.phase());
        assertEquals(Signal.NONE, run(m, 37, 500), "READY waits as long as it is armed");
        assertEquals(TractorEmitterPhase.READY, m.phase());
        assertEquals(Signal.CHARGE_STARTED, m.engage(TractorMode.HOLD, false, HER, 500));
        assertEquals(24, m.phaseTicks());
        assertEquals(Signal.FIRE, run(m, 501, 524));
    }

    @Test
    @DisplayName("Disarm half way through a boot folds back from where the arms are; a press while closing reopens")
    void disarmAndReopen() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.arm(0);
        run(m, 1, 18);
        m.disarm(false, 18);
        assertEquals(TractorEmitterPhase.CLOSING, m.phase());
        assertEquals(0.5, m.progress(18), 1e-9, "half open folds from half way");
        run(m, 19, 24);
        double closed = m.progress(24);
        assertEquals(Signal.BOOT_STARTED, m.engage(TractorMode.HOLD, false, HER, 24));
        assertEquals(TractorEmitterPhase.BOOTING, m.phase());
        assertEquals(1.0 - closed, m.progress(24), 0.03, "reopens from where the arms are");
    }

    @Test
    @DisplayName("Stay armed keeps an emitter READY when it is disarmed or its charge is cancelled")
    void stayArmed() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.arm(0);
        run(m, 1, 36);
        m.disarm(true, 40);
        assertEquals(TractorEmitterPhase.READY, m.phase());
        m.engage(TractorMode.HOLD, false, HER, 41);
        m.cancel(true, 45);
        assertEquals(TractorEmitterPhase.READY, m.phase());
        m.engage(TractorMode.HOLD, false, HER, 46);
        m.cancel(false, 50);
        assertEquals(TractorEmitterPhase.CLOSING, m.phase(), "unarmed, a cancelled charge folds");
    }

    @Test
    @DisplayName("a beam that ends warms for 5 s; the same hull re-latches at once, once per 10 s")
    void warmReLatch() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        run(m, 1, 20);
        m.latched(0, 20);
        m.linkEnded(TractorFaultCode.OVERSTRAINED, HER, TractorMode.HOLD, 100);
        assertEquals(TractorEmitterPhase.WARM, m.phase());
        assertEquals(TractorTuning.WARM_TICKS, m.phaseTicks());
        assertEquals(Optional.of(HER), m.warmTarget());
        assertFalse(m.warmReLatchAllowed(OTHER, 110), "another hull charges");
        assertTrue(m.warmReLatchAllowed(HER, 110));
        assertEquals(Signal.FIRE, m.engage(TractorMode.HOLD, true, HER, 110), "no charge");
        m.latched(0, 110);
        m.linkEnded(TractorFaultCode.OVERSTRAINED, HER, TractorMode.HOLD, 150);
        assertFalse(m.warmReLatchAllowed(HER, 160), "the second within 10 s charges");
        assertEquals(Signal.CHARGE_STARTED, m.engage(TractorMode.HOLD, true, HER, 160));
        assertTrue(m.quick(), "from WARM it is the quick charge");
    }

    @Test
    @DisplayName("WARM runs out to CLOSING, then COLD, and the machine is FOLDED")
    void warmFolds() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        run(m, 1, 20);
        m.latched(0, 20);
        m.linkEnded(TractorFaultCode.RELEASED_BY_CREW, HER, TractorMode.HOLD, 30);
        assertEquals(Signal.NONE, run(m, 31, 30 + TractorTuning.WARM_TICKS));
        assertEquals(TractorEmitterPhase.CLOSING, m.phase());
        assertEquals(Signal.FOLDED, run(m, 131, 131 + T.closingTicks()));
        assertTrue(m.idle());
    }

    @Test
    @DisplayName("a hull gone or a ship's lifecycle leaves the warm field with no hull to re-latch to")
    void warmWithNoHull() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        run(m, 1, 20);
        m.latched(0, 20);
        m.linkEnded(TractorFaultCode.TARGET_GONE, HER, TractorMode.HOLD, 30);
        assertEquals(TractorEmitterPhase.WARM, m.phase());
        assertEquals(Optional.empty(), m.warmTarget());
        assertFalse(m.warmReLatchAllowed(HER, 31));
    }

    @Test
    @DisplayName("auto re-latch answers the five ends it is for, with its switch on, once per 10 s")
    void autoReLatch() {
        for (TractorFaultCode code : TractorFaultCode.values()) {
            TractorEmitterMachine m = new TractorEmitterMachine(T);
            m.engage(TractorMode.HOLD, true, HER, 0);
            run(m, 1, 20);
            m.latched(0, 20);
            m.linkEnded(code, HER, TractorMode.HOLD, 400);
            boolean expected = TractorEmitterMachine.AUTO_REASONS.contains(code);
            assertEquals(expected, m.autoReLatchDue(true, 401), code.name());
            assertFalse(m.autoReLatchDue(false, 401), code + " with the switch off");
        }
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        run(m, 1, 20);
        m.latched(0, 20);
        m.linkEnded(TractorFaultCode.OUT_OF_RANGE, HER, TractorMode.HOLD, 400);
        m.reLatchWarm(401, true);
        m.latched(0, 401);
        m.linkEnded(TractorFaultCode.OUT_OF_RANGE, HER, TractorMode.HOLD, 450);
        assertFalse(m.autoReLatchDue(true, 451), "not twice in 10 s");
    }

    @Test
    @DisplayName("an overheat trips it; it stays locked until its heat is down to 300, then is cold")
    void tripLockout() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        run(m, 1, 20);
        m.latched(0, 20);
        m.linkEnded(TractorFaultCode.EMITTER_OVERHEATED, HER, TractorMode.HOLD, 30);
        assertEquals(TractorEmitterPhase.TRIPPED, m.phase());
        assertEquals(Optional.of(TractorFaultCode.EMITTER_OVERHEATED), m.engageRefusal());
        assertThrows(IllegalStateException.class, () -> m.engage(TractorMode.HOLD, false, HER, 31));
        assertEquals(Signal.NONE, m.tick(40, 1.0, 301.0, false));
        assertEquals(TractorEmitterPhase.TRIPPED, m.phase());
        assertEquals(Signal.TRIP_CLEARED, m.tick(41, 1.0, TractorTuning.TRIP_RESET_HEAT, false));
        assertEquals(TractorEmitterPhase.COLD, m.phase());
    }

    @Test
    @DisplayName("a second under a quarter of its draw loses power; a second served brings it back cold")
    void noPower() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, false, HER, 0);
        for (int t = 1; t < TractorEmitterMachine.POWER_TICKS; t++) {
            assertEquals(Signal.NONE, m.tick(t, 0.1, 0.0, false));
        }
        assertEquals(Signal.POWER_LOST, m.tick(TractorEmitterMachine.POWER_TICKS, 0.1, 0.0, false));
        assertEquals(TractorEmitterPhase.NO_POWER, m.phase());
        assertFalse(m.ordered(), "the order is lost");
        assertEquals(Optional.of(TractorFaultCode.POWER_LOST), m.engageRefusal());
        for (int t = 21; t < 40; t++) {
            assertEquals(Signal.NONE, m.tick(t, 1.0, 0.0, false));
        }
        assertEquals(Signal.POWER_BACK, m.tick(40, 1.0, 0.0, false));
        assertEquals(TractorEmitterPhase.COLD, m.phase());
    }

    @Test
    @DisplayName("a brownout shorter than a second does not lose power, and NaN (nothing declared) counts as served")
    void shortBrownout() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, false, HER, 0);
        for (int t = 1; t < 15; t++) {
            m.tick(t, 0.1, 0.0, false);
        }
        m.tick(15, SERVED, 0.0, false);
        for (int t = 16; t < 30; t++) {
            m.tick(t, 0.1, 0.0, false);
        }
        assertEquals(TractorEmitterPhase.BOOTING, m.phase());
    }

    @Test
    @DisplayName("a charge held for the sync latch waits full, and fires the tick it is let go")
    void syncHold() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.engage(TractorMode.HOLD, true, HER, 0);
        m.holdForSync(true);
        assertEquals(Signal.NONE, run(m, 1, 30));
        assertTrue(m.charged(30));
        assertTrue(m.syncHolding());
        m.holdForSync(false);
        assertEquals(Signal.FIRE, m.tick(31, 1.0, 0.0, false));
    }

    @Test
    @DisplayName("switched off it is OFFLINE and refuses; switched on it is cold")
    void powerSwitch() {
        TractorEmitterMachine m = new TractorEmitterMachine(T);
        m.arm(0);
        m.power(false, 5);
        assertEquals(TractorEmitterPhase.OFFLINE, m.phase());
        assertEquals(Optional.of(TractorFaultCode.EMITTER_OFFLINE), m.engageRefusal());
        assertFalse(m.armed());
        m.power(true, 6);
        assertEquals(TractorEmitterPhase.COLD, m.phase());
    }

    @Test
    @DisplayName("a save restores cold, tripped while its heat still locks it, or offline when switched off")
    void restored() {
        assertEquals(TractorEmitterPhase.TRIPPED, TractorEmitterMachine.restored(T, true, 500, false, 0).phase());
        assertEquals(TractorEmitterPhase.COLD, TractorEmitterMachine.restored(T, true, 200, false, 0).phase());
        assertEquals(TractorEmitterPhase.OFFLINE, TractorEmitterMachine.restored(T, false, 0, true, 0).phase());
        assertEquals(TractorEmitterPhase.COLD, TractorEmitterMachine.restored(T, false, 0, false, 0).phase());
    }

    @Test
    @DisplayName("every class's cold start is its boot and charge; the standard is the owner's 1.8 s + 1.2 s")
    void classTimings() {
        assertEquals(36, TractorTuning.STANDARD.cycle().bootTicks());
        assertEquals(24, TractorTuning.STANDARD.cycle().chargeTicks());
        assertTrue(TractorTuning.LIGHT.cycle().coldStartTicks() < TractorTuning.STANDARD.cycle().coldStartTicks());
        assertTrue(TractorTuning.CAPITAL.cycle().coldStartTicks() > TractorTuning.STANDARD.cycle().coldStartTicks());
        assertTrue(TractorTuning.STRATEGIC.cycle().coldStartTicks()
                > TractorTuning.SUPERCAPITAL.cycle().coldStartTicks());
    }
}

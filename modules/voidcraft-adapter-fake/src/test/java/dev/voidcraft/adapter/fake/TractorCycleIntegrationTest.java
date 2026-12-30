package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.tractor.TractorCycleTiming;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's emitter cycle driven through the real system on two fake ships 30 m apart. */
class TractorCycleIntegrationTest {

    private static TractorEmitterSample sample(TractorWorld rig) {
        return rig.tractors.emitterSamples(rig.source, rig.world.tick()).get(0);
    }

    private static int untilLinked(TractorWorld rig, int limit) {
        for (int tick = 1; tick <= limit; tick++) {
            rig.tick();
            if (rig.tractors.linkCount() > 0) {
                return tick;
            }
        }
        throw new AssertionError("no latch in " + limit + " ticks: " + sample(rig));
    }

    @Test
    @DisplayName("a cold press boots, charges and latches 3 s later; the group hears BOOT_START, CHARGE_START, LATCH")
    void coldPressTakesThreeSeconds() {
        TractorWorld rig = new TractorWorld();
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        assertTrue(rig.command(TractorMode.HOLD).isApplied());
        rig.tick();
        assertEquals(TractorEmitterPhase.BOOTING, sample(rig).phase(), "the hull is acquired, the emitter boots");
        assertEquals(TractorCycleTiming.STANDARD.bootTicks(), sample(rig).phaseTicks());
        int latched = 1 + untilLinked(rig, 200);
        int cold = TractorCycleTiming.STANDARD.coldStartTicks();
        assertTrue(latched >= cold && latched <= cold + 2, "latched on tick " + latched + ", cold start " + cold);
        List<TractorGroupEventKind> kinds = heard.stream().map(TractorGroupEvent::kind).toList();
        assertEquals(List.of(TractorGroupEventKind.BOOT_START, TractorGroupEventKind.CHARGE_START,
                TractorGroupEventKind.LATCH), kinds);
        assertEquals(TractorCycleTiming.STANDARD.bootTicks(), heard.get(0).durationTicks());
        assertEquals(TractorCycleTiming.STANDARD.chargeTicks(), heard.get(1).durationTicks());
        assertEquals(Optional.of(rig.target), heard.get(0).target(), "the camera knows the hull from the boot");
        assertEquals(TractorEmitterPhase.LATCHING, sample(rig).phase());
        rig.ticks(60);
        assertEquals(TractorEmitterPhase.HOLDING, sample(rig).phase());
    }

    @Test
    @DisplayName("charging, the emitter warms; holding nothing, a charge cancelled by release folds it")
    void releaseWhileCharging() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.PULL);
        rig.ticks(40);
        assertEquals(TractorEmitterPhase.CHARGING, sample(rig).phase());
        assertTrue(sample(rig).heat() > 0, "charging heats it");
        rig.command(TractorMode.RELEASE);
        rig.tick();
        assertEquals(TractorEmitterPhase.CLOSING, sample(rig).phase());
        rig.ticks(TractorCycleTiming.STANDARD.closingTicks() + 1);
        assertEquals(TractorEmitterPhase.COLD, sample(rig).phase());
        assertEquals(0, rig.tractors.linkCount());
    }

    @Test
    @DisplayName("released and pressed again within 5 s on the same hull, it re-latches warm with no charge")
    void warmReLatch() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 200);
        rig.ticks(5);
        rig.command(TractorMode.RELEASE);
        rig.tick();
        assertEquals(TractorEmitterPhase.WARM, sample(rig).phase());
        rig.ticks(10);
        rig.command(TractorMode.HOLD);
        assertTrue(untilLinked(rig, 3) <= 2, "a warm re-latch fires at once");
    }

    @Test
    @DisplayName("a hull held in the last 5 s is a quick start: charged in 1 s with no boot")
    void quickStartAfterWarm() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 200);
        rig.command(TractorMode.RELEASE);
        rig.tick();
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 3);
        rig.command(TractorMode.RELEASE);
        rig.tick();
        rig.command(TractorMode.HOLD);
        rig.tick();
        assertEquals(TractorEmitterPhase.CHARGING, sample(rig).phase(), "the second within 10 s charges");
        assertTrue(sample(rig).has(TractorEmitterSample.QUICK));
        int latched = untilLinked(rig, 100);
        assertTrue(latched <= TractorCycleTiming.STANDARD.quickTicks() + 2, "quick start took " + latched);
    }

    @Test
    @DisplayName("charging on a quarter of its draw for a second loses power, by name, and reads NO_POWER")
    void powerLostWhileCharging() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        rig.ticks(TractorCycleTiming.STANDARD.bootTicks() + 2);
        rig.power.fraction = 0.1;
        rig.ticks(25);
        assertEquals(TractorEmitterPhase.NO_POWER, sample(rig).phase());
        assertTrue(rig.events.stream().anyMatch(e -> e.kind() == TractorLinkHook.Kind.REFUSED
                && e.code().equals(Optional.of(TractorFaultCode.POWER_LOST))), "the crew is told why");
        assertTrue(rig.command(TractorMode.HOLD).refusal().filter(TractorFaultCode.POWER_LOST::equals).isPresent(),
                "it refuses until power is back");
        rig.power.fraction = 1.0;
        rig.ticks(25);
        assertEquals(TractorEmitterPhase.COLD, sample(rig).phase());
        assertEquals(0, rig.tractors.linkCount());
    }

    @Test
    @DisplayName("an emitter tripped by heat stays locked until it has cooled to 300")
    void tripLockoutIsThreeHundred() {
        assertEquals(300, TractorTuning.TRIP_RESET_HEAT);
        assertFalse(dev.voidcraft.model.tractor.TractorPowerHeatMath.tripped(
                300.0, true, dev.voidcraft.model.tractor.TractorBehaviour.DEFAULT));
        assertTrue(dev.voidcraft.model.tractor.TractorPowerHeatMath.tripped(
                301.0, true, dev.voidcraft.model.tractor.TractorBehaviour.DEFAULT));
    }

    private static TractorCommandResult toggle(TractorWorld rig, TractorEmitterSwitch which, boolean on) {
        return rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(rig.emitter),
                which, on, rig.world.tick());
    }

    @Test
    @DisplayName("armed, the emitter boots and waits READY; a press then needs only the charge")
    void armedWaitsReadyAndChargesOnly() {
        TractorWorld rig = new TractorWorld();
        assertTrue(toggle(rig, TractorEmitterSwitch.ARM, true).isApplied());
        rig.tick();
        assertEquals(TractorEmitterPhase.BOOTING, sample(rig).phase());
        rig.ticks(TractorCycleTiming.STANDARD.bootTicks() + 1);
        assertEquals(TractorEmitterPhase.READY, sample(rig).phase());
        rig.ticks(200);
        assertEquals(TractorEmitterPhase.READY, sample(rig).phase(), "armed, it waits as long as it is armed");
        assertTrue(rig.tractors.emittersOf(rig.source).get(0).armed());
        rig.command(TractorMode.HOLD);
        int latched = untilLinked(rig, 100);
        assertTrue(latched <= TractorCycleTiming.STANDARD.chargeTicks() + 2, "from READY it took " + latched);
        rig.command(TractorMode.RELEASE);
        rig.ticks(TractorTuning.WARM_TICKS + 2);
        assertEquals(TractorEmitterPhase.READY, sample(rig).phase(), "the warm window ends READY while armed");
        assertTrue(toggle(rig, TractorEmitterSwitch.ARM, false).isApplied());
        rig.ticks(TractorCycleTiming.STANDARD.closingTicks() + 1);
        assertEquals(TractorEmitterPhase.COLD, sample(rig).phase(), "disarmed, it folds");
    }

    @Test
    @DisplayName("Stay armed keeps a released emitter READY; switched off it reads OFFLINE, drops its beam and refuses")
    void stayArmedAndPowerSwitch() {
        TractorWorld rig = new TractorWorld();
        assertTrue(toggle(rig, TractorEmitterSwitch.STAY_ARMED, true).isApplied());
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 200);
        rig.command(TractorMode.RELEASE);
        rig.ticks(TractorTuning.WARM_TICKS + 2);
        assertEquals(TractorEmitterPhase.READY, sample(rig).phase());
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 100);
        assertTrue(toggle(rig, TractorEmitterSwitch.POWER, false).isApplied());
        rig.ticks(2);
        assertEquals(0, rig.tractors.linkCount(), "switched off, the beam ends");
        assertTrue(rig.events.stream().anyMatch(e -> e.kind() == TractorLinkHook.Kind.ENDED
                && e.code().equals(Optional.of(TractorFaultCode.EMITTER_OFFLINE))), rig.events.toString());
        assertEquals(TractorEmitterPhase.OFFLINE, sample(rig).phase());
        assertEquals(TractorEmitterPhase.OFFLINE, rig.tractors.emittersOf(rig.source).get(0).phase());
        assertTrue(rig.command(TractorMode.HOLD).refusal().filter(TractorFaultCode.EMITTER_OFFLINE::equals)
                .isPresent(), "off, it refuses an engage");
        assertFalse(rig.tractors.standsBy(rig.source, rig.emitter), "off, it draws not even its standby 5%");
        assertTrue(toggle(rig, TractorEmitterSwitch.POWER, true).isApplied());
        rig.tick();
        assertEquals(TractorEmitterPhase.COLD, sample(rig).phase());
        assertTrue(rig.tractors.standsBy(rig.source, rig.emitter), "on again, cold, it stands by");
    }

    @Test
    @DisplayName("Auto re-latch switched off: a torn-off HOLD stays off its hull")
    void autoReLatchSwitchedOff() {
        TractorWorld rig = new TractorWorld();
        assertTrue(toggle(rig, TractorEmitterSwitch.AUTO_RELATCH, false).isApplied());
        rig.command(TractorMode.HOLD);
        untilLinked(rig, 200);
        for (int tick = 0; tick < 60; tick++) {
            boolean held = rig.tractors.linkCount() > 0;
            rig.world.setVelocities(rig.target, held ? new dev.voidcraft.model.space.WorldVector(40.0, 0, 0)
                    : dev.voidcraft.model.space.WorldVector.ZERO, dev.voidcraft.model.space.WorldVector.ZERO);
            rig.tick();
        }
        assertEquals(1, rig.events.stream().filter(e -> e.kind() == TractorLinkHook.Kind.LATCHED).count(),
                rig.events.toString());
        assertEquals(0, rig.tractors.linkCount());
    }

    @Test
    @DisplayName("a client origin cannot set a switch")
    void clientOriginRefused() {
        TractorWorld rig = new TractorWorld();
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), rig.tractors.setSwitch(
                TractorCommandOrigin.CLIENT, rig.handle(rig.source), Optional.of(rig.emitter),
                TractorEmitterSwitch.ARM, true, rig.world.tick()).refusal());
    }

    @Test
    @DisplayName("a boresight press with nothing on its line joins a hull the ship holds inside its 45 degree cone")
    void aMissJoinsAHeldHullInsideTheCone() {
        TractorWorld rig = new TractorWorld();
        // Ten metres to the side of the hull: its own line misses, the held hull is some 25 degrees off its axis.
        dev.voidcraft.model.component.ComponentKey side = rig.installEmitter(rig.source,
                new dev.voidcraft.model.space.BlockCell(4, 1, -10), new dev.voidcraft.model.space.ModelVector(1, 0, 0));
        TractorCommandResult alone = rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                side, TractorMode.HOLD, dev.voidcraft.model.tractor.TractorAim.BORESIGHT, Optional.empty(),
                Optional.empty(), rig.world.tick());
        assertTrue(alone.isApplied());
        rig.ticks(3);
        assertTrue(rig.events.stream().anyMatch(e -> e.emitter().equals(side)
                && e.kind() == TractorLinkHook.Kind.REFUSED
                && e.code().equals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE))), "holding nothing, it misses");

        rig.press(TractorMode.HOLD);
        assertEquals(1, rig.tractors.linkCount());
        int heard = rig.events.size();
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), side,
                TractorMode.HOLD, dev.voidcraft.model.tractor.TractorAim.BORESIGHT, Optional.empty(), Optional.empty(),
                rig.world.tick()).isApplied());
        rig.settle(side, heard);
        assertEquals(2, rig.tractors.linkCount(), rig.events.subList(heard, rig.events.size()).toString());
        assertTrue(rig.tractors.emittersOf(rig.source).stream().filter(e -> e.emitter().equals(side))
                .allMatch(e -> e.link().map(l -> l.target().equals(rig.target)).orElse(false)));
    }
}

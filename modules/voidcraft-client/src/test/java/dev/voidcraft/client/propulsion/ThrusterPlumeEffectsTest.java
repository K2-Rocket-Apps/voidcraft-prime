package dev.voidcraft.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeEffectsTest {

    private static final long SHIP = 11L;
    private static final ModelVector AFT = new ModelVector(0.0, 0.0, 1.0);

    private final ThrusterPlumeEffects effects = new ThrusterPlumeEffects();

    private static ActuatorPlumeSample plume(double x, double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(x, 0.0, -8.0), AFT, ActuatorClass.MAIN_ENGINE, magnitude, false);
    }

    private List<ThrusterPlumeEffects.Plume> plumesOf(long shipId, long tick) {
        for (ThrusterPlumeEffects.ShipExhaust exhaust : effects.exhaust(tick, 0.0)) {
            if (exhaust.shipId() == shipId) {
                return exhaust.plumes();
            }
        }
        return List.of();
    }

    @Test
    @DisplayName("an accepted plume is drawn at the authoritative magnitude the server sent")
    void acceptedPlumeIsDrawnAtItsAuthoritativeMagnitude() {
        effects.accept(SHIP, List.of(plume(0.0, 0.75)), 100L);

        List<ThrusterPlumeEffects.Plume> drawn = plumesOf(SHIP, 100L);

        assertEquals(1, drawn.size());
        assertEquals(0.75, drawn.get(0).intensity(), 0.01);
    }

    @Test
    @DisplayName("nothing is drawn for an actuator the server says is not firing, ever, at any tick")
    void zeroMagnitudeDrawsNothing() {
        effects.accept(SHIP, List.of(plume(0.0, 0.0), plume(1.0, 0.001)), 100L);

        for (long tick = 100L; tick < 100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS; tick++) {
            assertTrue(plumesOf(SHIP, tick).isEmpty(), "drew a plume at tick " + tick);
        }
        assertEquals(0, effects.activePlumeCount(100L, 0.0));
    }

    @Test
    @DisplayName("a cut plume fades over the bounded decay window and is then gone entirely")
    void cutPlumeFadesThenDisappears() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.accept(SHIP, List.of(), 101L);

        double atCut = plumesOf(SHIP, 101L).get(0).intensity();
        double midway = plumesOf(SHIP, 101L + ThrusterPlumeCadence.CLIENT_DECAY_TICKS / 2)
                .get(0).intensity();

        assertTrue(atCut > midway, "a cut plume gets dimmer, not brighter");
        assertTrue(plumesOf(SHIP, 101L + ThrusterPlumeCadence.CLIENT_DECAY_TICKS).isEmpty());
        assertEquals(
                0,
                effects.activePlumeCount(101L + ThrusterPlumeCadence.CLIENT_DECAY_TICKS, 0.0));
    }

    @Test
    @DisplayName("a ship the server stops talking about fades out instead of burning forever")
    void silentShipFadesOut() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);

        assertFalse(plumesOf(SHIP, 100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS - 1).isEmpty());
        assertTrue(plumesOf(
                SHIP,
                100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS
                        + ThrusterPlumeCadence.CLIENT_DECAY_TICKS).isEmpty());
    }

    @Test
    @DisplayName("an actuator that relights inside the decay window is one plume, not two")
    void relitPlumeIsNotDrawnTwice() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.accept(SHIP, List.of(), 101L);
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 102L);

        assertEquals(1, plumesOf(SHIP, 102L).size());
    }

    @Test
    @DisplayName("a set longer than the per-ship cap is capped here, not taken on faith")
    void perShipCapIsEnforcedOnTheClientToo() {
        List<ActuatorPlumeSample> oversized = new ArrayList<>();
        int count = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * 2;
        for (int index = 0; index < count; index++) {
            oversized.add(plume(index, (index + 1.0) / count));
        }

        effects.accept(SHIP, oversized, 100L);

        List<ThrusterPlumeEffects.Plume> drawn = plumesOf(SHIP, 100L);
        assertEquals(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, drawn.size());
        double weakest = drawn.stream()
                .mapToDouble(ThrusterPlumeEffects.Plume::intensity)
                .min()
                .orElseThrow();
        assertTrue(weakest > 0.4, "the brightest plumes are the ones kept, got " + weakest);
    }

    @Test
    @DisplayName("the global cap holds however many ships are burning, evicting the stalest")
    void globalCapHoldsAcrossShips() {
        int shipsNeeded = (ThrusterPlumeStyle.MAX_PLUMES_TOTAL
                / ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP) + 3;
        for (int ship = 0; ship < shipsNeeded; ship++) {
            List<ActuatorPlumeSample> full = new ArrayList<>();
            for (int index = 0; index < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; index++) {
                full.add(plume(index, 0.9));
            }
            effects.accept(ship, full, 100L + ship);
        }

        assertTrue(
                effects.activePlumeCount(100L + shipsNeeded, 0.0)
                        <= ThrusterPlumeStyle.MAX_PLUMES_TOTAL);
        assertTrue(plumesOf(0L, 100L + shipsNeeded).isEmpty(), "the stalest ship was evicted");
        assertFalse(
                plumesOf(shipsNeeded - 1L, 100L + shipsNeeded).isEmpty(),
                "the freshest ship survived");
    }

    @Test
    @DisplayName("the fade is frame-interpolated, so a cut plume dims inside a tick too")
    void fadeIsFrameInterpolated() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.accept(SHIP, List.of(), 101L);

        double atTick = plumesOf(SHIP, 101L).get(0).intensity();
        double halfway = effects.exhaust(101L, 0.5).get(0).plumes().get(0).intensity();

        assertTrue(halfway < atTick, "the plume keeps dimming between ticks");
    }

    @Test
    @DisplayName("clearing drops every ship, for a disconnect or a dimension change")
    void clearDropsEverything() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.clear();

        assertEquals(0, effects.activePlumeCount(100L, 0.0));
    }

    @Test
    @DisplayName("forgetting one ship leaves the others burning")
    void forgetDropsOneShip() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.accept(SHIP + 1L, List.of(plume(0.0, 1.0)), 100L);

        effects.forget(SHIP);

        assertTrue(plumesOf(SHIP, 100L).isEmpty());
        assertFalse(plumesOf(SHIP + 1L, 100L).isEmpty());
    }
}

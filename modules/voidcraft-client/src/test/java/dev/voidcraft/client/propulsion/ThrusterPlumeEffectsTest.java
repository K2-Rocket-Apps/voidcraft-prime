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

    @Test
    void onlyFreshPublishedBurnsMayDepositNewTrailPoints() {
        ThrusterPlumeEffects store = new ThrusterPlumeEffects();
        store.accept(SHIP, List.of(plume(0, 1)), 10);
        assertEquals(1, store.freshExhaust(10).get(0).plumes().size());

        store.accept(SHIP, List.of(), 11);
        assertTrue(store.freshExhaust(11).isEmpty());
        assertFalse(store.exhaust(11, 0).isEmpty(), "the old jet may still fade visually");

        store.accept(SHIP, List.of(plume(0, 1)), 20);
        assertTrue(store.freshExhaust(20 + ThrusterPlumeCadence.CLIENT_STALE_TICKS).isEmpty());
    }

    private static final long SHIP = 11L;
    private static final ModelVector AFT = new ModelVector(0.0, 0.0, 1.0);

    private final ThrusterPlumeEffects effects = new ThrusterPlumeEffects();

    @Test
    void thePublicationAnchorIsHeldAndReplacementsDoNotReinterpretOldFadingSamples() {
        ModelPoint first = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        ModelPoint replacement = new ModelPoint(-28699990, 128, 12300000);
        effects.accept(SHIP, first, List.of(plume(1, 1)), 0L);
        var held = effects.exhaust(5, 0).get(0);
        assertEquals(first, held.modelAnchor());
        effects.accept(SHIP, replacement, List.of(plume(2, 1)), 5L);
        var updated = effects.exhaust(5, 0).get(0);
        assertEquals(replacement, updated.modelAnchor());
        assertEquals(1, updated.plumes().size(), "old fade samples cannot acquire the replacement origin");
        assertEquals(plume(2, 1), updated.plumes().get(0).sample());
    }

    private static ActuatorPlumeSample plume(double x, double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(x, 0.0, -8.0), AFT, ActuatorClass.MAIN_ENGINE, magnitude, false);
    }

    private static List<ActuatorPlumeSample> bank(int count, double magnitude, double firstX) {
        List<ActuatorPlumeSample> plumes = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            plumes.add(plume(firstX + index, magnitude));
        }
        return plumes;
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
    @DisplayName("a ship the server stops talking about dims as it goes, then goes out")
    void silentShipFadesOut() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        long staleAt = 100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS;

        assertEquals(1.0, plumesOf(SHIP, staleAt - 1).get(0).intensity(), 0.01);
        double halfWayOut =
                plumesOf(SHIP, staleAt + ThrusterPlumeCadence.CLIENT_DECAY_TICKS / 2)
                        .get(0).intensity();
        assertTrue(halfWayOut < 1.0, "a ship going stale dims rather than holding full brightness");
        assertTrue(halfWayOut > 0.0);
        assertTrue(plumesOf(SHIP, staleAt + ThrusterPlumeCadence.CLIENT_DECAY_TICKS).isEmpty());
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
    @DisplayName("the per-ship cap covers the fading plumes too, not just the live ones")
    void perShipCapCoversFadingPlumesAsWell() {
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        // A whole bank rotates to different nozzles while the first set is still fading, which is
        // what a cap-selection change on a capital ship looks like from here.
        effects.accept(SHIP, bank(cap, 0.9, 0.0), 100L);
        effects.accept(SHIP, bank(cap, 0.9, 100.0), 101L);

        assertEquals(cap, plumesOf(SHIP, 101L).size());
        assertTrue(effects.activePlumeCount(101L, 0.0) <= cap);
    }

    @Test
    @DisplayName("over the total cap the dimmest plumes go, and no hull goes dark")
    void overTheTotalCapTheDimmestPlumesGo() {
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        int shipsInView = ThrusterPlumeStyle.MAX_PLUMES_TOTAL / cap + 2;
        for (int ship = 0; ship < shipsInView; ship++) {
            // Every hull rotates its whole bank, so each holds a full live set and a full fading
            // set — the configuration the first draft blacked whole ships out in.
            effects.accept(ship, bank(cap, 0.9, ship * 100.0), 100L + ship);
            effects.accept(ship, bank(cap, 0.9, ship * 100.0 + 50.0), 101L + ship);
        }

        long frame = 101L + shipsInView;
        assertTrue(
                effects.activePlumeCount(frame, 0.0) <= ThrusterPlumeStyle.MAX_PLUMES_TOTAL,
                "the frame stayed inside the total cap");
        int lit = 0;
        for (int ship = 0; ship < shipsInView; ship++) {
            if (!plumesOf(ship, frame).isEmpty()) {
                lit++;
            }
        }
        assertTrue(
                lit >= ThrusterPlumeStyle.MAX_PLUMES_TOTAL / cap,
                "only " + lit + " of " + shipsInView + " hulls were drawing anything");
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
    @DisplayName("clearing drops every ship, for a disconnect or on joining a world")
    void clearDropsEverything() {
        effects.accept(SHIP, List.of(plume(0.0, 1.0)), 100L);
        effects.clear();

        assertEquals(0, effects.activePlumeCount(100L, 0.0));
        assertTrue(plumesOf(SHIP, 100L).isEmpty());
    }

    @Test
    @DisplayName("tracking is bounded, so an endless stream of ship ids cannot grow the store")
    void trackedShipsAreBounded() {
        int ships = ThrusterPlumeStyle.MAX_PLUMES_TOTAL * 3;
        for (int ship = 0; ship < ships; ship++) {
            effects.accept(ship, List.of(plume(0.0, 0.9)), 100L + ship);
        }

        long frame = 100L + ships;
        assertTrue(effects.activePlumeCount(frame, 0.0) <= ThrusterPlumeStyle.MAX_PLUMES_TOTAL);
        assertTrue(plumesOf(0L, frame).isEmpty(), "the first ship seen is long gone");
        assertFalse(plumesOf(ships - 1L, frame).isEmpty(), "the most recent ship is drawn");
    }
}

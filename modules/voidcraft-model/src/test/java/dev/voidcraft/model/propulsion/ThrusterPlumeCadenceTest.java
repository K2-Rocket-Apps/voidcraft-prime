package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeCadenceTest {

    private static ActuatorPlumeSample plume(double x, double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(x, 0.0, 0.0), new ModelVector(0.0, 0.0, 1.0),
                ActuatorClass.MAIN_ENGINE, magnitude, false);
    }

    @Test
    @DisplayName("an unchanged set does not differ, whatever the order it was built in")
    void identicalSetsDoNotDiffer() {
        List<ActuatorPlumeSample> before = List.of(plume(0.0, 0.5), plume(1.0, 0.25));
        List<ActuatorPlumeSample> after = List.of(plume(0.0, 0.5), plume(1.0, 0.25));

        assertFalse(ThrusterPlumeCadence.differsMaterially(before, after));
    }

    @Test
    @DisplayName("a magnitude that moves less than the epsilon is not worth a packet")
    void smallMagnitudeDriftDoesNotDiffer() {
        List<ActuatorPlumeSample> before = List.of(plume(0.0, 0.50));
        List<ActuatorPlumeSample> after = List.of(
                plume(0.0, 0.50 + ThrusterPlumeCadence.MAGNITUDE_EPSILON / 2.0));

        assertFalse(ThrusterPlumeCadence.differsMaterially(before, after));
    }

    @Test
    @DisplayName("a magnitude that moves by the epsilon is a change a viewer would see")
    void materialMagnitudeChangeDiffers() {
        // One wire step of headroom, because both magnitudes are quantised before they are
        // compared: a demanded change of exactly the epsilon can land one step short of it once
        // each end has been snapped to its own nearest step.
        double step = 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS;
        List<ActuatorPlumeSample> before = List.of(plume(0.0, 0.50));
        List<ActuatorPlumeSample> after = List.of(
                plume(0.0, 0.50 + ThrusterPlumeCadence.MAGNITUDE_EPSILON + step));

        assertTrue(ThrusterPlumeCadence.differsMaterially(before, after));
    }

    @Test
    @DisplayName("gaining, losing, or moving a plume is always a change")
    void membershipChangesDiffer() {
        List<ActuatorPlumeSample> one = List.of(plume(0.0, 0.5));
        List<ActuatorPlumeSample> two = List.of(plume(0.0, 0.5), plume(1.0, 0.5));
        List<ActuatorPlumeSample> moved = List.of(plume(2.0, 0.5));

        assertTrue(ThrusterPlumeCadence.differsMaterially(one, two));
        assertTrue(ThrusterPlumeCadence.differsMaterially(two, one));
        assertTrue(ThrusterPlumeCadence.differsMaterially(one, moved));
        assertTrue(ThrusterPlumeCadence.differsMaterially(List.of(), one));
        assertFalse(ThrusterPlumeCadence.differsMaterially(List.of(), List.of()));
    }

    @Test
    @DisplayName("losing an impaired flag is a change even when the magnitude holds")
    void impairedFlagIsPartOfTheContent() {
        ActuatorPlumeSample healthy = ActuatorPlumeSample.of(
                ModelPoint.ORIGIN, new ModelVector(1.0, 0.0, 0.0),
                ActuatorClass.MAIN_ENGINE, 0.5, false);
        ActuatorPlumeSample impaired = ActuatorPlumeSample.of(
                ModelPoint.ORIGIN, new ModelVector(1.0, 0.0, 0.0),
                ActuatorClass.MAIN_ENGINE, 0.5, true);

        assertTrue(ThrusterPlumeCadence.differsMaterially(List.of(healthy), List.of(impaired)));
    }

    @Test
    @DisplayName("a live set is republished on the heartbeat so a dropped packet self-heals")
    void heartbeatIsDueAtTheInterval() {
        assertFalse(ThrusterPlumeCadence.dueForHeartbeat(ThrusterPlumeCadence.HEARTBEAT_TICKS - 1));
        assertTrue(ThrusterPlumeCadence.dueForHeartbeat(ThrusterPlumeCadence.HEARTBEAT_TICKS));
        assertTrue(ThrusterPlumeCadence.dueForHeartbeat(ThrusterPlumeCadence.HEARTBEAT_TICKS + 5));
    }

    @Test
    @DisplayName("more than one heartbeat may be missed before a client gives up on a ship")
    void staleWindowSurvivesMoreThanOneMissedHeartbeat() {
        // The first draft had 60 against 40: exactly one packet of slack, so two consecutive
        // misses expired a ship that was still burning and the client faded a live hull out.
        assertTrue(
                ThrusterPlumeCadence.CLIENT_STALE_TICKS
                        >= ThrusterPlumeCadence.HEARTBEAT_TICKS * 3L,
                "a ship must survive at least two missed heartbeats");
        assertTrue(ThrusterPlumeCadence.HEARTBEAT_TICKS
                > ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS);
    }

    @Test
    @DisplayName("a cut is repeated a bounded number of times, then the server goes quiet")
    void cutIsRepeatedABoundedNumberOfTimes() {
        assertTrue(ThrusterPlumeCadence.STOP_REPEATS > 0);
        assertTrue(
                ThrusterPlumeCadence.STOP_REPEATS * (long) ThrusterPlumeCadence.HEARTBEAT_TICKS
                        < ThrusterPlumeCadence.CLIENT_STALE_TICKS,
                "the repeats must finish before the client's own backstop expires the ship");
    }

    @Test
    @DisplayName("the cutoff fade runs from full to nothing over the decay window and stops there")
    void cutoffFadeRunsToZero() {
        assertEquals(1.0, ThrusterPlumeCadence.cutoffFade(0, 0.0), 1e-9);
        assertEquals(0.5, ThrusterPlumeCadence.cutoffFade(
                ThrusterPlumeCadence.CLIENT_DECAY_TICKS / 2, 0.0), 1e-9);
        assertEquals(0.0, ThrusterPlumeCadence.cutoffFade(
                ThrusterPlumeCadence.CLIENT_DECAY_TICKS, 0.0), 1e-9);
        assertEquals(0.0, ThrusterPlumeCadence.cutoffFade(
                ThrusterPlumeCadence.CLIENT_DECAY_TICKS * 4, 0.0), 1e-9);
    }

    @Test
    @DisplayName("the fade is frame-interpolated and never leaves [0, 1]")
    void fadeIsInterpolatedAndClamped() {
        double half = ThrusterPlumeCadence.cutoffFade(0, 0.5);
        assertTrue(half < 1.0 && half > 0.0);
        assertEquals(1.0, ThrusterPlumeCadence.cutoffFade(-3, 0.0), 1e-9);
        assertEquals(1.0, ThrusterPlumeCadence.cutoffFade(0, Double.NaN), 1e-9);
    }
}

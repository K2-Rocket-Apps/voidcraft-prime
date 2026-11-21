package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.AmbientKind;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipSoundTrackersTest {

    @Test
    @DisplayName("a sighted machine stands for a while and is forgotten when it stops being sighted")
    void aMachineIsRememberedThenForgotten() {
        AmbientSources<String> sources = new AmbientSources<>();
        sources.sighted("pump", AmbientKind.MACHINERY, 0, 10);
        assertEquals(Set.of("pump"), sources.standing(10 + AmbientSources.EXPIRY_TICKS).keySet());
        assertTrue(sources.standing(11 + AmbientSources.EXPIRY_TICKS).isEmpty());
        sources.sighted("pump", AmbientKind.MACHINERY, 0, 5000);
        sources.clear();
        assertTrue(sources.standing(5000).isEmpty());
    }

    @Test
    @DisplayName("a reactor warming from cold starts, one going cold stops, and its first sighting is neither")
    void aReactorsHeatBandCrossingColdIsATransition() {
        AmbientSources<String> sources = new AmbientSources<>();
        assertEquals(Optional.empty(), sources.sighted("core", AmbientKind.REACTOR, 2, 0),
                "already warm when first seen");
        assertEquals(Optional.empty(), sources.sighted("core", AmbientKind.REACTOR, 3, 40));
        assertEquals(Optional.of(AmbientSources.Transition.STOPPED),
                sources.sighted("core", AmbientKind.REACTOR, 0, 80));
        assertEquals(Optional.empty(), sources.sighted("core", AmbientKind.REACTOR, 0, 120));
        long later = 80 + AmbientSources.TRANSITION_GAP_TICKS;
        assertEquals(Optional.of(AmbientSources.Transition.STARTED),
                sources.sighted("core", AmbientKind.REACTOR, 1, later));
        assertEquals(Optional.empty(), sources.sighted("core", AmbientKind.REACTOR, 0, later + 20),
                "a band flickering on its edge is not a reactor stopping and starting");
        assertEquals(Optional.empty(), sources.sighted("core", AmbientKind.REACTOR, 2, later + 40));
        assertEquals(Optional.empty(), sources.sighted("vent", AmbientKind.VENT, 3, 0), "only a reactor has a band");
        assertEquals(Optional.empty(), sources.sighted("vent", AmbientKind.VENT, 0, 40));
    }

    @Test
    @DisplayName("the memory is bounded: past its cap the oldest sighting is dropped")
    void theMemoryIsBounded() {
        AmbientSources<Integer> sources = new AmbientSources<>();
        for (int i = 0; i < AmbientSources.MAX_SOURCES + 40; i++) {
            sources.sighted(i, AmbientKind.CONSOLE, 0, 1);
        }
        assertEquals(AmbientSources.MAX_SOURCES, sources.standing(1).size());
        assertTrue(sources.standing(1).containsKey(AmbientSources.MAX_SOURCES + 39));
        assertTrue(!sources.standing(1).containsKey(0));
    }

    @Test
    @DisplayName("a hotter reactor is louder and higher, and each machine kind has its own loop")
    void levelsAndLoopsFollowTheMachine() {
        AmbientSources.Seen cold = new AmbientSources.Seen(AmbientKind.REACTOR, 0, 0);
        AmbientSources.Seen hot = new AmbientSources.Seen(AmbientKind.REACTOR, 3, 0);
        assertTrue(AmbientSources.level(hot) > AmbientSources.level(cold));
        assertTrue(AmbientSources.level(hot) <= 1.0);
        assertTrue(AmbientSources.pitch(hot) > AmbientSources.pitch(cold));
        assertEquals(CombatCue.REACTOR_HUM, AmbientKind.REACTOR.loop());
        assertEquals(EnumSet.allOf(AmbientKind.class).size(),
                EnumSet.allOf(AmbientKind.class).stream().map(AmbientKind::loop).distinct().count());
        for (AmbientKind kind : AmbientKind.values()) {
            assertTrue(kind.loop().looping(), kind + " must sound a loop");
        }
    }

    @Test
    @DisplayName("a turret that stops after a real turn locks once; a twitch does not")
    void aTurretLocksAfterARealTurn() {
        TurretSounds<String> turrets = new TurretSounds<>();
        long tick = 0;
        for (int i = 0; i < 3; i++) {
            assertTrue(turrets.observe("t", 1.0, 1.0, tick++).isEmpty());
        }
        assertTrue(turrets.observe("t", 0.0, 1.0, tick++).isEmpty(), "three ticks of turning is a twitch");
        for (int i = 0; i < TurretSounds.MIN_TURN_TICKS; i++) {
            turrets.observe("t", 1.0, 1.0, tick++);
        }
        assertEquals(EnumSet.of(TurretSounds.Moment.LOCKED), turrets.observe("t", 0.0, 1.0, tick++));
        assertTrue(turrets.observe("t", 0.0, 1.0, tick++).isEmpty(), "it locks once");
    }

    @Test
    @DisplayName("a drained capacitor is heard beginning to refill once, and reaching full once")
    void aCapacitorChargesThenIsReady() {
        TurretSounds<String> turrets = new TurretSounds<>();
        long tick = 0;
        assertTrue(turrets.observe("t", 0.0, 1.0, tick++).isEmpty(), "a full capacitor first seen is no event");
        assertTrue(turrets.observe("t", 0.0, 0.1, tick++).isEmpty(), "draining is the shot's own sound");
        assertEquals(EnumSet.of(TurretSounds.Moment.CHARGING), turrets.observe("t", 0.0, 0.2, tick++));
        assertTrue(turrets.observe("t", 0.0, 0.5, tick++).isEmpty(), "it is heard beginning once");
        assertTrue(turrets.observe("t", 0.0, 0.9, tick++).isEmpty());
        assertEquals(EnumSet.of(TurretSounds.Moment.READY), turrets.observe("t", 0.0, 1.0, tick++));
        assertTrue(turrets.observe("t", 0.0, 1.0, tick++).isEmpty(), "full stays quiet");
        turrets.observe("t", 0.0, 0.05, tick++);
        assertEquals(EnumSet.of(TurretSounds.Moment.CHARGING), turrets.observe("t", 0.0, 0.15, tick++),
                "and the next refill is heard again");
    }

    @Test
    @DisplayName("a capacitor that never drained makes no charge or ready sound")
    void aCapacitorThatStaysHighIsQuiet() {
        TurretSounds<String> turrets = new TurretSounds<>();
        long tick = 0;
        for (double charge : new double[] {0.9, 0.95, 1.0, 0.97, 1.0}) {
            assertTrue(turrets.observe("t", 0.0, charge, tick++).isEmpty(), "at " + charge);
        }
    }

    @Test
    @DisplayName("the traverse motor is silent at rest and rises with the turn rate up to its class's fastest")
    void theMotorFollowsTheTurnRate() {
        assertEquals(0.0, TurretSounds.motorLevel(0.0, 4.0));
        double slow = TurretSounds.motorLevel(1.0, 4.0);
        double fast = TurretSounds.motorLevel(4.0, 4.0);
        assertTrue(slow > 0.0 && fast > slow);
        assertEquals(fast, TurretSounds.motorLevel(40.0, 4.0), "faster than its class can turn is still full");
        assertTrue(TurretSounds.motorPitch(4.0, 4.0) > TurretSounds.motorPitch(1.0, 4.0));
        assertEquals(CombatCue.TURRET_TRAVERSE_CAPITAL, TurretSounds.motorOf(ComponentGrade.CAPITAL));
        assertEquals(CombatCue.TURRET_TRAVERSE_LIGHT, TurretSounds.motorOf(ComponentGrade.LIGHT));
    }

    @Test
    @DisplayName("the motor follows a mount that turns in steps without pulsing, and eases off when it stops")
    void theMotorRunsThroughTheGapsBetweenSteps() {
        TurretSounds<String> turrets = new TurretSounds<>();
        assertEquals(0.0, turrets.motorSpeed("t"));
        long tick = 0;
        for (int step = 0; step < 5; step++) {
            turrets.observe("t", 2.0, 1.0, tick++);
            for (int gap = 0; gap < 3; gap++) {
                turrets.observe("t", 0.0, 1.0, tick++);
                assertTrue(turrets.motorSpeed("t") > 1.0, "still running between steps");
            }
        }
        double previous = turrets.motorSpeed("t");
        for (int i = 0; i < 40; i++) {
            turrets.observe("t", 0.0, 1.0, tick++);
            assertTrue(turrets.motorSpeed("t") <= previous);
            previous = turrets.motorSpeed("t");
        }
        assertEquals(0.0, previous, "and silent once it has stopped");
    }

    @Test
    @DisplayName("forgotten turrets start fresh")
    void forgettingDropsOldTurrets() {
        TurretSounds<String> turrets = new TurretSounds<>();
        turrets.observe("t", 0.0, 0.1, 5);
        turrets.forgetBefore(6);
        assertTrue(turrets.observe("t", 0.0, 0.2, 7).isEmpty(), "it does not remember having been drained");
    }

    @Test
    @DisplayName("each opening to vacuum is heard once, and one that closes and reopens is heard again")
    void aNewVentIsHeardOnce() {
        DecompressionCues cues = new DecompressionCues();
        DecompressionCues.Vent a = new DecompressionCues.Vent(1, true, 0.8);
        DecompressionCues.Vent b = new DecompressionCues.Vent(2, true, 0.4);
        DecompressionCues.Vent door = new DecompressionCues.Vent(3, false, 0.9);
        assertEquals(List.of(a), cues.opened(7, List.of(a, door)),
                "a vent into another room is not the rush of vacuum");
        assertTrue(cues.opened(7, List.of(a, door)).isEmpty());
        assertEquals(List.of(b), cues.opened(7, List.of(a, b)));
        assertTrue(cues.opened(7, List.of(b)).isEmpty());
        assertEquals(List.of(a), cues.opened(7, List.of(a, b)), "it closed and opened again");
        assertEquals(List.of(a), cues.opened(8, List.of(a)), "another ship's vents are its own");
        cues.clear(7);
        assertEquals(List.of(a, b), cues.opened(7, List.of(a, b)));
        cues.reset();
        assertEquals(List.of(a), cues.opened(8, List.of(a, a)), "a duplicate in one report is one opening");
    }
}

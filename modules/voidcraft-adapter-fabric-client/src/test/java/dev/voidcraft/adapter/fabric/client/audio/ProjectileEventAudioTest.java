package dev.voidcraft.adapter.fabric.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProjectileEventAudioTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();
    private static final int UNKNOWN_MUNITION = ProjectileEventPacket.UNKNOWN_MUNITION_KIND;

    private static List<CombatCue> cues(List<CuePlay> plays) {
        return plays.stream().map(CuePlay::cue).toList();
    }

    @Test
    @DisplayName("a launch sounds the launch cue, pitched for the munition family it names")
    void launchSoundsForItsFamily() {
        List<CuePlay> torpedo = ProjectileEventAudio.plan(
                ProjectileEventKind.LAUNCH.ordinal(), MunitionKind.TORPEDO.ordinal(), FULL);
        List<CuePlay> missile = ProjectileEventAudio.plan(
                ProjectileEventKind.LAUNCH.ordinal(), MunitionKind.MISSILE.ordinal(), FULL);
        assertEquals(List.of(CombatCue.TORPEDO_LAUNCH), cues(torpedo));
        assertEquals(List.of(CombatCue.TORPEDO_LAUNCH), cues(missile));
        assertTrue(torpedo.get(0).pitch() < missile.get(0).pitch());
    }

    @Test
    @DisplayName("a Nullstar launch is its own cue, and the torpedo's in the classic sound set")
    void aNullstarLaunchFollowsTheSoundSet() {
        int launch = ProjectileEventKind.LAUNCH.ordinal();
        int nullstar = MunitionKind.NULLSTAR.ordinal();
        assertEquals(List.of(CombatCue.NULLSTAR_LAUNCH), cues(ProjectileEventAudio.plan(launch, nullstar, FULL)));
        assertEquals(List.of(CombatCue.NULLSTAR_LAUNCH),
                cues(ProjectileEventAudio.plan(launch, nullstar, FULL, SoundSet.RECORDED)));
        assertEquals(List.of(CombatCue.TORPEDO_LAUNCH),
                cues(ProjectileEventAudio.plan(launch, nullstar, FULL, SoundSet.CLASSIC)));
    }

    @Test
    @DisplayName("a launch naming a family this client does not know still sounds, as the default family")
    void unknownFamilyStillLaunches() {
        List<CuePlay> unknown = ProjectileEventAudio.plan(
                ProjectileEventKind.LAUNCH.ordinal(), 120, FULL);
        List<CuePlay> unnamed = ProjectileEventAudio.plan(
                ProjectileEventKind.LAUNCH.ordinal(), UNKNOWN_MUNITION, FULL);
        List<CuePlay> defaultFamily = ProjectileEventAudio.plan(
                ProjectileEventKind.LAUNCH.ordinal(), MunitionVisualStyle.DEFAULT_KIND.ordinal(), FULL);
        assertEquals(defaultFamily, unknown, "the launch was committed; only its family is a guess");
        assertEquals(defaultFamily, unnamed);
    }

    @Test
    @DisplayName("an impact is a strike on the hull and the detonation that follows it")
    void impactStrikesAndDetonates() {
        List<CuePlay> plays = ProjectileEventAudio.plan(
                ProjectileEventKind.IMPACT.ordinal(), UNKNOWN_MUNITION, FULL);
        assertEquals(List.of(CombatCue.PROJECTILE_IMPACT, CombatCue.EXPLOSION), cues(plays));
    }

    @Test
    @DisplayName("a round shot down in flight detonates but strikes nothing")
    void interceptDetonatesOnly() {
        List<CuePlay> plays = ProjectileEventAudio.plan(
                ProjectileEventKind.INTERCEPT.ordinal(), UNKNOWN_MUNITION, FULL);
        assertEquals(List.of(CombatCue.EXPLOSION), cues(plays));
    }

    @Test
    @DisplayName("a flight that ended without a hit is silent: nothing was struck and nothing was said to explode")
    void missIsSilent() {
        assertTrue(ProjectileEventAudio.plan(
                ProjectileEventKind.MISS.ordinal(), UNKNOWN_MUNITION, FULL).isEmpty());
    }

    @Test
    @DisplayName("an event kind this client does not have plays nothing, however it is spelled")
    void unknownEventKindIsSilent() {
        for (int ordinal : new int[] {-1, ProjectileEventKind.values().length, 127, Integer.MIN_VALUE}) {
            assertTrue(ProjectileEventAudio.plan(ordinal, MunitionKind.TORPEDO.ordinal(), FULL).isEmpty(),
                    "ordinal " + ordinal);
        }
    }

    @Test
    @DisplayName("a munition ordinal riding a non-launch moment is ignored, never trusted into a launch sound")
    void onlyALaunchCarriesAFamily() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            if (kind == ProjectileEventKind.LAUNCH) {
                continue;
            }
            assertTrue(!cues(ProjectileEventAudio.plan(kind.ordinal(), MunitionKind.TORPEDO.ordinal(), FULL))
                    .contains(CombatCue.TORPEDO_LAUNCH), kind + " must not sound a launch");
        }
    }

    @Test
    @DisplayName("a viewer who has muted audio hears none of it")
    void mutedViewerHearsNothing() {
        AccessibilityConfig muted = new AccessibilityConfig(false, false, false, 0.0, false, true);
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            assertTrue(ProjectileEventAudio.plan(kind.ordinal(), MunitionKind.TORPEDO.ordinal(), muted).isEmpty(),
                    kind.toString());
        }
    }

    @Test
    @DisplayName("every accessibility-damped play carries the damped volume, not a second scale")
    void volumeIsDampedOnce() {
        AccessibilityConfig half = new AccessibilityConfig(false, false, false, 0.5, false, true);
        List<CuePlay> full = ProjectileEventAudio.plan(
                ProjectileEventKind.IMPACT.ordinal(), UNKNOWN_MUNITION, FULL);
        List<CuePlay> damped = ProjectileEventAudio.plan(
                ProjectileEventKind.IMPACT.ordinal(), UNKNOWN_MUNITION, half);
        for (int index = 0; index < full.size(); index++) {
            assertEquals(full.get(index).volume() * 0.5f, damped.get(index).volume(), 1.0e-6f);
        }
    }
}

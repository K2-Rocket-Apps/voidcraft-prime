package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.alert.AlertCue;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects.ImpactCue;
import dev.voidcraft.client.shield.ShieldPresentationKind;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CombatAudioTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();

    private static AccessibilityConfig volume(double scale) {
        return new AccessibilityConfig(false, false, false, scale, false, true);
    }

    private static ImpactCue shieldCue(ShieldImpactSeverity severity, boolean collapse, AccessibilityConfig config) {
        ShieldPresentationKind kind =
                collapse ? ShieldPresentationKind.COLLAPSE : ShieldPresentationKind.ABSORPTION;
        return new ImpactCue(
                ShieldRegion.values()[0],
                kind,
                severity,
                collapse,
                dev.voidcraft.client.bridge.ShieldImpactPresentation.audioVolume(severity, config),
                "voidcraft:shields.impact." + severity.name().toLowerCase(),
                0xFFFFFF);
    }

    /** Every one-shot the planner can produce, at one viewer volume — the surface every rule below covers. */
    private static List<CuePlay> everyPlan(AccessibilityConfig config) {
        List<Optional<CuePlay>> plans = new ArrayList<>();
        for (WeaponKind kind : WeaponKind.values()) {
            plans.add(CombatAudio.discharge(kind, config));
        }
        plans.add(CombatAudio.beamImpact(true, config));
        plans.add(CombatAudio.shield(shieldCue(ShieldImpactSeverity.HEAVY, false, config)));
        plans.add(CombatAudio.shield(shieldCue(ShieldImpactSeverity.COLLAPSE, true, config)));
        for (MunitionKind kind : MunitionKind.values()) {
            plans.add(CombatAudio.launch(kind, config));
        }
        plans.add(CombatAudio.projectileImpact(config));
        plans.add(CombatAudio.explosion(config));
        plans.add(CombatAudio.tractorEngage(config));
        plans.add(CombatAudio.tractorEnd(true, config));
        List<CuePlay> present = new ArrayList<>();
        plans.forEach(plan -> plan.ifPresent(present::add));
        return present;
    }

    @Test
    @DisplayName("Issue #272: a phaser array's discharge is its own cue, apart from the turret's zap")
    void aPhaserArrayHasItsOwnCue() {
        CuePlay phaser = CombatAudio.discharge(WeaponKind.PHASER_ARRAY, FULL).orElseThrow();
        assertEquals(CombatCue.PHASER_FIRE, phaser.cue());
        CuePlay beam = CombatAudio.discharge(WeaponKind.BEAM, FULL).orElseThrow();
        assertTrue(phaser.volume() < beam.volume() + 1.0e-6,
                "a bank fires several arrays at once, so one array is no louder than one turret");
    }

    @Test
    @DisplayName("a spinal mount has its own discharge, apart from a beam turret's")
    void theSpinalMountHasItsOwnCue() {
        CuePlay beam = CombatAudio.discharge(WeaponKind.BEAM, FULL).orElseThrow();
        CuePlay spinal = CombatAudio.discharge(WeaponKind.SPINAL, FULL).orElseThrow();
        assertEquals(CombatCue.BEAM_DISCHARGE, beam.cue());
        assertEquals(CombatCue.SPINAL_DISCHARGE, spinal.cue());
        assertTrue(spinal.volume() > beam.volume(), "the spinal mount is the heavier weapon");
        assertTrue(CombatCueProfile.audibleBlocks(spinal.cue()) > CombatCueProfile.audibleBlocks(beam.cue()),
                "and it carries further");
    }

    @Test
    @DisplayName("the classic set plays a spinal mount as it was: the beam sample, a fifth lower and heavier")
    void theClassicSetKeepsTheOldSpinalMount() {
        CuePlay beam = CombatAudio.discharge(WeaponKind.BEAM, FULL, SoundSet.CLASSIC).orElseThrow();
        CuePlay spinal = CombatAudio.discharge(WeaponKind.SPINAL, FULL, SoundSet.CLASSIC).orElseThrow();
        assertEquals(CombatCue.BEAM_DISCHARGE, beam.cue());
        assertEquals(CombatCue.BEAM_DISCHARGE, spinal.cue());
        assertTrue(beam.pitch() / spinal.pitch() >= 1.5f, "beam " + beam.pitch() + " vs spinal " + spinal.pitch());
        assertTrue(spinal.volume() > beam.volume(), "the spinal mount is the heavier weapon");
        assertTrue(spinal.pitch() >= CombatCueProfile.oneShot(CombatCue.BEAM_DISCHARGE, SoundSet.CLASSIC).minPitch(),
                "the classic beam's duration budget is sized for the lowest pitch the classic set plays it at");
        assertTrue(beam.pitch() >= CombatCueProfile.oneShot(CombatCue.BEAM_DISCHARGE, SoundSet.RECORDED).minPitch(),
                "and the recorded beam's for the only pitch the recorded set plays it at");
    }

    @Test
    @DisplayName("a Nullstar launches and detonates through its own cues, and the classic set borrows the torpedo's")
    void theNullstarHasItsOwnCues() {
        assertEquals(CombatCue.NULLSTAR_LAUNCH, CombatAudio.discharge(WeaponKind.NULLSTAR, FULL).orElseThrow().cue());
        assertEquals(CombatCue.NULLSTAR_LAUNCH, CombatAudio.launch(MunitionKind.NULLSTAR, FULL).orElseThrow().cue());
        assertEquals(CombatCue.TORPEDO_LAUNCH,
                CombatAudio.discharge(WeaponKind.NULLSTAR, FULL, SoundSet.CLASSIC).orElseThrow().cue());
        assertEquals(CombatCue.TORPEDO_LAUNCH,
                CombatAudio.launch(MunitionKind.NULLSTAR, FULL, SoundSet.CLASSIC).orElseThrow().cue());
        assertEquals(CombatCue.TORPEDO_LAUNCH,
                CombatAudio.launch(MunitionKind.TORPEDO, FULL, SoundSet.RECORDED).orElseThrow().cue(),
                "a torpedo is unchanged in either set");
        CuePlay light = CombatAudio.nullstarDetonation(ComponentGrade.LIGHT, FULL).orElseThrow();
        CuePlay capital = CombatAudio.nullstarDetonation(ComponentGrade.CAPITAL, FULL).orElseThrow();
        assertEquals(CombatCue.NULLSTAR_DETONATION, light.cue());
        assertTrue(capital.volume() > light.volume(), "a capital warhead is the louder blast");
        assertEquals(CombatCue.NULLSTAR_WAVE, CombatAudio.nullstarWave(FULL).orElseThrow().cue());
        assertTrue(CombatAudio.nullstarDetonation(ComponentGrade.CAPITAL, volume(0.0)).isEmpty());
        assertTrue(CombatAudio.nullstarWave(volume(0.0)).isEmpty());
    }

    @Test
    @DisplayName("a hull impact is a knock or a slam by the intensity its packet carries, louder as it rises")
    void aHullImpactFollowsItsIntensity() {
        assertTrue(CombatAudio.hullImpact(0, FULL, SoundSet.RECORDED).isEmpty(), "no intensity, no sound");
        CuePlay faint = CombatAudio.hullImpact(1, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay firm = CombatAudio.hullImpact(
                CombatAudio.HEAVY_HULL_INTENSITY - 1, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay slam = CombatAudio.hullImpact(CombatAudio.HEAVY_HULL_INTENSITY, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay worst = CombatAudio.hullImpact(255, FULL, SoundSet.RECORDED).orElseThrow();
        assertEquals(CombatCue.HULL_IMPACT_LIGHT, faint.cue());
        assertEquals(CombatCue.HULL_IMPACT_LIGHT, firm.cue());
        assertEquals(CombatCue.HULL_IMPACT_HEAVY, slam.cue());
        assertEquals(CombatCue.HULL_IMPACT_HEAVY, worst.cue());
        assertTrue(firm.volume() > faint.volume());
        assertTrue(worst.volume() > slam.volume());
        assertEquals(worst.volume(), CombatAudio.hullImpact(9000, FULL, SoundSet.RECORDED).orElseThrow().volume(),
                "an out-of-range intensity is the worst hit, not louder than it");
        assertTrue(CombatAudio.hullImpact(255, FULL, SoundSet.CLASSIC).isEmpty(), "the classic set had no hull sound");
        assertTrue(CombatAudio.hullImpact(255, volume(0.0), SoundSet.RECORDED).isEmpty());
    }

    @Test
    @DisplayName("each alert severity has its own sound at the volume Issue #161 gave it, and the classic set none")
    void anAlertSoundsItsSeverity() {
        CuePlay caution = CombatAudio.alert(AlertCue.CAUTION_CHIME, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay warning = CombatAudio.alert(AlertCue.WARNING_TONE, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay critical = CombatAudio.alert(AlertCue.CRITICAL_KLAXON, FULL, SoundSet.RECORDED).orElseThrow();
        assertEquals(CombatCue.ALERT_CAUTION, caution.cue());
        assertEquals(CombatCue.ALERT_WARNING, warning.cue());
        assertEquals(CombatCue.ALERT_CRITICAL, critical.cue());
        assertEquals(AlertCue.CAUTION_CHIME.baseVolume(), caution.volume(), 1.0e-6);
        assertTrue(critical.volume() > warning.volume() && warning.volume() > caution.volume());
        assertEquals(AlertCue.CRITICAL_KLAXON.baseVolume() * 0.5, CombatAudio.alert(
                AlertCue.CRITICAL_KLAXON, volume(0.5), SoundSet.RECORDED).orElseThrow().volume(), 1.0e-6);
        assertTrue(CombatAudio.alert(AlertCue.CRITICAL_KLAXON, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.alert(AlertCue.CRITICAL_KLAXON, volume(0.0), SoundSet.RECORDED).isEmpty());
    }

    @Test
    @DisplayName("a tractor beam that broke snaps; one its crew released, or that pushed clear, is silent")
    void onlyABrokenTractorBeamSnaps() {
        assertEquals(CombatCue.TRACTOR_BREAK, CombatAudio.tractorEnd(true, FULL).orElseThrow().cue());
        assertTrue(CombatAudio.tractorEnd(false, FULL).isEmpty());
        assertEquals(CombatCue.TRACTOR_ENGAGE, CombatAudio.tractorEngage(FULL).orElseThrow().cue());
        assertTrue(CombatAudio.tractorEnd(true, volume(0.0)).isEmpty());
        assertTrue(CombatAudio.tractorEngage(volume(0.0)).isEmpty());
    }

    @Test
    @DisplayName("a beam that missed plays its discharge but no impact")
    void missPlaysNoImpact() {
        assertTrue(CombatAudio.beamImpact(false, FULL).isEmpty());
        assertTrue(CombatAudio.beamImpact(true, FULL).isPresent());
        assertEquals(CombatCue.BEAM_IMPACT, CombatAudio.beamImpact(true, FULL).orElseThrow().cue());
    }

    @Test
    @DisplayName("shield impact and shield collapse are different cues")
    void shieldImpactAndCollapseAreDifferentCues() {
        CuePlay impact =
                CombatAudio.shield(shieldCue(ShieldImpactSeverity.HEAVY, false, FULL)).orElseThrow();
        CuePlay collapse =
                CombatAudio.shield(shieldCue(ShieldImpactSeverity.COLLAPSE, true, FULL)).orElseThrow();
        assertEquals(CombatCue.SHIELD_IMPACT, impact.cue());
        assertEquals(CombatCue.SHIELD_COLLAPSE, collapse.cue());
        assertTrue(collapse.volume() >= impact.volume());
    }

    @Test
    @DisplayName("a shield impact the viewer's volume silences plays nothing")
    void silencedShieldImpactPlaysNothing() {
        assertTrue(CombatAudio.shield(shieldCue(ShieldImpactSeverity.HEAVY, false, volume(0.0))).isEmpty());
    }

    @Test
    @DisplayName("shield volume follows the severity the server committed")
    void shieldVolumeFollowsSeverity() {
        double weak = CombatAudio.shield(shieldCue(ShieldImpactSeverity.WEAK, false, FULL)).orElseThrow().volume();
        double heavy = CombatAudio.shield(shieldCue(ShieldImpactSeverity.HEAVY, false, FULL)).orElseThrow().volume();
        assertTrue(weak < heavy);
    }

    @Test
    @DisplayName("a torpedo and a missile launch with different pitch")
    void munitionFamiliesLaunchDifferently() {
        CuePlay torpedo = CombatAudio.launch(MunitionKind.TORPEDO, FULL).orElseThrow();
        CuePlay missile = CombatAudio.launch(MunitionKind.MISSILE, FULL).orElseThrow();
        assertEquals(CombatCue.TORPEDO_LAUNCH, torpedo.cue());
        assertEquals(CombatCue.TORPEDO_LAUNCH, missile.cue());
        assertTrue(torpedo.pitch() < missile.pitch(), "the heavier round sounds lower");
    }

    @Test
    @DisplayName("every cue's volume goes through the one accessibility damping, and zero silences all of them")
    void accessibilityAppliesToEveryCue() {
        List<CuePlay> full = everyPlan(volume(1.0));
        List<CuePlay> half = everyPlan(volume(0.5));
        assertEquals(full.size(), half.size());
        assertFalse(full.isEmpty());
        for (int index = 0; index < full.size(); index++) {
            assertEquals(full.get(index).volume() * 0.5f, half.get(index).volume(), 1.0e-6f,
                    "half volume must halve " + full.get(index).cue());
        }
        assertTrue(everyPlan(volume(0.0)).isEmpty(), "a viewer at zero volume hears no combat cue at all");
    }

    @Test
    @DisplayName("no cue is louder than full scale or pitched outside what the sound engine honours")
    void everyPlayIsWithinEngineBounds() {
        for (CuePlay play : everyPlan(FULL)) {
            assertTrue(play.volume() > 0.0f && play.volume() <= 1.0f, play.toString());
            assertTrue(play.pitch() >= 0.5f && play.pitch() <= 2.0f, play.toString());
            assertTrue(play.pitch() >= (float) CombatCueProfile.oneShot(play.cue()).minPitch(),
                    play + " plays below the pitch its concurrency budget was sized for");
        }
    }

    @Test
    @DisplayName("every cue, the loop included, has an audible range, and the heavy cues carry further")
    void everyCueHasAnAudibleRange() {
        java.util.Set<CombatCue> close = java.util.EnumSet.of(CombatCue.TRANSPORTER_INVOLUNTARY_WARNING,
                CombatCue.TRANSPORTER_INHIBITOR_BLOCKED, CombatCue.TRANSPORTER_CORE_HUM);
        for (CombatCue cue : CombatCue.values()) {
            if (close.contains(cue)) {
                // Plan section 15.1: the target and those within 8 m; the operator at the console; the core's hum.
                assertEquals(8, CombatCueProfile.audibleBlocks(cue), cue + " stays within 8 blocks");
                continue;
            }
            assertTrue(CombatCueProfile.audibleBlocks(cue) >= 16, cue + " is quieter than the 16-block default");
        }
        assertTrue(CombatCueProfile.audibleBlocks(CombatCue.EXPLOSION)
                > CombatCueProfile.audibleBlocks(CombatCue.SHIELD_IMPACT),
                "a detonation is heard from further than a shield ripple");
    }

    @Test
    @DisplayName("a cue is audible out to its range and not a block beyond it")
    void audibleUpToTheRangeAndNoFurther() {
        for (CombatCue cue : CombatCue.values()) {
            double range = CombatCueProfile.audibleBlocks(cue);
            assertTrue(CombatAudio.audible(cue, 0.0), cue + " at the listener");
            assertTrue(CombatAudio.audible(cue, range * range), cue + " exactly at its range");
            assertFalse(CombatAudio.audible(cue, (range + 1.0) * (range + 1.0)), cue + " a block past its range");
        }
    }
}

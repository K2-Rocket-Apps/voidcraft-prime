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
        plans.add(CombatAudio.punchThrough(1.0, config));
        plans.add(CombatAudio.tractorEngage(config));
        plans.add(CombatAudio.tractorEnd(true, config));
        List<CuePlay> present = new ArrayList<>();
        plans.forEach(plan -> plan.ifPresent(present::add));
        return present;
    }

    @Test
    @DisplayName("torpedowire: a round's leftover on the hull is the round's own explosion, quieter with less left")
    void aPunchThroughIsTheRoundsExplosionScaledByItsShare() {
        CuePlay full = CombatAudio.punchThrough(1.0, FULL).orElseThrow();
        CuePlay little = CombatAudio.punchThrough(0.1, FULL).orElseThrow();
        CuePlay explosion = CombatAudio.explosion(FULL).orElseThrow();

        assertEquals(CombatCue.EXPLOSION, full.cue(), "no new sound: the detonation a guided round already plays");
        assertEquals(CombatCue.EXPLOSION, little.cue());
        assertEquals(explosion.volume(), full.volume(), 1.0e-6, "all of it left is as loud as the round itself");
        assertTrue(little.volume() < full.volume(), "a little left is quieter: " + little + " vs " + full);
        assertTrue(little.volume() > 0.0f, "but still heard");
        assertTrue(CombatAudio.punchThrough(0.0, FULL).isEmpty(), "nothing left is nothing heard");
        assertTrue(CombatAudio.punchThrough(Double.NaN, FULL).isEmpty());
        assertTrue(CombatAudio.punchThrough(1.0, volume(0.0)).isEmpty(), "a viewer who muted audio hears nothing");
        assertTrue(CombatAudio.punchThrough(1.0, volume(0.5)).orElseThrow().volume() < full.volume(),
                "and the viewer's volume scales it");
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
    @DisplayName("from outside a hull impact is a knock, a slam or the hull opening, louder as its intensity rises")
    void aHullImpactFromOutsideFollowsItsIntensity() {
        CombatAudio.HullVantage outside = CombatAudio.HullVantage.OUTSIDE;
        assertTrue(CombatAudio.hull(0, outside, FULL, SoundSet.RECORDED).atImpact().isEmpty(),
                "no intensity, no sound");
        CuePlay faint = CombatAudio.hull(1, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow();
        CuePlay firm = CombatAudio.hull(
                CombatAudio.HEAVY_HULL_INTENSITY - 1, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow();
        CuePlay slam = CombatAudio.hull(
                CombatAudio.HEAVY_HULL_INTENSITY, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow();
        CuePlay breach = CombatAudio.hull(
                CombatAudio.PENETRATING_HULL_INTENSITY, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow();
        CuePlay worst = CombatAudio.hull(255, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow();
        assertEquals(CombatCue.HULL_IMPACT_LIGHT, faint.cue());
        assertEquals(CombatCue.HULL_IMPACT_LIGHT, firm.cue());
        assertEquals(CombatCue.HULL_IMPACT_HEAVY, slam.cue());
        assertEquals(CombatCue.HULL_PENETRATION, breach.cue());
        assertEquals(CombatCue.HULL_PENETRATION, worst.cue());
        assertTrue(firm.volume() > faint.volume());
        assertTrue(worst.volume() > slam.volume());
        assertEquals(worst.volume(),
                CombatAudio.hull(9000, outside, FULL, SoundSet.RECORDED).atImpact().orElseThrow().volume(),
                "an out-of-range intensity is the worst hit, not louder than it");
        assertTrue(CombatAudio.hull(255, outside, FULL, SoundSet.RECORDED).toViewer().isEmpty(),
                "nothing is carried through a structure the viewer is not standing in");
        assertTrue(CombatAudio.hull(255, outside, FULL, SoundSet.CLASSIC).atImpact().isEmpty(),
                "the classic set had no hull sound");
        assertTrue(CombatAudio.hull(255, outside, volume(0.0), SoundSet.RECORDED).atImpact().isEmpty());
    }

    @Test
    @DisplayName(
            "aboard the struck ship a heavy hit is a blast beside the viewer, or its low end through the structure")
    void aHullImpactAboardDependsOnWhereTheViewerStands() {
        int heavy = CombatAudio.HEAVY_HULL_INTENSITY;
        int breach = CombatAudio.PENETRATING_HULL_INTENSITY;
        CombatAudio.HullSound near = CombatAudio.hull(heavy, CombatAudio.HullVantage.ABOARD_NEAR, FULL,
                SoundSet.RECORDED);
        assertEquals(CombatCue.INTERNAL_EXPLOSION, near.atImpact().orElseThrow().cue());
        assertTrue(near.toViewer().isEmpty());
        CombatAudio.HullSound far = CombatAudio.hull(heavy, CombatAudio.HullVantage.ABOARD_FAR, FULL,
                SoundSet.RECORDED);
        assertTrue(far.atImpact().isEmpty(), "from elsewhere aboard there is no direct sound");
        assertEquals(List.of(CombatCue.INTERNAL_EXPLOSION_MUFFLED), far.toViewer().stream().map(CuePlay::cue).toList());
        CombatAudio.HullSound torn = CombatAudio.hull(breach, CombatAudio.HullVantage.ABOARD_FAR, FULL,
                SoundSet.RECORDED);
        assertEquals(List.of(CombatCue.INTERNAL_EXPLOSION_MUFFLED, CombatCue.STRUCTURAL_GROAN),
                torn.toViewer().stream().map(CuePlay::cue).toList(), "the heaviest hits also make the structure groan");
        CombatAudio.HullSound tornNear = CombatAudio.hull(breach, CombatAudio.HullVantage.ABOARD_NEAR, FULL,
                SoundSet.RECORDED);
        assertEquals(List.of(CombatCue.STRUCTURAL_GROAN), tornNear.toViewer().stream().map(CuePlay::cue).toList());
        CombatAudio.HullSound knock = CombatAudio.hull(heavy - 1, CombatAudio.HullVantage.ABOARD_FAR, FULL,
                SoundSet.RECORDED);
        assertEquals(CombatCue.HULL_IMPACT_LIGHT, knock.atImpact().orElseThrow().cue(),
                "a light hit is a knock anywhere");
        assertTrue(CombatAudio.hull(breach, CombatAudio.HullVantage.ABOARD_FAR, FULL,
                SoundSet.CLASSIC).toViewer().isEmpty());
        assertTrue(CombatAudio.hull(breach, CombatAudio.HullVantage.ABOARD_FAR, volume(0.0), SoundSet.RECORDED)
                .toViewer().isEmpty());
    }

    @Test
    @DisplayName("a phaser array and a beam turret sound their class, and the classic set ignores it")
    void phasersAndBeamsSoundTheirClass() {
        assertEquals(CombatCue.PHASER_FIRE_LIGHT, CombatAudio.discharge(
                WeaponKind.PHASER_ARRAY, ComponentGrade.LIGHT, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.PHASER_FIRE, CombatAudio.discharge(
                WeaponKind.PHASER_ARRAY, ComponentGrade.STANDARD, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.PHASER_FIRE_CAPITAL, CombatAudio.discharge(
                WeaponKind.PHASER_ARRAY, ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.BEAM_DISCHARGE, CombatAudio.discharge(
                WeaponKind.BEAM, ComponentGrade.LIGHT, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.BEAM_DISCHARGE_CAPITAL, CombatAudio.discharge(
                WeaponKind.BEAM, ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.SPINAL_DISCHARGE, CombatAudio.discharge(
                WeaponKind.SPINAL, ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().cue());
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(CombatCue.PHASER_FIRE, CombatAudio.discharge(
                    WeaponKind.PHASER_ARRAY, grade, FULL, SoundSet.CLASSIC).orElseThrow().cue());
            assertEquals(CombatCue.BEAM_DISCHARGE, CombatAudio.discharge(
                    WeaponKind.BEAM, grade, FULL, SoundSet.CLASSIC).orElseThrow().cue());
        }
        assertEquals(CombatAudio.discharge(WeaponKind.BEAM, FULL, SoundSet.RECORDED),
                CombatAudio.discharge(WeaponKind.BEAM, ComponentGrade.STANDARD, FULL, SoundSet.RECORDED),
                "a mount of unknown class sounds as a standard one");
    }

    @Test
    @DisplayName("turret, charge, vent, door, airlock, console and reactor sounds exist only in the recorded set")
    void theMechanicalSoundsAreRecordedOnly() {
        assertEquals(CombatCue.TURRET_LOCK, CombatAudio.turretLock(ComponentGrade.LIGHT, FULL,
                SoundSet.RECORDED).orElseThrow().cue());
        assertTrue(CombatAudio.turretLock(ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().pitch()
                < CombatAudio.turretLock(ComponentGrade.LIGHT, FULL, SoundSet.RECORDED).orElseThrow().pitch(),
                "a bigger mount locks lower");
        assertEquals(CombatCue.WEAPON_CHARGE,
                CombatAudio.weaponCharge(ComponentGrade.STANDARD, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.WEAPON_CHARGE_CAPITAL,
                CombatAudio.weaponCharge(ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.WEAPON_READY,
                CombatAudio.weaponReady(ComponentGrade.STANDARD, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertTrue(CombatAudio.weaponVent(ComponentGrade.LIGHT, FULL, SoundSet.RECORDED).isEmpty(),
                "a light mount has no vent worth hearing");
        assertTrue(CombatAudio.weaponVent(ComponentGrade.CAPITAL, FULL, SoundSet.RECORDED).orElseThrow().volume()
                > CombatAudio.weaponVent(ComponentGrade.STANDARD, FULL, SoundSet.RECORDED).orElseThrow().volume());
        assertEquals(CombatCue.DOOR_OPEN, CombatAudio.door(true, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.DOOR_CLOSE, CombatAudio.door(false, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.AIRLOCK_PUMP, CombatAudio.airlockPump(FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.CONSOLE_OPEN, CombatAudio.consoleOpen(FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.SYSTEM_STARTUP, CombatAudio.reactor(true, FULL, SoundSet.RECORDED).orElseThrow().cue());
        assertEquals(CombatCue.SYSTEM_SHUTDOWN, CombatAudio.reactor(false, FULL,
                SoundSet.RECORDED).orElseThrow().cue());
        CuePlay trickle = CombatAudio.decompression(0.0, FULL, SoundSet.RECORDED).orElseThrow();
        CuePlay gale = CombatAudio.decompression(1.0, FULL, SoundSet.RECORDED).orElseThrow();
        assertEquals(CombatCue.DECOMPRESSION, trickle.cue());
        assertTrue(gale.volume() > trickle.volume(), "a harder vent is louder");
        assertEquals(trickle.volume(),
                CombatAudio.decompression(Double.NaN, FULL, SoundSet.RECORDED).orElseThrow().volume(),
                "an unreadable severity still sounds, as the gentlest");
        assertTrue(CombatAudio.turretLock(ComponentGrade.STANDARD, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.weaponCharge(ComponentGrade.STANDARD, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.weaponReady(ComponentGrade.STANDARD, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.weaponVent(ComponentGrade.CAPITAL, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.door(true, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.airlockPump(FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.consoleOpen(FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.reactor(true, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.decompression(1.0, FULL, SoundSet.CLASSIC).isEmpty());
        assertTrue(CombatAudio.door(true, volume(0.0), SoundSet.RECORDED).isEmpty());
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
    @DisplayName("a tractor beam that broke snaps; one its crew released, or that pushed clear, lets go softly")
    void onlyABrokenTractorBeamSnaps() {
        assertEquals(CombatCue.TRACTOR_SNAP, CombatAudio.tractorEnd(true, FULL).orElseThrow().cue());
        assertEquals(CombatCue.TRACTOR_RELEASE, CombatAudio.tractorEnd(false, FULL).orElseThrow().cue());
        assertEquals(CombatCue.TRACTOR_LATCH, CombatAudio.tractorEngage(FULL).orElseThrow().cue());
        assertTrue(CombatAudio.tractorEnd(true, volume(0.0)).isEmpty());
        assertTrue(CombatAudio.tractorEngage(volume(0.0)).isEmpty());
    }

    @Test
    @DisplayName("a charge's sound ends as its beam fires, whatever its class, and a quick one has its own")
    void aTractorChargeEndsAsItFires() {
        for (int ticks : new int[] {40, 60, 80, 100, 120}) {
            CuePlay play = CombatAudio.tractorCharge(ticks, false, FULL).orElseThrow();
            assertEquals(CombatCue.TRACTOR_CHARGE, play.cue());
            assertEquals(ticks, CombatAudio.TRACTOR_CHARGE_TICKS / play.pitch(), 0.01);
        }
        CuePlay quick = CombatAudio.tractorCharge(20, true, FULL).orElseThrow();
        assertEquals(CombatCue.TRACTOR_CHARGE_QUICK, quick.cue());
        assertEquals(1.0, quick.pitch(), 1e-6);
        assertEquals(0.5, CombatAudio.tractorCharge(4000, false, FULL).orElseThrow().pitch(), 1e-6);
        assertTrue(CombatAudio.tractorCharge(60, false, volume(0.0)).isEmpty());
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

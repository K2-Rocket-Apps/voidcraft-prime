package dev.voidcraft.client.audio;

import dev.voidcraft.client.alert.AlertCue;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects.ImpactCue;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns one committed combat outcome into the one-shot the viewer should hear, or nothing.
 *
 * <p>Pure and engine-agnostic: it names no Minecraft type, so the whole mapping from outcome to cue,
 * weight, and pitch — and the guarantee that every cue passes through the viewer's accessibility
 * volume — is unit-testable with no game running. The Fabric client layer decodes a packet, asks
 * this class what to play, and hands the answer to the sound engine.
 *
 * <p><b>Nothing here decides that something happened.</b> Every method takes a fact the server
 * already committed — a resolved fire attempt, a shield severity, a guided-weapon event — and
 * answers only how it should sound. A cue with no committed outcome behind it has no method here,
 * which is why a miss yields no impact and why there is no planner for a trajectory snapshot: a
 * prediction is not an outcome, and audio must not be client-predicted.
 *
 * <p><b>One volume path.</b> Every method funnels through {@link #play}, which scales by {@link
 * AccessibilityConfig#scaleVolume}. The shield cue arrives with its severity volume already damped by
 * the same call, and is only weighted here. A viewer who has muted audio gets an empty result from
 * every method rather than a zero-volume sound the engine would still schedule.
 */
public final class CombatAudio {

    /** The beam's pitch: bright and quick. */
    private static final float BEAM_PITCH = 1.1f;
    /** The beam's weight against the spinal mount's, which is the heavier weapon. */
    private static final double BEAM_WEIGHT = 0.7;

    /** The spinal mount's pitch: the same sample played low and slow reads as a deep cannon. */
    private static final float SPINAL_PITCH = 0.6f;
    private static final double SPINAL_WEIGHT = 1.0;

    /**
     * A phaser array's weight (Issue #272): a bank fires several arrays at once, so each is a little
     * quieter than a turret and the volley, not any one array, carries the level.
     */
    private static final double PHASER_WEIGHT = 0.6;

    /** The heavier round sounds lower. */
    private static final float TORPEDO_PITCH = 0.9f;
    private static final float MISSILE_PITCH = 1.2f;

    private static final float NATURAL_PITCH = 1.0f;

    private CombatAudio() {
    }

    /**
     * The discharge of a resolved fire attempt.
     *
     * <p>A beam and a spinal mount share one sound event and are told apart by pitch and weight,
     * the same way {@code WeaponKind} tells them apart in the visual: the spinal mount reads as a
     * long, deep cannon and the beam as a bright, short one.
     *
     * @param kind the committed weapon family
     * @param config the viewer's accessibility settings
     * @return the discharge to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> discharge(WeaponKind kind, AccessibilityConfig config) {
        return discharge(kind, config, SoundSet.RECORDED);
    }

    /**
     * Plans a resolved fire attempt's discharge in a sound set.
     *
     * <p>In the classic set a spinal mount is the beam sample pitched down and a Nullstar the torpedo launch, as
     * both were before they had cues of their own.
     *
     * @param kind the mount's kind
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty when the viewer's volume silences it
     */
    public static Optional<CuePlay> discharge(WeaponKind kind, AccessibilityConfig config, SoundSet set) {
        return discharge(kind, ComponentGrade.STANDARD, config, set);
    }

    /**
     * Plans a resolved fire attempt's discharge for a mount of a known class.
     *
     * <p>A phaser array and a beam turret sound their class in the recorded set: Light is short and bright,
     * Capital a different, heavier sample. The classic set had one sample for each and ignores the class.
     *
     * @param kind the mount's kind
     * @param grade the mount's class
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty when the viewer's volume silences it
     */
    public static Optional<CuePlay> discharge(
            WeaponKind kind, ComponentGrade grade, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(set, "set");
        boolean classic = set == SoundSet.CLASSIC;
        if (!classic && kind == WeaponKind.BEAM && grade.atLeast(ComponentGrade.CAPITAL)) {
            return play(CombatCue.BEAM_DISCHARGE_CAPITAL, 1.0, heavyPitch(grade), config);
        }
        if (!classic && kind == WeaponKind.PHASER_ARRAY && grade != ComponentGrade.STANDARD) {
            return grade == ComponentGrade.LIGHT
                    ? play(CombatCue.PHASER_FIRE_LIGHT, PHASER_WEIGHT, NATURAL_PITCH, config)
                    : play(CombatCue.PHASER_FIRE_CAPITAL, 1.0, heavyPitch(grade), config);
        }
        return switch (kind) {
            case BEAM -> play(CombatCue.BEAM_DISCHARGE, BEAM_WEIGHT, BEAM_PITCH, config);
            case SPINAL -> classic
                    ? play(CombatCue.BEAM_DISCHARGE, SPINAL_WEIGHT, SPINAL_PITCH, config)
                    : play(CombatCue.SPINAL_DISCHARGE, 1.0, NATURAL_PITCH, config);
            case PHASER_ARRAY -> play(CombatCue.PHASER_FIRE, PHASER_WEIGHT, NATURAL_PITCH, config);
            case NULLSTAR -> classic
                    ? play(CombatCue.TORPEDO_LAUNCH, SPINAL_WEIGHT, TORPEDO_PITCH, config)
                    : play(CombatCue.NULLSTAR_LAUNCH, 1.0, NATURAL_PITCH, config);
            // Issue #716: a flak cannon's resolved fire is heard through its class's own cue; this generic
            // discharge has no class, so it is the standard gun's.
            case FLAK -> play(CombatCue.FLAK_FIRE_STANDARD, 1.0, NATURAL_PITCH, config);
        };
    }

    /**
     * The impact of a resolved fire attempt, if — and only if — it connected.
     *
     * @param hit the server's committed hit flag, passed straight through and never re-derived
     * @param config the viewer's accessibility settings
     * @return the impact to play, or empty for a miss or a muted viewer
     */
    public static Optional<CuePlay> beamImpact(boolean hit, AccessibilityConfig config) {
        if (!hit) {
            return Optional.empty();
        }
        return play(CombatCue.BEAM_IMPACT, 1.0, NATURAL_PITCH, config);
    }

    /**
     * The sound of a committed shield outcome: absorption, sustained overload, collapse, or
     * recovery.
     *
     * <p>The cue already carries the volume its outcome earned, damped by the viewer's setting, so
     * that volume is used as it is and only weighted by the cue's profile. Collapse is Issue #168's
     * own distinct sample. Absorption and overload share one sample today — nothing in
     * {@code CombatCue} ships a dedicated overload sound yet, and every combat cue needs a real,
     * budget-checked mono Ogg file before it can join that registry — but {@link ImpactCue#kind()}
     * already gives a future audio pass its own hook to bind one to without touching this method's
     * shape again. Recovery reuses the absorption sample for the same reason, as a placeholder for
     * its own "shields restored" cue.
     *
     * @param cue the shield presentation's one-shot cue
     * @return the cue to play, or empty when its volume is zero
     */
    public static Optional<CuePlay> shield(ImpactCue cue) {
        Objects.requireNonNull(cue, "cue");
        CombatCue sound = switch (cue.kind()) {
            case COLLAPSE -> CombatCue.SHIELD_COLLAPSE;
            case ABSORPTION, OVERLOAD, RECOVERY -> CombatCue.SHIELD_IMPACT;
        };
        double volume = cue.audioVolume() * CombatCueProfile.oneShot(sound).volume();
        return volume > 0.0
                ? Optional.of(new CuePlay(sound, (float) Math.min(1.0, volume), NATURAL_PITCH))
                : Optional.empty();
    }

    /**
     * A guided round leaving its tube.
     *
     * @param kind the committed munition family
     * @param config the viewer's accessibility settings
     * @return the launch to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> launch(MunitionKind kind, AccessibilityConfig config) {
        return launch(kind, config, SoundSet.RECORDED);
    }

    /**
     * Plans a committed guided-weapon launch in a sound set.
     *
     * @param kind the munition's family
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for a flak shell or a silenced viewer
     */
    public static Optional<CuePlay> launch(MunitionKind kind, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(set, "set");
        // Issue #716: a flak shell is not a guided launch. Its gun's report is flakFire, played from the turret's
        // own shot, so the generic launch stays silent rather than adding a second, wrong sound.
        if (kind == MunitionKind.FLAK) {
            return Optional.empty();
        }
        if (kind == MunitionKind.NULLSTAR && set == SoundSet.RECORDED) {
            return play(CombatCue.NULLSTAR_LAUNCH, 1.0, NATURAL_PITCH, config);
        }
        float pitch = switch (kind) {
            case TORPEDO, FLAK, NULLSTAR -> TORPEDO_PITCH;
            case MISSILE -> MISSILE_PITCH;
        };
        return play(CombatCue.TORPEDO_LAUNCH, 1.0, pitch, config);
    }

    /**
     * Plans a committed Nullstar detonation. A lighter warhead is the same blast, quieter.
     *
     * @param grade the warhead's class
     * @param config the viewer's accessibility settings
     * @return the play, or empty when the viewer's volume silences it
     */
    public static Optional<CuePlay> nullstarDetonation(ComponentGrade grade, AccessibilityConfig config) {
        Objects.requireNonNull(grade, "grade");
        double weight = switch (grade) {
            case LIGHT -> 0.6;
            case STANDARD -> 0.8;
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> 1.0;
        };
        return play(CombatCue.NULLSTAR_DETONATION, weight, heavyPitch(grade), config);
    }

    /**
     * Plans one rolling blast of a Nullstar wave that the server reported as still breaking blocks.
     *
     * @param config the viewer's accessibility settings
     * @return the play, or empty when the viewer's volume silences it
     */
    public static Optional<CuePlay> nullstarWave(AccessibilityConfig config) {
        return play(CombatCue.NULLSTAR_WAVE, 1.0, NATURAL_PITCH, config);
    }

    /** The hull impact intensity, of 255, from which a hit is the heavy slam rather than the knock. */
    static final int HEAVY_HULL_INTENSITY = 96;

    /** The hull impact intensity from which the hull is heard to open and the structure to complain. */
    static final int PENETRATING_HULL_INTENSITY = 200;

    /** Where the viewer is when a hull is struck. */
    public enum HullVantage {
        /** Not aboard the struck ship: the hit is heard through the air, as it always was. */
        OUTSIDE,
        /** Aboard the struck ship and close to the hit. */
        ABOARD_NEAR,
        /** Aboard the struck ship, elsewhere: the hit arrives through the structure. */
        ABOARD_FAR
    }

    /**
     * What one hull impact sounds like to a viewer.
     *
     * @param atImpact the sound at the struck cell, if any
     * @param toViewer sounds the viewer hears wherever they stand aboard
     */
    public record HullSound(Optional<CuePlay> atImpact, List<CuePlay> toViewer) {

        public HullSound {
            Objects.requireNonNull(atImpact, "atImpact");
            toViewer = List.copyOf(toViewer);
        }

        static HullSound silent() {
            return new HullSound(Optional.empty(), List.of());
        }
    }

    /**
     * Plans a committed hull impact from the intensity its packet carries and where the viewer is.
     *
     * <p>From outside it is a knock, a slam, or at the highest intensities the hull opening. Aboard the struck
     * ship a heavy hit is a blast beside the viewer, or its low end arriving through the structure from further
     * off, and the heaviest also make the structure groan. The classic set had no hull sound, so it plans none.
     *
     * @param intensity the packet's intensity, 0 to 255
     * @param vantage where the viewer is
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return what to play; silent for a zero intensity, the classic set, or a silenced viewer
     */
    public static HullSound hull(int intensity, HullVantage vantage, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(vantage, "vantage");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(set, "set");
        if (intensity <= 0 || set == SoundSet.CLASSIC) {
            return HullSound.silent();
        }
        int clamped = Math.min(255, intensity);
        if (clamped < HEAVY_HULL_INTENSITY) {
            return new HullSound(play(CombatCue.HULL_IMPACT_LIGHT,
                    0.5 + 0.5 * clamped / HEAVY_HULL_INTENSITY, NATURAL_PITCH, config), List.of());
        }
        double above = (clamped - HEAVY_HULL_INTENSITY) / (double) (255 - HEAVY_HULL_INTENSITY);
        double weight = 0.6 + 0.4 * above;
        boolean penetrating = clamped >= PENETRATING_HULL_INTENSITY;
        List<CuePlay> toViewer = new ArrayList<>(2);
        Optional<CuePlay> atImpact = Optional.empty();
        switch (vantage) {
            case OUTSIDE -> atImpact = play(
                    penetrating ? CombatCue.HULL_PENETRATION : CombatCue.HULL_IMPACT_HEAVY, weight, NATURAL_PITCH,
                            config);
            case ABOARD_NEAR -> atImpact = play(CombatCue.INTERNAL_EXPLOSION, weight, NATURAL_PITCH, config);
            case ABOARD_FAR -> play(CombatCue.INTERNAL_EXPLOSION_MUFFLED, weight, NATURAL_PITCH, config)
                    .ifPresent(toViewer::add);
        }
        if (penetrating && vantage != HullVantage.OUTSIDE) {
            play(CombatCue.STRUCTURAL_GROAN, 1.0, NATURAL_PITCH, config).ifPresent(toViewer::add);
        }
        return new HullSound(atImpact, toViewer);
    }

    /**
     * Plans a turret coming to rest after a real turn.
     *
     * @param grade the turret's class: a bigger mount locks lower
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> turretLock(ComponentGrade grade, AccessibilityConfig config, SoundSet set) {
        return recorded(set) ? play(CombatCue.TURRET_LOCK, 1.0, classPitch(grade), config) : Optional.empty();
    }

    /**
     * Plans a capacitor that the server reports refilling after it was drained.
     *
     * @param grade the mount's class
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> weaponCharge(ComponentGrade grade, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(grade, "grade");
        if (!recorded(set)) {
            return Optional.empty();
        }
        return switch (grade) {
            case LIGHT -> play(CombatCue.WEAPON_CHARGE, 0.8, 1.25f, config);
            case STANDARD -> play(CombatCue.WEAPON_CHARGE, 1.0, NATURAL_PITCH, config);
            case CAPITAL, SUPERCAPITAL, STRATEGIC ->
                    play(CombatCue.WEAPON_CHARGE_CAPITAL, 1.0, heavyPitch(grade), config);
        };
    }

    /**
     * The pitch the capital samples play at for a class at or above capital (ADR-0174): natural for capital,
     * lower for the two larger classes, so a supercapital or strategic mount sounds heavier than a capital one
     * from the same recorded sample. Below capital it is natural; those classes have samples of their own.
     *
     * @param grade the class
     * @return the pitch
     */
    static float heavyPitch(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD, CAPITAL -> NATURAL_PITCH;
            case SUPERCAPITAL -> 0.85f;
            case STRATEGIC -> 0.72f;
        };
    }

    /**
     * Plans a capacitor that the server reports full again.
     *
     * @param grade the mount's class
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> weaponReady(ComponentGrade grade, AccessibilityConfig config, SoundSet set) {
        return recorded(set) ? play(CombatCue.WEAPON_READY, 1.0, classPitch(grade), config) : Optional.empty();
    }

    /**
     * Plans the mechanism of a heavy mount slamming back and venting after a committed shot. A light mount has
     * no vent worth hearing.
     *
     * @param grade the mount's class
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for a light mount, the classic set, or a silenced viewer
     */
    public static Optional<CuePlay> weaponVent(ComponentGrade grade, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(grade, "grade");
        if (!recorded(set) || grade == ComponentGrade.LIGHT) {
            return Optional.empty();
        }
        return play(CombatCue.WEAPON_VENT, grade.atLeast(ComponentGrade.CAPITAL) ? 1.0 : 0.5, heavyPitch(grade),
                config);
    }

    /**
     * Plans a compartment opening to vacuum.
     *
     * @param severity how hard the server reports it venting, in {@code [0, 1]}
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> decompression(double severity, AccessibilityConfig config, SoundSet set) {
        double clamped = Double.isFinite(severity) ? Math.max(0.0, Math.min(1.0, severity)) : 0.0;
        return recorded(set) ? play(CombatCue.DECOMPRESSION, 0.6 + 0.4 * clamped, NATURAL_PITCH,
                config) : Optional.empty();
    }

    /**
     * Plans a door the server opened or closed.
     *
     * @param opened whether it opened
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> door(boolean opened, AccessibilityConfig config, SoundSet set) {
        return recorded(set)
                ? play(opened ? CombatCue.DOOR_OPEN : CombatCue.DOOR_CLOSE, 1.0, NATURAL_PITCH, config)
                : Optional.empty();
    }

    /**
     * Plans a breaker the server opened or closed.
     *
     * @param closed whether it closed
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> breaker(boolean closed, AccessibilityConfig config, SoundSet set) {
        return recorded(set)
                ? play(closed ? CombatCue.POWER_BREAKER_CLOSE : CombatCue.POWER_BREAKER_OPEN, 1.0, NATURAL_PITCH,
                        config)
                : Optional.empty();
    }

    /**
     * Plans the life support lock coming on or going off, heard at an Engineering console.
     *
     * @param on whether it came on
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> lifeSupportLock(boolean on, AccessibilityConfig config, SoundSet set) {
        return recorded(set)
                ? play(on ? CombatCue.LIFE_SUPPORT_LOCK_ON : CombatCue.LIFE_SUPPORT_LOCK_OFF, 1.0, NATURAL_PITCH,
                        config)
                : Optional.empty();
    }

    /**
     * Plans an airlock whose cycle the server reports equalising.
     *
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> airlockPump(AccessibilityConfig config, SoundSet set) {
        return recorded(set) ? play(CombatCue.AIRLOCK_PUMP, 1.0, NATURAL_PITCH, config) : Optional.empty();
    }

    /**
     * Plans a console screen opening for the viewer.
     *
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> consoleOpen(AccessibilityConfig config, SoundSet set) {
        return recorded(set) ? play(CombatCue.CONSOLE_OPEN, 1.0, NATURAL_PITCH, config) : Optional.empty();
    }

    /**
     * Plans a reactor core the client saw warm from cold, or go cold.
     *
     * @param started whether it warmed
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> reactor(boolean started, AccessibilityConfig config, SoundSet set) {
        return recorded(set)
                ? play(started ? CombatCue.SYSTEM_STARTUP : CombatCue.SYSTEM_SHUTDOWN, 1.0, NATURAL_PITCH, config)
                : Optional.empty();
    }

    private static boolean recorded(SoundSet set) {
        return Objects.requireNonNull(set, "set") == SoundSet.RECORDED;
    }

    /** A bigger mount's mechanism sounds lower: the same sample, pitched by class. */
    private static float classPitch(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 1.3f;
            case STANDARD -> 1.0f;
            case CAPITAL -> 0.7f;
            case SUPERCAPITAL -> 0.6f;
            case STRATEGIC -> 0.52f;
        };
    }

    /**
     * Plans the sound of the ship alert board rising to a severity (Issue #161's cue, Issue #168's sample).
     *
     * <p>The classic set had no alert sound, so it plans none.
     *
     * @param cue the cue the alert tracker raised
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for the classic set or a silenced viewer
     */
    public static Optional<CuePlay> alert(AlertCue cue, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(cue, "cue");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(set, "set");
        if (set == SoundSet.CLASSIC) {
            return Optional.empty();
        }
        CombatCue sound = switch (cue) {
            case CAUTION_CHIME -> CombatCue.ALERT_CAUTION;
            case WARNING_TONE -> CombatCue.ALERT_WARNING;
            case CRITICAL_KLAXON -> CombatCue.ALERT_CRITICAL;
        };
        return play(sound, cue.baseVolume(), NATURAL_PITCH, config);
    }

    /**
     * Issue #716: a flak cannon's report, by class. Each shot's pitch varies a little with its shell, so a battery's
     * rapid fire does not machine-gun one identical sample.
     *
     * @param grade the firing class
     * @param seed the shell's id
     * @param config the viewer's accessibility settings
     * @return the report to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> flakFire(ComponentGrade grade, long seed, AccessibilityConfig config) {
        Objects.requireNonNull(grade, "grade");
        CombatCue cue = switch (grade) {
            case LIGHT -> CombatCue.FLAK_FIRE_LIGHT;
            case STANDARD -> CombatCue.FLAK_FIRE_STANDARD;
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> CombatCue.FLAK_FIRE_CAPITAL;
        };
        return play(cue, 1.0, flakPitch(seed) * heavyPitch(grade), config);
    }

    /**
     * Issue #716: a flak shell bursting, by class.
     *
     * @param grade the firing class
     * @param seed the shell's id
     * @param config the viewer's accessibility settings
     * @return the burst to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> flakBurst(ComponentGrade grade, long seed, AccessibilityConfig config) {
        Objects.requireNonNull(grade, "grade");
        CombatCue cue = switch (grade) {
            case LIGHT -> CombatCue.FLAK_BURST_LIGHT;
            case STANDARD -> CombatCue.FLAK_BURST_STANDARD;
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> CombatCue.FLAK_BURST_CAPITAL;
        };
        return play(cue, 1.0, flakPitch(seed) * heavyPitch(grade), config);
    }

    /**
     * Issue #716: a flak shell passing the listener. A bigger shell is a deeper whistle.
     *
     * @param grade the firing class
     * @param config the viewer's accessibility settings
     * @return the pass to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> flakFlight(ComponentGrade grade, AccessibilityConfig config) {
        Objects.requireNonNull(grade, "grade");
        float pitch = switch (grade) {
            case LIGHT -> 1.1f;
            case STANDARD -> 1.0f;
            case CAPITAL -> 0.9f;
            case SUPERCAPITAL -> 0.8f;
            case STRATEGIC -> 0.72f;
        };
        return play(CombatCue.FLAK_FLIGHT, 1.0, pitch, config);
    }

    /** A shot's pitch: 0.92 to 1.08, from its shell, never below the profiles' 0.9. */
    static float flakPitch(long seed) {
        long mixed = seed * 0x9E3779B97F4A7C15L;
        double unit = ((mixed >>> 11) & 0xFFFF) / 65535.0;
        return (float) (0.92 + 0.16 * unit);
    }

    /**
     * A guided round striking a hull.
     *
     * @param config the viewer's accessibility settings
     * @return the strike to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> projectileImpact(AccessibilityConfig config) {
        return play(CombatCue.PROJECTILE_IMPACT, 1.0, NATURAL_PITCH, config);
    }

    /**
     * A round detonating, on a hull or shot down in flight.
     *
     * @param config the viewer's accessibility settings
     * @return the detonation to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> explosion(AccessibilityConfig config) {
        return play(CombatCue.EXPLOSION, 1.0, NATURAL_PITCH, config);
    }

    /**
     * What a torpedo or missile had left, going off on the hull behind the shield face it broke (ADR-0108 Amendment
     * 2): the same detonation a round's own explosion plays, quieter the less of the round was left.
     *
     * @param share the fraction of the round's energy left at the hull, 0 to 1
     * @param config the viewer's accessibility settings
     * @return the detonation to play, or empty for nothing left or a viewer who has muted audio
     */
    public static Optional<CuePlay> punchThrough(double share, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (!(share > 0.0)) {
            return Optional.empty();
        }
        return play(CombatCue.EXPLOSION, PUNCH_THROUGH_LEAST + (1.0 - PUNCH_THROUGH_LEAST) * Math.min(1.0, share),
                NATURAL_PITCH, config);
    }

    /** How loud a punch-through with almost nothing left is, as a share of the round's own explosion. */
    static final double PUNCH_THROUGH_LEAST = 0.35;

    /**
     * A tractor beam latching onto a hull (ADR-0072).
     *
     * @param config the viewer's accessibility settings
     * @return the latch to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorEngage(AccessibilityConfig config) {
        return play(CombatCue.TRACTOR_LATCH, 1.0, NATURAL_PITCH, config);
    }

    /** How long {@link CombatCue#TRACTOR_CHARGE} takes to its end at pitch 1, ticks. */
    public static final int TRACTOR_CHARGE_TICKS = 60;

    /**
     * An emitter beginning to charge.
     *
     * @param ticks how long it will charge
     * @param quick whether it is the quick start's one second
     * @param config the viewer's accessibility settings
     * @return the charge to play, slowed or hurried to end as the beam fires; empty when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorCharge(int ticks, boolean quick, AccessibilityConfig config) {
        if (quick) {
            return play(CombatCue.TRACTOR_CHARGE_QUICK, 1.0, NATURAL_PITCH, config);
        }
        double pitch = Math.max(0.5, Math.min(2.0, TRACTOR_CHARGE_TICKS / (double) Math.max(1, ticks)));
        return play(CombatCue.TRACTOR_CHARGE, 1.0, (float) pitch, config);
    }

    /**
     * A tractor beam ending.
     *
     * <p>A beam that <em>broke</em> &mdash; overload, range, occlusion, a shield, power, heat, a destroyed emitter or
     * target &mdash; snaps. A crew letting go, or a push that carried its target clear, has a soft sound of its own.
     *
     * @param broke whether the server ended the link on a fault, rather than on its crew's release
     *     or a completed push
     * @param config the viewer's accessibility settings
     * @return the snap or the release to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorEnd(boolean broke, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        return play(broke ? CombatCue.TRACTOR_SNAP : CombatCue.TRACTOR_RELEASE, 1.0, NATURAL_PITCH, config);
    }

    /**
     * One of the tractor's one-shots (tractor v2): the boot, fire, latch, strain, snap, trip, power down, close or
     * release. The charge is {@link #tractorCharge}, which is timed to end as the beam fires.
     *
     * @param cue a tractor one-shot
     * @param config the viewer's accessibility settings
     * @return the cue to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorCue(CombatCue cue, AccessibilityConfig config) {
        Objects.requireNonNull(cue, "cue");
        if (!cue.name().startsWith("TRACTOR_") || cue.looping()) {
            throw new IllegalArgumentException("not a tractor one-shot: " + cue);
        }
        return play(cue, 1.0, NATURAL_PITCH, config);
    }

    /**
     * Whether a cue whose source is this far from the listener could be heard at all.
     *
     * <p>Asked before a play spends any rate-limit budget: a shield collapse on a ship out of earshot
     * must not take one of the cue's few concurrent voices from the collapse next to the viewer, and
     * an engine loop nobody can hear must not hold one of the few loop slots.
     *
     * @param cue the cue
     * @param distanceSquared the squared distance in blocks from the listener to the sound's source
     * @return true when the source is within {@link CombatCueProfile#audibleBlocks}
     */
    public static boolean audible(CombatCue cue, double distanceSquared) {
        double range = CombatCueProfile.audibleBlocks(cue);
        return distanceSquared <= range * range;
    }

    /**
     * A handheld phaser cue (ADR-0149), weighted and pitched by what it plays for: the setting's output for a
     * discharge, the weapon's size for its handling.
     *
     * @param cue one of the handheld cues
     * @param weight 0..1 share of the cue's profile volume
     * @param pitch the pitch, no lower than the cue's profile allows for
     * @param config the viewer's accessibility settings
     * @return the cue to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> personal(CombatCue cue, double weight, float pitch, AccessibilityConfig config) {
        Objects.requireNonNull(cue, "cue");
        float lowest = (float) CombatCueProfile.oneShot(cue).minPitch();
        return play(cue, Math.max(0.0, Math.min(1.0, weight)), Math.max(lowest, pitch), config);
    }

    /** The one place a cue's volume is decided, so the accessibility damping cannot be skipped. */
    private static Optional<CuePlay> play(
            CombatCue cue, double weight, float pitch, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        double volume = config.scaleVolume(CombatCueProfile.oneShot(cue).volume() * weight);
        return volume > 0.0
                ? Optional.of(new CuePlay(cue, (float) Math.min(1.0, volume), pitch))
                : Optional.empty();
    }
}

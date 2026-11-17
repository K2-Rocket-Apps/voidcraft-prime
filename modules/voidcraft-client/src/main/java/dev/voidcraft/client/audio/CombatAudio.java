package dev.voidcraft.client.audio;

import dev.voidcraft.client.alert.AlertCue;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects.ImpactCue;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponKind;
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
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(set, "set");
        boolean classic = set == SoundSet.CLASSIC;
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
            case CAPITAL -> 1.0;
        };
        return play(CombatCue.NULLSTAR_DETONATION, weight, NATURAL_PITCH, config);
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

    /**
     * Plans a committed hull impact from the intensity its packet carries.
     *
     * <p>The classic set had no hull sound, so it plans none.
     *
     * @param intensity the packet's intensity, 0 to 255
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the play, or empty for a zero intensity, the classic set, or a silenced viewer
     */
    public static Optional<CuePlay> hullImpact(int intensity, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(set, "set");
        if (intensity <= 0 || set == SoundSet.CLASSIC) {
            return Optional.empty();
        }
        int clamped = Math.min(255, intensity);
        if (clamped < HEAVY_HULL_INTENSITY) {
            return play(CombatCue.HULL_IMPACT_LIGHT, 0.5 + 0.5 * clamped / HEAVY_HULL_INTENSITY, NATURAL_PITCH, config);
        }
        double above = (clamped - HEAVY_HULL_INTENSITY) / (double) (255 - HEAVY_HULL_INTENSITY);
        return play(CombatCue.HULL_IMPACT_HEAVY, 0.6 + 0.4 * above, NATURAL_PITCH, config);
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
            case CAPITAL -> CombatCue.FLAK_FIRE_CAPITAL;
        };
        return play(cue, 1.0, flakPitch(seed), config);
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
            case CAPITAL -> CombatCue.FLAK_BURST_CAPITAL;
        };
        return play(cue, 1.0, flakPitch(seed), config);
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
     * A tractor beam latching onto a hull (ADR-0072).
     *
     * @param config the viewer's accessibility settings
     * @return the latch to play, or empty when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorEngage(AccessibilityConfig config) {
        return play(CombatCue.TRACTOR_ENGAGE, 1.0, NATURAL_PITCH, config);
    }

    /**
     * A tractor beam ending.
     *
     * <p>Only a beam that <em>broke</em> — overload, range, occlusion, a shield, power, heat, a
     * destroyed emitter or target — snaps. A crew releasing its own beam, or a push carrying its
     * target clear, is a deliberate end and is silent, for the reason a lock-lost cue is not raised
     * for a crew's own undesignation: an alarm that also sounds for what the crew just chose to do is
     * one they learn to ignore.
     *
     * @param broke whether the server ended the link on a fault, rather than on its crew's release
     *     or a completed push
     * @param config the viewer's accessibility settings
     * @return the snap to play, or empty for a deliberate end or when the viewer has muted audio
     */
    public static Optional<CuePlay> tractorEnd(boolean broke, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        return broke ? play(CombatCue.TRACTOR_BREAK, 1.0, NATURAL_PITCH, config) : Optional.empty();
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

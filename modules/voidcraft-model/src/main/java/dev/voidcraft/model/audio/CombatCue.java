package dev.voidcraft.model.audio;

import java.util.Objects;

/**
 * The combat outcomes Issue #168 gives their own Voidcraft sound, one member per registered
 * {@code voidcraft:} sound event.
 *
 * <p>This is the single list every layer keys off: the Fabric common module registers one
 * {@code SoundEvent} per member, the client asset resources carry one {@code sounds.json} entry per
 * member, and {@code ClientAssetCompletenessTest} walks this enum to prove both exist. Adding a cue
 * here without its registration, its {@code sounds.json} entry, or its files fails the build, and
 * that is deliberate: the alternative is a cue that plays silence, or Minecraft's missing-sound
 * warning, in a live engagement.
 *
 * <p><b>Only cues with a committed call site are members.</b> Issue #168 lists eleven; three of
 * them (point-defense burst, target lock acquired and lost, critical warning) have no authoritative
 * client-side signal to bind to yet, and a member with no caller would be exactly the placeholder
 * registry {@code AGENTS.md} prohibits. They join this enum in the change that gives them a call
 * site.
 *
 * <p>The tractor beam's three cues (ADR-0072, issue #274) were registered one change before their
 * call site, which the tractor beam packet's receiver (ADR-0073, issue #277) now is: the latch and
 * the break play from {@code TractorBeamClientNetworking}, the hum from {@code TractorLoopClient}.
 *
 * <p>Nothing here names a Minecraft type: the enum is plain data so the model, the presentation
 * module, and the registration module can all agree on it.
 */
public enum CombatCue {

    /** A beam or spinal weapon discharging; the weapon's kind picks the pitch and weight. */
    BEAM_DISCHARGE("combat.beam_discharge", false),

    /** An energy weapon striking a cell. */
    BEAM_IMPACT("combat.beam_impact", false),

    /** A shield region absorbing a hit without collapsing. */
    SHIELD_IMPACT("combat.shield_impact", false),

    /** A shield region collapsing. */
    SHIELD_COLLAPSE("combat.shield_collapse", false),

    /** A guided round leaving its tube. */
    TORPEDO_LAUNCH("combat.torpedo_launch", false),

    /** A guided round striking a hull. */
    PROJECTILE_IMPACT("combat.projectile_impact", false),

    /** A round detonating: on a hull, or shot down in flight. */
    EXPLOSION("combat.explosion", false),

    /** A ship's engine burn, sustained for as long as the server says it is applying thrust. */
    THRUSTER_LOOP("combat.thruster_loop", true),

    /**
     * A phaser array discharging (Issue #272, ADR-0071): a sustained, warbling sweep rather than the
     * turret's zap, so a bank of arrays firing reads apart from a turret by ear as well as by colour.
     * Called for every committed {@code PHASER_ARRAY} discharge on {@code voidcraft:weapon_fire}.
     */
    PHASER_FIRE("combat.phaser_fire", false),

    /** A tractor beam latching onto a hull. */
    TRACTOR_ENGAGE("combat.tractor_engage", false),

    /** A latched tractor beam's hum, sustained for as long as the server says the beam holds. */
    TRACTOR_LOOP("combat.tractor_loop", true),

    /** A tractor beam breaking — never a crew's own release, which is not an event to alarm anyone with. */
    TRACTOR_BREAK("combat.tractor_break", false);

    private final String eventPath;
    private final boolean looping;

    CombatCue(String eventPath, boolean looping) {
        this.eventPath = Objects.requireNonNull(eventPath, "eventPath");
        this.looping = looping;
    }

    /**
     * The sound event's path within the {@code voidcraft} namespace, and its {@code sounds.json} key.
     *
     * @return a dotted lower-case path, always starting {@code combat.}
     */
    public String eventPath() {
        return eventPath;
    }

    /**
     * Whether this cue is a sustained loop that something must start and stop, rather than a
     * one-shot that plays itself out.
     *
     * @return true only for the engine burn and the tractor beam's hum
     */
    public boolean looping() {
        return looping;
    }
}

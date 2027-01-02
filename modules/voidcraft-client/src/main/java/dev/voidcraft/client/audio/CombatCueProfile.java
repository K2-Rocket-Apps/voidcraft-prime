package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Objects;

/**
 * The tuning of one one-shot cue: how loud it is at full scale, how low it is ever played, and the
 * budget {@link CueRateLimiter} spends on it.
 *
 * <p><b>The duration is the load-bearing number.</b> A one-shot occupies a voice from the tick it
 * starts until its sample ends, and the concurrency budget is only true if
 * {@link #maxDurationTicks()} is at least as long as the file actually plays. It is sized for the
 * cue's lowest pitch, because a sample played at 0.6 lasts 1/0.6 as long. {@code
 * ClientAssetCompletenessTest} reads each {@code .ogg}'s real length and fails when a file outruns
 * its profile, so this table cannot quietly drift from the assets.
 *
 * <p><b>The budget is per cue, not shared.</b> The per-tick and concurrent caps hold for one cue at a
 * time, so a flood of beam sparks can never crowd out the shield collapse that follows it. The
 * worst case the whole system can ever sound at once is the sum of {@link #maxConcurrent()} over
 * the one-shots, plus {@link EngineSoundController#MAX_LOOPS} engine loops and
 * {@link TractorLoopController#MAX_LOOPS} tractor hums.
 *
 * @param volume the cue's volume at full viewer volume, before any per-play weighting, in {@code (0, 1]}
 * @param minPitch the lowest pitch any play of this cue uses, which the duration is sized for
 * @param maxDurationTicks how many client ticks the longest sample lasts at {@code minPitch}
 * @param maxPerTick the most plays of this cue admitted in one tick
 * @param maxConcurrent the most voices of this cue admitted while earlier ones are still sounding
 */
public record CombatCueProfile(
        double volume, double minPitch, int maxDurationTicks, int maxPerTick, int maxConcurrent) {

    public CombatCueProfile {
        if (!(volume > 0.0) || volume > 1.0) {
            throw new IllegalArgumentException("volume must be in (0, 1], got " + volume);
        }
        if (!(minPitch >= 0.5) || minPitch > 2.0) {
            throw new IllegalArgumentException("minPitch must be in [0.5, 2], got " + minPitch);
        }
        if (maxDurationTicks <= 0 || maxPerTick <= 0 || maxConcurrent <= 0) {
            throw new IllegalArgumentException("a profile's budgets must be positive");
        }
    }

    /**
     * How far a cue is heard, in blocks: the distance at which the sound engine's linear attenuation
     * reaches silence.
     *
     * <p>This is the number {@code sounds.json} declares as each sample's {@code attenuation_distance}
     * — {@code ClientAssetCompletenessTest} fails when the two disagree — and it is the one knob that
     * sets reach. Every combat cue plays at volume 1 or less, and the engine's reach is {@code
     * max(volume, 1) * attenuation_distance}, so the {@code SoundEvent}'s own range is never
     * consulted and an unset distance would leave every cue at vanilla's 16 blocks. That is short for
     * a fight between ships tens of blocks long: a torpedo detonating alongside a hull would be
     * silent from the far end of it.
     *
     * <p>The client also declines to play, and to spend rate-limit budget on, a cue whose source is
     * past this range, so voices nobody could hear never crowd out ones somebody can. The values are
     * design tunables chosen by measurement of nothing but intent — heavier events carry further —
     * and have not been judged by ear.
     *
     * @param cue any cue, the engine loop included
     * @return the reach in blocks: at least 16, but for the three transporter cues plan section 15.1 keeps within 8 m
     */
    public static int audibleBlocks(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        return switch (cue) {
            case BEAM_DISCHARGE, BEAM_IMPACT, PHASER_FIRE -> 48;
            case TRACTOR_BOOT, TRACTOR_CHARGE, TRACTOR_CHARGE_QUICK, TRACTOR_FIRE, TRACTOR_LATCH, TRACTOR_HUM,
                    TRACTOR_STRAIN, TRACTOR_SNAP, TRACTOR_TRIP, TRACTOR_POWER_DOWN, TRACTOR_CLOSE, TRACTOR_RELEASE,
                    TRACTOR_PUSH, TRACTOR_REEL, TRACTOR_DOCK_CLAMP, TRACTOR_SEEK, TRACTOR_LOCK, TRACTOR_HOT,
                    TRACTOR_ALARM, TRACTOR_COUGH, TRACTOR_SURGE, TRACTOR_LAMPS, TRACTOR_HUM_SECOND, TRACTOR_TOW -> 48;
            // ADR-0189: main and lift engines are heard to 96 m, maneuvering engines and thrusters to 48 m, and a
            // sort's ignite, surge and cut as far as its burn; a puff and a cough are a thruster's reach.
            case ENGINE_MAIN_LOOP, ENGINE_LIFT_LOOP, ENGINE_MAIN_IGNITE, ENGINE_LIFT_IGNITE, ENGINE_MAIN_SURGE,
                    ENGINE_MAIN_CUT, ENGINE_LIFT_CUT -> 96;
            case ENGINE_MANEUVER_LOOP, ENGINE_THRUSTER_LOOP, ENGINE_MANEUVER_IGNITE, ENGINE_MANEUVER_CUT,
                    ENGINE_THRUSTER_PUFF_1, ENGINE_THRUSTER_PUFF_2, ENGINE_THRUSTER_PUFF_3, ENGINE_COUGH_1,
                    ENGINE_COUGH_2 -> 48;
            case SHIELD_IMPACT -> 32;
            case SHIELD_COLLAPSE, TORPEDO_LAUNCH, PROJECTILE_IMPACT -> 64;
            case EXPLOSION -> 96;
            // ADR-0149: a person's weapon carries a deck or two, not across a fleet.
            case PHASER_RIFLE_DISCHARGE -> 40;
            case PHASER_PISTOL_DISCHARGE -> 32;
            case PHASER_STUN_DISCHARGE -> 28;
            case PHASER_CUTTING, PHASER_IMPACT_BODY, PHASER_IMPACT_STUN, PHASER_IMPACT_SURFACE -> 20;
            case PHASER_OVERHEAT, ARMORY_DOCK -> 16;
            // ADR-0152: a console's cues are for the room it stands in; a beam's for the decks around the pad.
            case TRANSPORTER_CONSOLE_ACTIVATE, TRANSPORTER_TARGET_SELECT, TRANSPORTER_LOCK_ACQUIRED,
                    TRANSPORTER_COMPLETE, TRANSPORTER_ABORT, TRANSPORTER_INTERFERENCE, TRANSPORTER_EMERGENCY_RECALL,
                    TRANSPORTER_INTRUDER_ALERT -> 16;
            // Plan section 15.1: the involuntary warning is for its target and those within 8 m, and an inhibitor's
            // refusal for the operator at the console; neither carries past the room.
            case TRANSPORTER_INVOLUNTARY_WARNING, TRANSPORTER_INHIBITOR_BLOCKED, TRANSPORTER_CORE_HUM -> 8;
            // Plan section 15.1: a part's failure, its charge and its scan are heard about the room and the corridor.
            case TRANSPORTER_EQUIPMENT_FAILURE, TRANSPORTER_CHARGE, TRANSPORTER_SENSOR_SCAN -> 16;
            case TRANSPORTER_ENERGIZE, TRANSPORTER_DEMATERIALIZE, TRANSPORTER_TRANSFER, TRANSPORTER_MATERIALIZE -> 24;
            case PHASER_EQUIP, PHASER_SETTING, PHASER_CELL_SWAP, PHASER_EMPTY, PHASER_LOW_ENERGY -> 16;
            // Issue #716: a bigger gun is heard further; a passing shell only by those it passes.
            case FLAK_FIRE_LIGHT -> 48;
            case FLAK_FIRE_STANDARD, FLAK_BURST_LIGHT -> 64;
            case FLAK_BURST_STANDARD -> 80;
            case FLAK_FIRE_CAPITAL -> 96;
            case FLAK_BURST_CAPITAL -> 112;
            case FLAK_FLIGHT -> 24;
            // The spinal mount and the Nullstar's launch carry as far as a capital gun; its detonation is the
            // loudest event in the game and its wave rolls on behind it.
            case SPINAL_DISCHARGE, NULLSTAR_LAUNCH -> 96;
            case NULLSTAR_DETONATION -> 256;
            case NULLSTAR_WAVE -> 128;
            case HULL_IMPACT_LIGHT -> 32;
            // Issue #43: the crew's cues are played to them where they stand; the jump and the drop-out are also heard
            // at the hull, as far as the flash is seen to matter.
            case WARP_ARM, WARP_READY, WARP_ENGAGE, WARP_ABORT, WARP_TRANSIT -> 16;
            case WARP_JUMP, WARP_DROP_OUT -> 160;
            case WARP_MOVIE_ENGAGE, WARP_MOVIE_TRANSIT, WARP_MOVIE_DROP_OUT -> 16;
            case WARP_MOVIE_DEPART, WARP_MOVIE_ARRIVE -> 160;
            case TRANSWARP_MOVIE_ENGAGE, TRANSWARP_MOVIE_TRANSIT, TRANSWARP_MOVIE_DROP_OUT -> 16;
            case RIPTIDE_MOVIE_ENGAGE, RIPTIDE_MOVIE_TRANSIT, RIPTIDE_MOVIE_STREAM, RIPTIDE_MOVIE_RELEASE,
                    RIPTIDE_MOVIE_DROP_OUT -> 16;
            case RIPTIDE_MOVIE_DEPART, RIPTIDE_MOVIE_OPEN, RIPTIDE_MOVIE_ARRIVE -> 160;
            case TRANSWARP_MOVIE_DEPART, TRANSWARP_MOVIE_OPEN, TRANSWARP_MOVIE_ARRIVE -> 160;
            case HULL_IMPACT_HEAVY -> 64;
            // Alerts sound at the listener, so their reach only has to cover the camera's own offset.
            case ALERT_CAUTION, ALERT_WARNING, ALERT_CRITICAL -> 16;
            // A turret's motor carries as far as its class is big; a lock clunk and a charge stay near the mount.
            case TURRET_TRAVERSE_LIGHT, WEAPON_READY -> 24;
            case TURRET_TRAVERSE_STANDARD, TURRET_LOCK, WEAPON_CHARGE -> 32;
            case TURRET_TRAVERSE_CAPITAL, WEAPON_CHARGE_CAPITAL, WEAPON_VENT -> 48;
            case PHASER_FIRE_LIGHT -> 40;
            case PHASER_FIRE_CAPITAL, BEAM_DISCHARGE_CAPITAL -> 80;
            case NULLSTAR_FLIGHT, HULL_PENETRATION -> 96;
            // Heard only by someone aboard: beside the blast, or through the structure at the listener.
            case INTERNAL_EXPLOSION -> 24;
            case INTERNAL_EXPLOSION_MUFFLED, STRUCTURAL_GROAN, CONSOLE_OPEN, VENT_LOOP, CONSOLE_LOOP -> 16;
            case DECOMPRESSION -> 48;
            // Ambience is local: a reactor fills its room; a vent or a console is heard only close by, at the
            // 16-block floor every cue keeps and at a low level.
            case REACTOR_HUM, SYSTEM_STARTUP, SYSTEM_SHUTDOWN -> 32;
            case MACHINERY_LOOP -> 20;
            case DOOR_OPEN, DOOR_CLOSE, AIRLOCK_PUMP -> 24;
            // Issue #684: a collision carries by how hard it was; a scrape and a field's thrum stay close.
            case COLLISION_BUMP, COLLISION_FIELD_THRUM -> 32;
            case COLLISION_SCRAPE_START, COLLISION_SCRAPE_LOOP, COLLISION_SCRAPE_END, COLLISION_SHIELD_CRACKLE -> 48;
            case COLLISION_IMPACT_MODERATE -> 64;
            case COLLISION_IMPACT_HEAVY, COLLISION_CRUSH, COLLISION_LANDING_THUD, COLLISION_GEAR_FAILURE -> 96;
            case COLLISION_IMPACT_SEVERE -> 128;
            // A breaker is heard down its corridor, as a door is; the lock only at the Engineering consoles.
            case POWER_BREAKER_OPEN, POWER_BREAKER_CLOSE -> 24;
            case LIFE_SUPPORT_LOCK_ON, LIFE_SUPPORT_LOCK_OFF -> 16;
        };
    }

    /**
     * The budget of a one-shot cue as a sound set plays it.
     *
     * <p>A voice is counted as sounding for the profile's duration, so the classic set's shorter samples keep the
     * shorter durations they were sized with: sharing the recorded set's would refuse classic plays the old
     * budgets admitted.
     *
     * @param cue the cue
     * @param set the viewer's sound set
     * @return the profile the limiter and the asset gate hold that set's sample to
     */
    public static CombatCueProfile oneShot(CombatCue cue, SoundSet set) {
        Objects.requireNonNull(cue, "cue");
        Objects.requireNonNull(set, "set");
        return set.eventPath(cue).isPresent() ? classicOneShot(cue) : oneShot(cue);
    }

    /** The budgets the replaced samples shipped with (Issue #168, ADR-0071, Issue #716). */
    private static CombatCueProfile classicOneShot(CombatCue cue) {
        return switch (cue) {
            // 0.50 s at the spinal mount's pitch of 0.6 -> 17 ticks.
            case BEAM_DISCHARGE -> new CombatCueProfile(1.0, 0.6, 17, 2, 4);
            case PHASER_FIRE, EXPLOSION -> oneShot(cue);
            case FLAK_FIRE_LIGHT -> new CombatCueProfile(0.8, 0.9, 9, 3, 6);
            case FLAK_FIRE_STANDARD -> new CombatCueProfile(0.9, 0.9, 13, 2, 5);
            case FLAK_FIRE_CAPITAL -> new CombatCueProfile(1.0, 0.9, 21, 2, 3);
            case FLAK_BURST_LIGHT -> new CombatCueProfile(0.8, 0.9, 15, 3, 6);
            case FLAK_BURST_STANDARD -> new CombatCueProfile(0.9, 0.9, 21, 2, 5);
            case FLAK_BURST_CAPITAL -> new CombatCueProfile(1.0, 0.9, 35, 2, 4);
            default -> throw new IllegalArgumentException(cue + " keeps no classic sample");
        };
    }

    /**
     * The profile of a one-shot cue.
     *
     * @param cue a cue that plays itself out
     * @return its tuning
     * @throws IllegalArgumentException if the cue is a looping engine burn, which is not budgeted
     *     per play but per ship and sort by {@link EngineSoundController}, or the tractor beam's hum, which
     *     {@link TractorLoopController} budgets per emitter the same way
     */
    public static CombatCueProfile oneShot(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        return switch (cue) {
            // Sample 0.50 s at pitch 0.6 (the spinal mount) -> 0.83 s -> 17 ticks.
            // The recorded beam is 0.78 s and only ever a beam turret's, at pitch 1.1 -> 15 ticks. The classic set
            // plays this cue at pitch 0.6 for a spinal mount, with its own profile (classicOneShot).
            case BEAM_DISCHARGE -> new CombatCueProfile(1.0, 1.1, 15, 2, 4);
            // Sample 0.40 s at pitch 1.0 -> 8 ticks.
            case BEAM_IMPACT -> new CombatCueProfile(0.8, 1.0, 8, 2, 4);
            // Sample 0.70 s at pitch 1.0 -> 14 ticks. Severity scales it further, in the cue.
            case SHIELD_IMPACT -> new CombatCueProfile(1.0, 1.0, 14, 2, 3);
            // Sample 1.80 s at pitch 1.0 -> 36 ticks.
            case SHIELD_COLLAPSE -> new CombatCueProfile(1.0, 1.0, 36, 1, 2);
            // Sample 1.40 s at pitch 0.9 (the torpedo) -> 1.56 s -> 32 ticks.
            case TORPEDO_LAUNCH -> new CombatCueProfile(0.9, 0.9, 32, 2, 3);
            // Sample 0.60 s at pitch 1.0 -> 12 ticks.
            case PROJECTILE_IMPACT -> new CombatCueProfile(0.9, 1.0, 12, 2, 3);
            // The recorded sample is 2.20 s and the classic one 2.30 s, at pitch 1.0: both inside 48 ticks.
            case EXPLOSION -> new CombatCueProfile(1.0, 1.0, 48, 1, 3);
            // Sample 0.70 s at pitch 1.0 -> 14 ticks. A bank of arrays fires several at once, so it
            // admits more voices a tick than the single turret does.
            case PHASER_FIRE -> new CombatCueProfile(0.9, 1.0, 14, 3, 5);
            // The tractor's (tools/tractor/render_sounds.py), each file's length rounded up a tick. A group fires as
            // one, so few voices are enough: its beams' sounds would only pile up.
            case TRACTOR_BOOT -> new CombatCueProfile(0.8, 1.0, 68, 1, 2);
            // 3.60 s at pitch 0.5, the slowest class -> 144 ticks.
            case TRACTOR_CHARGE -> new CombatCueProfile(0.8, 0.5, 145, 1, 2);
            case TRACTOR_CHARGE_QUICK -> new CombatCueProfile(0.8, 1.0, 33, 1, 2);
            case TRACTOR_FIRE -> new CombatCueProfile(1.0, 1.0, 49, 1, 2);
            case TRACTOR_LATCH -> new CombatCueProfile(1.0, 1.0, 45, 1, 2);
            case TRACTOR_STRAIN -> new CombatCueProfile(0.9, 1.0, 69, 1, 1);
            case TRACTOR_SNAP -> new CombatCueProfile(1.0, 1.0, 61, 1, 2);
            case TRACTOR_TRIP -> new CombatCueProfile(1.0, 1.0, 73, 1, 2);
            case TRACTOR_POWER_DOWN -> new CombatCueProfile(0.8, 1.0, 81, 1, 2);
            case TRACTOR_CLOSE -> new CombatCueProfile(0.7, 1.0, 41, 1, 2);
            case TRACTOR_RELEASE -> new CombatCueProfile(0.8, 1.0, 61, 1, 2);
            case TRACTOR_DOCK_CLAMP -> new CombatCueProfile(1.0, 1.0, 61, 1, 1);
            case TRACTOR_SEEK -> new CombatCueProfile(0.8, 1.0, 21, 1, 1);
            case TRACTOR_LOCK -> new CombatCueProfile(0.8, 1.0, 39, 1, 1);
            case TRACTOR_HOT -> new CombatCueProfile(0.8, 1.0, 29, 1, 1);
            case TRACTOR_ALARM -> new CombatCueProfile(0.8, 1.0, 49, 1, 1);
            case TRACTOR_COUGH -> new CombatCueProfile(0.8, 1.0, 37, 1, 1);
            case TRACTOR_SURGE -> new CombatCueProfile(0.8, 1.0, 121, 1, 1);
            case TRACTOR_LAMPS -> new CombatCueProfile(0.8, 1.0, 15, 1, 1);
            // ADR-0149's handheld cues. Each duration is the file's length at its lowest pitch, rounded up.
            // Pistol discharge 0.35 s at pitch 0.8 -> 9 ticks; several crew may fire in one tick.
            case PHASER_PISTOL_DISCHARGE -> new CombatCueProfile(0.85, 0.8, 10, 4, 6);
            // Rifle discharge 0.50 s at pitch 0.8 -> 13 ticks.
            case PHASER_RIFLE_DISCHARGE -> new CombatCueProfile(0.95, 0.8, 14, 3, 5);
            // Stun discharge 0.40 s at pitch 0.9 -> 9 ticks.
            case PHASER_STUN_DISCHARGE -> new CombatCueProfile(0.8, 0.9, 10, 3, 4);
            // Cutting pulse 0.55 s at pitch 1.0 -> 11 ticks; two a second from each torch.
            case PHASER_CUTTING -> new CombatCueProfile(0.8, 1.0, 12, 2, 4);
            // Body impact 0.25 s -> 5 ticks.
            case PHASER_IMPACT_BODY -> new CombatCueProfile(0.8, 1.0, 6, 3, 4);
            // Stun impact 0.35 s -> 7 ticks.
            case PHASER_IMPACT_STUN -> new CombatCueProfile(0.8, 1.0, 8, 3, 4);
            // Surface impact 0.30 s at pitch 0.8 -> 8 ticks.
            case PHASER_IMPACT_SURFACE -> new CombatCueProfile(0.7, 0.8, 8, 3, 4);
            // Equip 0.40 s at pitch 0.85 -> 10 ticks.
            case PHASER_EQUIP -> new CombatCueProfile(0.6, 0.85, 10, 1, 2);
            // Setting click 0.12 s at pitch 0.7 -> 4 ticks.
            case PHASER_SETTING -> new CombatCueProfile(0.5, 0.7, 4, 2, 2);
            // Cell swap 0.80 s -> 16 ticks.
            case PHASER_CELL_SWAP -> new CombatCueProfile(0.7, 1.0, 17, 1, 2);
            // Dry click 0.15 s -> 3 ticks.
            case PHASER_EMPTY -> new CombatCueProfile(0.6, 1.0, 4, 1, 2);
            // Thermal trip 1.00 s -> 20 ticks.
            case PHASER_OVERHEAT -> new CombatCueProfile(0.7, 1.0, 21, 1, 2);
            // Low-energy chirp 0.30 s -> 6 ticks.
            case PHASER_LOW_ENERGY -> new CombatCueProfile(0.5, 1.0, 7, 1, 1);
            // Armory dock 0.50 s at pitch 0.9 -> 12 ticks.
            case ARMORY_DOCK -> new CombatCueProfile(0.7, 0.9, 12, 1, 2);
            // ADR-0152's transporter cues: each file's length at pitch 1.0, rounded up a tick. The console's own three
            // are heard only by its seat; the pad cues admit four, because a Bastion group beams four at once.
            case TRANSPORTER_CONSOLE_ACTIVATE -> new CombatCueProfile(0.6, 1.0, 7, 1, 2);
            case TRANSPORTER_TARGET_SELECT -> new CombatCueProfile(0.5, 1.0, 5, 1, 2);
            case TRANSPORTER_LOCK_ACQUIRED -> new CombatCueProfile(0.7, 1.0, 11, 1, 2);
            case TRANSPORTER_ENERGIZE -> new CombatCueProfile(0.9, 1.0, 17, 4, 4);
            case TRANSPORTER_DEMATERIALIZE -> new CombatCueProfile(0.9, 1.0, 21, 4, 4);
            case TRANSPORTER_TRANSFER -> new CombatCueProfile(0.9, 1.0, 9, 4, 4);
            case TRANSPORTER_MATERIALIZE -> new CombatCueProfile(0.9, 1.0, 21, 4, 4);
            case TRANSPORTER_COMPLETE -> new CombatCueProfile(0.7, 1.0, 11, 4, 4);
            case TRANSPORTER_ABORT -> new CombatCueProfile(0.8, 1.0, 15, 4, 4);
            // A scrambler's crackle and a degraded lock: one at a time a source, quiet, 0.60 s -> 13 ticks.
            case TRANSPORTER_INTERFERENCE -> new CombatCueProfile(0.4, 1.0, 13, 1, 2);
            // The involuntary warning: 1.00 s, replayed each second of the warning by the server -> 21 ticks.
            case TRANSPORTER_INVOLUNTARY_WARNING -> new CombatCueProfile(0.9, 1.0, 21, 1, 2);
            // An emergency extraction energizing: 0.90 s -> 19 ticks.
            case TRANSPORTER_EMERGENCY_RECALL -> new CombatCueProfile(0.9, 1.0, 19, 2, 2);
            // The intruder alert, once a boarding: 1.20 s -> 25 ticks.
            case TRANSPORTER_INTRUDER_ALERT -> new CombatCueProfile(1.0, 1.0, 25, 1, 2);
            // An inhibitor's refusal, for the operator: 0.60 s -> 13 ticks.
            case TRANSPORTER_INHIBITOR_BLOCKED -> new CombatCueProfile(0.7, 1.0, 13, 1, 2);
            // Issue #43's warp cues, at pitch 1.0, each file's length rounded up a tick; one ship's drive at a time a
            // viewer, so two voices at most.
            case WARP_ARM -> new CombatCueProfile(0.7, 1.0, 27, 1, 2);
            case WARP_READY -> new CombatCueProfile(0.6, 1.0, 17, 1, 2);
            case WARP_ENGAGE -> new CombatCueProfile(0.9, 1.0, 62, 1, 2);
            case WARP_JUMP -> new CombatCueProfile(1.0, 1.0, 35, 2, 3);
            case WARP_DROP_OUT -> new CombatCueProfile(1.0, 1.0, 31, 2, 3);
            case WARP_ABORT -> new CombatCueProfile(0.8, 1.0, 23, 1, 2);
            case WARP_TRANSIT -> throw new IllegalArgumentException(
                    "subspace transit is a loop the warp client starts and stops, not a one-shot");
            // The Movie's warp sound (scripts/warp-sound/render.mjs), each file's length rounded up a tick.
            case WARP_MOVIE_ENGAGE -> new CombatCueProfile(1.0, 1.0, 151, 1, 2);
            case WARP_MOVIE_DROP_OUT -> new CombatCueProfile(1.0, 1.0, 181, 1, 2);
            case WARP_MOVIE_DEPART -> new CombatCueProfile(1.0, 1.0, 141, 2, 3);
            case WARP_MOVIE_ARRIVE -> new CombatCueProfile(1.0, 1.0, 93, 2, 3);
            case TRANSWARP_MOVIE_ENGAGE -> new CombatCueProfile(1.0, 1.0, 159, 1, 2);
            case TRANSWARP_MOVIE_DROP_OUT -> new CombatCueProfile(1.0, 1.0, 209, 1, 2);
            case TRANSWARP_MOVIE_DEPART -> new CombatCueProfile(1.0, 1.0, 149, 2, 3);
            case TRANSWARP_MOVIE_OPEN -> new CombatCueProfile(1.0, 1.0, 49, 2, 3);
            case TRANSWARP_MOVIE_ARRIVE -> new CombatCueProfile(1.0, 1.0, 91, 2, 3);
            case RIPTIDE_MOVIE_ENGAGE -> new CombatCueProfile(1.0, 1.0, 153, 1, 2);
            case RIPTIDE_MOVIE_STREAM -> new CombatCueProfile(1.0, 1.0, 141, 1, 2);
            case RIPTIDE_MOVIE_RELEASE -> new CombatCueProfile(1.0, 1.0, 61, 1, 2);
            case RIPTIDE_MOVIE_DROP_OUT -> new CombatCueProfile(1.0, 1.0, 181, 1, 2);
            case RIPTIDE_MOVIE_DEPART -> new CombatCueProfile(1.0, 1.0, 143, 2, 3);
            case RIPTIDE_MOVIE_OPEN -> new CombatCueProfile(1.0, 1.0, 49, 2, 3);
            case RIPTIDE_MOVIE_ARRIVE -> new CombatCueProfile(1.0, 1.0, 95, 2, 3);
            case WARP_MOVIE_TRANSIT, TRANSWARP_MOVIE_TRANSIT, RIPTIDE_MOVIE_TRANSIT ->
                    throw new IllegalArgumentException(
                            "the Movie's warp bed is a loop the warp client starts and stops, not a one-shot");
            case ENGINE_MAIN_LOOP, ENGINE_MANEUVER_LOOP, ENGINE_LIFT_LOOP, ENGINE_THRUSTER_LOOP ->
                    throw new IllegalArgumentException(
                            "an engine burn is a loop budgeted per ship and sort by EngineSoundController");
            // ADR-0189's engine one-shots (scripts/render-engine-sounds.py), played at pitch 1.0, each file's length
            // rounded up a tick. A bank is one sound and a ship's sort repeats none within 0.4 s, so a fleet needs few
            // voices; a puff is short and a ship fires many thrusters, so it admits the most.
            // Main ignite 2.20 s -> 44 ticks; maneuvering 1.00 s -> 20; lift 2.00 s -> 40.
            case ENGINE_MAIN_IGNITE -> new CombatCueProfile(1.0, 1.0, 45, 2, 3);
            case ENGINE_MANEUVER_IGNITE -> new CombatCueProfile(0.8, 1.0, 21, 2, 4);
            case ENGINE_LIFT_IGNITE -> new CombatCueProfile(0.95, 1.0, 41, 2, 3);
            // Surge 1.20 s -> 24 ticks.
            case ENGINE_MAIN_SURGE -> new CombatCueProfile(0.9, 1.0, 25, 2, 3);
            // Main cut 2.40 s -> 48 ticks; maneuvering 0.90 s -> 18; lift 2.20 s -> 44.
            case ENGINE_MAIN_CUT -> new CombatCueProfile(0.9, 1.0, 49, 2, 3);
            case ENGINE_MANEUVER_CUT -> new CombatCueProfile(0.7, 1.0, 19, 2, 4);
            case ENGINE_LIFT_CUT -> new CombatCueProfile(0.85, 1.0, 45, 2, 3);
            // Puff 0.34 s -> 7 ticks.
            case ENGINE_THRUSTER_PUFF_1, ENGINE_THRUSTER_PUFF_2, ENGINE_THRUSTER_PUFF_3 ->
                    new CombatCueProfile(0.5, 1.0, 8, 3, 6);
            // Cough 0.62 s -> 13 ticks; one going a ship.
            case ENGINE_COUGH_1, ENGINE_COUGH_2 -> new CombatCueProfile(0.8, 1.0, 14, 2, 4);
            case TRACTOR_HUM, TRACTOR_PUSH, TRACTOR_REEL, TRACTOR_HUM_SECOND, TRACTOR_TOW ->
                    throw new IllegalArgumentException(
                    "a tractor beam's hum is a loop budgeted per emitter by TractorLoopController, not a one-shot");
            // A transporter part failing: 0.60 s -> 13 ticks; a hit can damage several at once.
            case TRANSPORTER_EQUIPMENT_FAILURE -> new CombatCueProfile(0.8, 1.0, 13, 2, 4);
            // Issue #716's flak cues: each file's length at pitch 0.9 (the low end of the shot-to-shot variation),
            // rounded up a tick. A light battery fires many shells a second, so the light cues admit the most voices
            // and the capital cues the fewest; every extra voice past the limit is simply not played.
            // The recorded flak set (scripts/render-recorded-sounds.py) is longer than the synthesised one it
            // replaced, and the classic set's shorter files fit inside the same budgets.
            // Light fire 0.60 s -> 14 ticks.
            case FLAK_FIRE_LIGHT -> new CombatCueProfile(0.8, 0.9, 14, 3, 6);
            // Standard fire 1.00 s -> 23 ticks.
            case FLAK_FIRE_STANDARD -> new CombatCueProfile(0.9, 0.9, 23, 2, 5);
            // Capital fire 2.00 s -> 45 ticks.
            case FLAK_FIRE_CAPITAL -> new CombatCueProfile(1.0, 0.9, 45, 2, 3);
            // A shell's pass 0.60 s -> 14 ticks; quiet, and only a few at once.
            case FLAK_FLIGHT -> new CombatCueProfile(0.5, 0.9, 15, 2, 3);
            // Light burst 0.70 s -> 16 ticks.
            case FLAK_BURST_LIGHT -> new CombatCueProfile(0.8, 0.9, 16, 3, 6);
            // Standard burst 1.10 s -> 25 ticks.
            case FLAK_BURST_STANDARD -> new CombatCueProfile(0.9, 0.9, 25, 2, 5);
            // Capital burst 1.90 s -> 43 ticks.
            case FLAK_BURST_CAPITAL -> new CombatCueProfile(1.0, 0.9, 43, 2, 4);
            // Spinal discharge 2.40 s -> 48 ticks. A spinal mount is one fixed weapon on a hull.
            case SPINAL_DISCHARGE -> new CombatCueProfile(1.0, 1.0, 50, 1, 2);
            // Nullstar launch 2.90 s -> 58 ticks; detonation 5.80 s -> 116; a wave blast 1.20 s -> 24.
            case NULLSTAR_LAUNCH -> new CombatCueProfile(1.0, 1.0, 60, 1, 2);
            case NULLSTAR_DETONATION -> new CombatCueProfile(1.0, 1.0, 120, 1, 2);
            case NULLSTAR_WAVE -> new CombatCueProfile(0.8, 1.0, 25, 1, 2);
            // Hull knock 0.45 s -> 9 ticks; hull slam 0.95 s -> 19.
            case HULL_IMPACT_LIGHT -> new CombatCueProfile(0.8, 1.0, 10, 2, 4);
            case HULL_IMPACT_HEAVY -> new CombatCueProfile(1.0, 1.0, 20, 2, 3);
            // Alerts: 1.15 s, 1.38 s and 1.98 s. One board, so one voice each; the weight is AlertCue's volume.
            case ALERT_CAUTION -> new CombatCueProfile(1.0, 1.0, 24, 1, 1);
            case ALERT_WARNING -> new CombatCueProfile(1.0, 1.0, 28, 1, 1);
            case ALERT_CRITICAL -> new CombatCueProfile(1.0, 1.0, 40, 1, 1);
            // Turret lock 0.70 s, played down to pitch 0.7 for a capital turret -> 20 ticks.
            case TURRET_LOCK -> new CombatCueProfile(0.7, 0.7, 20, 2, 4);
            // Capacitor charge 2.00 s -> 40 ticks; capital 3.20 s -> 64. A battery refills together, so few voices.
            case WEAPON_CHARGE -> new CombatCueProfile(0.7, 1.0, 40, 1, 3);
            case WEAPON_CHARGE_CAPITAL -> new CombatCueProfile(0.9, 1.0, 64, 1, 2);
            // Ready click 0.40 s at pitch 0.7 -> 12 ticks.
            case WEAPON_READY -> new CombatCueProfile(0.6, 0.7, 12, 2, 4);
            // Recoil and vent 3.00 s -> 60 ticks.
            case WEAPON_VENT -> new CombatCueProfile(0.8, 1.0, 60, 1, 2);
            // Light phaser 0.30 s -> 6 ticks; capital phaser 1.60 s -> 32; capital beam 1.10 s -> 22.
            case PHASER_FIRE_LIGHT -> new CombatCueProfile(0.8, 1.0, 7, 3, 6);
            case PHASER_FIRE_CAPITAL -> new CombatCueProfile(1.0, 1.0, 32, 2, 4);
            case BEAM_DISCHARGE_CAPITAL -> new CombatCueProfile(1.0, 1.0, 22, 2, 4);
            // Hull penetration 3.00 s -> 60 ticks; groan 5.00 s -> 100, one at a time.
            case HULL_PENETRATION -> new CombatCueProfile(1.0, 1.0, 60, 1, 2);
            case STRUCTURAL_GROAN -> new CombatCueProfile(0.7, 1.0, 100, 1, 1);
            // Internal explosion 4.40 s -> 88 ticks, close or muffled.
            case INTERNAL_EXPLOSION -> new CombatCueProfile(1.0, 1.0, 88, 1, 2);
            case INTERNAL_EXPLOSION_MUFFLED -> new CombatCueProfile(0.9, 1.0, 88, 1, 2);
            // Decompression 5.60 s -> 112 ticks.
            case DECOMPRESSION -> new CombatCueProfile(1.0, 1.0, 112, 1, 2);
            // Door open 0.90 s -> 18 ticks; close 0.98 s -> 20; airlock pump 3.60 s -> 72.
            case DOOR_OPEN -> new CombatCueProfile(0.7, 1.0, 18, 2, 4);
            case DOOR_CLOSE -> new CombatCueProfile(0.7, 1.0, 20, 2, 4);
            case AIRLOCK_PUMP -> new CombatCueProfile(0.7, 1.0, 72, 1, 2);
            // Console beep 0.45 s -> 9 ticks, the viewer's own.
            case CONSOLE_OPEN -> new CombatCueProfile(0.5, 1.0, 9, 1, 1);
            // Reactor start and stop 3.90 s -> 78 ticks.
            case SYSTEM_STARTUP, SYSTEM_SHUTDOWN -> new CombatCueProfile(0.8, 1.0, 78, 1, 2);
            case TURRET_TRAVERSE_LIGHT, TURRET_TRAVERSE_STANDARD, TURRET_TRAVERSE_CAPITAL, NULLSTAR_FLIGHT,
                    REACTOR_HUM, MACHINERY_LOOP, VENT_LOOP, CONSOLE_LOOP -> throw new IllegalArgumentException(
                    "a ship-sound loop is budgeted per source by LoopMixer, not a one-shot");
            case TRANSPORTER_CHARGE, TRANSPORTER_CORE_HUM, TRANSPORTER_SENSOR_SCAN ->
                throw new IllegalArgumentException(
                    "a transporter loop is budgeted per installation by TransporterLoopController, not a one-shot");
            // Issue #684's collision cues (scripts/render-collision-sounds.py): each file's length at pitch 0.6, the
            // lowest a material and a structure-borne listener together play it, rounded up a tick. A 100-contact
            // burst is clustered per episode before it reaches these (CollisionSoundPlan), so a few voices suffice.
            // Bump 0.35 s -> 12 ticks; moderate 0.80 s -> 27; heavy 1.40 s -> 47; severe 2.40 s -> 80.
            case COLLISION_BUMP -> new CombatCueProfile(0.6, 0.6, 13, 3, 4);
            case COLLISION_IMPACT_MODERATE -> new CombatCueProfile(0.8, 0.6, 28, 2, 3);
            case COLLISION_IMPACT_HEAVY -> new CombatCueProfile(0.9, 0.6, 48, 2, 3);
            case COLLISION_IMPACT_SEVERE -> new CombatCueProfile(1.0, 0.6, 81, 1, 2);
            // Crush and tear 1.60 s -> 54 ticks; landing thud 1.20 s -> 41.
            case COLLISION_CRUSH -> new CombatCueProfile(0.9, 0.6, 55, 1, 2);
            case COLLISION_LANDING_THUD, COLLISION_GEAR_FAILURE -> new CombatCueProfile(1.0, 0.6, 41, 1, 2);
            // scripts/render-power-sounds.py, at pitch 1: breaker open 1.15 s -> 24 ticks, close 1.30 s -> 27; life
            // support lock on 2.50 s -> 51, off 2.20 s -> 45. Eight breakers a tick at most.
            case POWER_BREAKER_OPEN -> new CombatCueProfile(0.7, 1.0, 24, 4, 8);
            case POWER_BREAKER_CLOSE -> new CombatCueProfile(0.7, 1.0, 27, 4, 8);
            case LIFE_SUPPORT_LOCK_ON -> new CombatCueProfile(0.9, 1.0, 51, 1, 2);
            case LIFE_SUPPORT_LOCK_OFF -> new CombatCueProfile(0.8, 1.0, 45, 1, 2);
            // Scrape bite 0.40 s -> 14 ticks; release 0.60 s -> 20.
            case COLLISION_SCRAPE_START -> new CombatCueProfile(0.7, 0.6, 14, 2, 3);
            case COLLISION_SCRAPE_END -> new CombatCueProfile(0.6, 0.6, 21, 2, 3);
            // Shield crackle 0.90 s -> 30 ticks; field thrum 1.00 s -> 34.
            case COLLISION_SHIELD_CRACKLE -> new CombatCueProfile(0.8, 0.6, 31, 2, 3);
            case COLLISION_FIELD_THRUM -> new CombatCueProfile(0.7, 0.6, 34, 2, 3);
            case COLLISION_SCRAPE_LOOP -> throw new IllegalArgumentException(
                    "a scrape's grind is a loop budgeted per episode by CollisionScrapeLoops, not a one-shot");
        };
    }
}

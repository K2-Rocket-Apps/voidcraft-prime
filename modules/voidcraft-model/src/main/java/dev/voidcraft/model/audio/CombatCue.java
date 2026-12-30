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

    /**
     * ADR-0189's engine sounds, played by {@code EngineSoundController} from the authoritative plume set: one burn
     * loop for each sort of engine a ship burns, sustained for as long as the server says it applies thrust.
     */
    ENGINE_MAIN_LOOP("combat.engine_main_loop", true),

    /** A maneuvering engine's burn. */
    ENGINE_MANEUVER_LOOP("combat.engine_maneuver_loop", true),

    /** A lift engine's burn. */
    ENGINE_LIFT_LOOP("combat.engine_lift_loop", true),

    /** Attitude thrusters holding a burn for longer than half a second: a hiss. */
    ENGINE_THRUSTER_LOOP("combat.engine_thruster_loop", true),

    /** A ship's main engines lighting. */
    ENGINE_MAIN_IGNITE("combat.engine_main_ignite", false),

    /** A ship's maneuvering engines lighting. */
    ENGINE_MANEUVER_IGNITE("combat.engine_maneuver_ignite", false),

    /** A ship's lift engines lighting. */
    ENGINE_LIFT_IGNITE("combat.engine_lift_ignite", false),

    /** A main bank's thrust jumping. */
    ENGINE_MAIN_SURGE("combat.engine_main_surge", false),

    /** A ship's main engines going out. */
    ENGINE_MAIN_CUT("combat.engine_main_cut", false),

    /** A ship's maneuvering engines going out. */
    ENGINE_MANEUVER_CUT("combat.engine_maneuver_cut", false),

    /** A ship's lift engines going out. */
    ENGINE_LIFT_CUT("combat.engine_lift_cut", false),

    /** One attitude thruster firing; three samples, never the same twice in a row. */
    ENGINE_THRUSTER_PUFF_1("combat.engine_thruster_puff_1", false),

    /** One attitude thruster firing, the second sample. */
    ENGINE_THRUSTER_PUFF_2("combat.engine_thruster_puff_2", false),

    /** One attitude thruster firing, the third sample. */
    ENGINE_THRUSTER_PUFF_3("combat.engine_thruster_puff_3", false),

    /** A damaged engine choking and catching again. */
    ENGINE_COUGH_1("combat.engine_cough_1", false),

    /** A damaged engine choking and catching again, the second sample. */
    ENGINE_COUGH_2("combat.engine_cough_2", false),

    /**
     * A phaser array discharging (Issue #272, ADR-0071): a sustained, warbling sweep rather than the
     * turret's zap, so a bank of arrays firing reads apart from a turret by ear as well as by colour.
     * Called for every committed {@code PHASER_ARRAY} discharge on {@code voidcraft:weapon_fire}.
     */
    PHASER_FIRE("combat.phaser_fire", false),

    /** An emitter opening: its lock lets go, its arms swing up and its field comes on. */
    TRACTOR_BOOT("combat.tractor_boot", false),

    /** An emitter charging from cold, three seconds at pitch 1; played so that it ends as the beam fires. */
    TRACTOR_CHARGE("combat.tractor_charge", false),

    /** The one-second charge of an emitter whose ship already holds the hull. */
    TRACTOR_CHARGE_QUICK("combat.tractor_charge_quick", false),

    /** The beam leaving its emitter. */
    TRACTOR_FIRE("combat.tractor_fire", false),

    /** A beam landing on a hull. */
    TRACTOR_LATCH("combat.tractor_latch", false),

    /** A holding beam's hum, for as long as the server says it holds. */
    TRACTOR_HUM("combat.tractor_hum", true),

    /** A beam past half of what it can bear: a warning, and the hull groaning. */
    TRACTOR_STRAIN("combat.tractor_strain", false),

    /** A beam breaking, never a crew letting go. */
    TRACTOR_SNAP("combat.tractor_snap", false),

    /** An emitter too hot: the field pops, it vents and the alarm sounds. */
    TRACTOR_TRIP("combat.tractor_trip", false),

    /** An emitter losing its power and sinking shut. */
    TRACTOR_POWER_DOWN("combat.tractor_power_down", false),

    /** An emitter folding shut. */
    TRACTOR_CLOSE("combat.tractor_close", false),

    /** A crew letting go of a hull. */
    TRACTOR_RELEASE("combat.tractor_release", false),

    /** A beam pushing: soft thumps running outward, for as long as it pushes. */
    TRACTOR_PUSH("combat.tractor_push", true),

    /** A beam reeling a hull in, for as long as it does. */
    TRACTOR_REEL("combat.tractor_reel", true),

    /** Dock clamps closing on a hull. */
    TRACTOR_DOCK_CLAMP("combat.tractor_dock_clamp", false),

    /** The crew marking a hull for the beam: two short beeps. */
    TRACTOR_SEEK("combat.tractor_seek", false),

    /** The marked hull locked on: a two-note chime. */
    TRACTOR_LOCK("combat.tractor_lock", false),

    /** An emitter close to tripping: three high beeps. */
    TRACTOR_HOT("combat.tractor_hot", false),

    /** The alarm after a beam snaps, until help is on the way. */
    TRACTOR_ALARM("combat.tractor_alarm", false),

    /** A held ship's engine catching: three low coughs. */
    TRACTOR_COUGH("combat.tractor_cough", false),

    /** A held ship's engine pulling against the beam. */
    TRACTOR_SURGE("combat.tractor_surge", false),

    /** A freed or towed ship's lamps coming back on, one after another. */
    TRACTOR_LAMPS("combat.tractor_lamps", false),

    /** The higher hum of a second beam on the same hull, over the first one's. */
    TRACTOR_HUM_SECOND("combat.tractor_hum_second", true),

    /** A ship towing another: a deep rumble for as long as she does. */
    TRACTOR_TOW("combat.tractor_tow", true),

    /** A handheld phaser pistol's damage discharge (ADR-0149); its setting picks the pitch and weight. */
    PHASER_PISTOL_DISCHARGE("combat.phaser_pistol_discharge", false),

    /** A handheld phaser rifle's damage discharge: deeper and heavier than the pistol's. */
    PHASER_RIFLE_DISCHARGE("combat.phaser_rifle_discharge", false),

    /** A handheld phaser's stun discharge, either family. */
    PHASER_STUN_DISCHARGE("combat.phaser_stun_discharge", false),

    /** One pulse of a rifle's cutting beam; consecutive pulses overlap into a sustained torch. */
    PHASER_CUTTING("combat.phaser_cutting", false),

    /** A handheld shot striking a living body. */
    PHASER_IMPACT_BODY("combat.phaser_impact_body", false),

    /** A stun shot striking a living body. */
    PHASER_IMPACT_STUN("combat.phaser_impact_stun", false),

    /** A handheld shot striking a hull, a block or a field. */
    PHASER_IMPACT_SURFACE("combat.phaser_impact_surface", false),

    /** A phaser coming to hand. */
    PHASER_EQUIP("combat.phaser_equip", false),

    /** A phaser's setting changing. */
    PHASER_SETTING("combat.phaser_setting", false),

    /** A phaser's energy cell released and a fresh one seated. */
    PHASER_CELL_SWAP("combat.phaser_cell_swap", false),

    /** A trigger pulled on a phaser with nothing to fire. */
    PHASER_EMPTY("combat.phaser_empty", false),

    /** A phaser tripping on heat and venting. */
    PHASER_OVERHEAT("combat.phaser_overheat", false),

    /** A phaser's charge falling low. */
    PHASER_LOW_ENERGY("combat.phaser_low_energy", false),

    /** ADR-0152: transporter console wakes (plan section 15.1). */
    TRANSPORTER_CONSOLE_ACTIVATE("combat.transporter_console_activate", false),

    /** ADR-0152: transporter target chosen (plan section 15.1). */
    TRANSPORTER_TARGET_SELECT("combat.transporter_target_select", false),

    /** ADR-0152: transporter lock acquired (plan section 15.1). */
    TRANSPORTER_LOCK_ACQUIRED("combat.transporter_lock_acquired", false),

    /** ADR-0152: transporter energizes (plan section 15.1). */
    TRANSPORTER_ENERGIZE("combat.transporter_energize", false),

    /** ADR-0152: transporter dematerializes (plan section 15.1). */
    TRANSPORTER_DEMATERIALIZE("combat.transporter_dematerialize", false),

    /** ADR-0152: transporter beams (plan section 15.1). */
    TRANSPORTER_TRANSFER("combat.transporter_transfer", false),

    /** ADR-0152: transporter materializes (plan section 15.1). */
    TRANSPORTER_MATERIALIZE("combat.transporter_materialize", false),

    /** ADR-0152: transport complete (plan section 15.1). */
    TRANSPORTER_COMPLETE("combat.transporter_complete", false),

    /** ADR-0152: transport aborted (plan section 15.1). */
    TRANSPORTER_ABORT("combat.transporter_abort", false),

    /** A phaser or cell docked in, or taken from, an armory rack. */
    ARMORY_DOCK("combat.armory_dock", false),

    /**
     * ADR-0155: a transporter lock degraded by jamming or a scrambler, and a scrambler's crackle (plan sections 5.11
     * and 15.1). Appended last, as every cue is.
     */
    TRANSPORTER_INTERFERENCE("combat.transporter_interference", false),

    /**
     * ADR-0156 D5: the pulsing tremolo of an involuntary transport's warning, played at its target every second of it
     * (plan section 15.1's involuntary_warning). Appended last.
     */
    TRANSPORTER_INVOLUNTARY_WARNING("combat.transporter_involuntary_warning", false),

    /** An emergency extraction energizing (plan section 15.1): for its holder and at the console. */
    TRANSPORTER_EMERGENCY_RECALL("combat.transporter_emergency_recall", false),

    /** A hostile transport committed aboard (plan section 11.5): for the defending crew, ship-scoped. */
    TRANSPORTER_INTRUDER_ALERT("combat.transporter_intruder_alert", false),

    /** A transport refused by an inhibitor (plan section 15.1): for the operator only. */
    TRANSPORTER_INHIBITOR_BLOCKED("combat.transporter_inhibitor_blocked", false),

    /** A transporter part damaged or failing (plan section 15.1's equipment_failure): at that block. */
    TRANSPORTER_EQUIPMENT_FAILURE("combat.transporter_equipment_failure", false),

    /**
     * A transporter core's charge (plan section 15.1): a loop while it is locked and through stages 1 and 2, swelling
     * with the capacitor, one an installation; {@code TransporterLoopController} budgets it.
     */
    TRANSPORTER_CHARGE("combat.transporter_charge", true),

    /** An idle transporter core's hum (plan section 15.1): a very quiet loop at the core. */
    TRANSPORTER_CORE_HUM("combat.transporter_core_hum", true),

    /** A transporter scanning for and locking its target (plan section 15.1): a loop at the core. */
    TRANSPORTER_SENSOR_SCAN("combat.transporter_sensor_scan", true),

    /** Issue #716: a light flak cannon firing: a dry autocannon crack. */
    FLAK_FIRE_LIGHT("combat.flak_fire_light", false),

    /** Issue #716: a standard flak cannon firing. */
    FLAK_FIRE_STANDARD("combat.flak_fire_standard", false),

    /** Issue #716: a capital flak cannon firing: a deep cannon with a breech slam. */
    FLAK_FIRE_CAPITAL("combat.flak_fire_capital", false),

    /** Issue #716: a flak shell passing close by. */
    FLAK_FLIGHT("combat.flak_flight", false),

    /** Issue #716: a light flak shell bursting. */
    FLAK_BURST_LIGHT("combat.flak_burst_light", false),

    /** Issue #716: a standard flak shell bursting. */
    FLAK_BURST_STANDARD("combat.flak_burst_standard", false),

    /** Issue #716: a capital flak shell bursting: a big airburst. */
    FLAK_BURST_CAPITAL("combat.flak_burst_capital", false),

    /** A spinal mount's discharge: one enormous shot from a fixed weapon, heavier than any beam. */
    SPINAL_DISCHARGE("combat.spinal_discharge", false),

    /** A Nullstar leaving its launcher: a clamp letting go and a slow, heavy launch. */
    NULLSTAR_LAUNCH("combat.nullstar_launch", false),

    /** A Nullstar detonating: a layered blast and a long shockwave. */
    NULLSTAR_DETONATION("combat.nullstar_detonation", false),

    /** A Nullstar's wave still breaking blocks as it travels: a rolling blast. */
    NULLSTAR_WAVE("combat.nullstar_wave", false),

    /** A committed hull impact of low intensity: metal knocked. */
    HULL_IMPACT_LIGHT("combat.hull_impact_light", false),

    /** A committed hull impact of high intensity: a slam with plating rattling. */
    HULL_IMPACT_HEAVY("combat.hull_impact_heavy", false),

    /** The ship alert board rising to CAUTION ({@code AlertCue.CAUTION_CHIME}). */
    ALERT_CAUTION("combat.alert_caution", false),

    /** The ship alert board rising to WARNING ({@code AlertCue.WARNING_TONE}). */
    ALERT_WARNING("combat.alert_warning", false),

    /** The ship alert board rising to CRITICAL ({@code AlertCue.CRITICAL_KLAXON}). */
    ALERT_CRITICAL("combat.alert_critical", false),

    /** A light turret's traverse motor: a loop whose volume and pitch follow the turret's real turn rate. */
    TURRET_TRAVERSE_LIGHT("combat.turret_traverse_light", true),

    /** A standard turret's traverse motor. */
    TURRET_TRAVERSE_STANDARD("combat.turret_traverse_standard", true),

    /** A capital turret's traverse motor: slow, deep, with hydraulics. */
    TURRET_TRAVERSE_CAPITAL("combat.turret_traverse_capital", true),

    /** A turret that was turning coming to rest and locking. */
    TURRET_LOCK("combat.turret_lock", false),

    /** A light or standard mount's capacitor refilling after it was drained. */
    WEAPON_CHARGE("combat.weapon_charge", false),

    /** A capital mount's capacitor refilling. */
    WEAPON_CHARGE_CAPITAL("combat.weapon_charge_capital", false),

    /** A mount's capacitor reaching full. */
    WEAPON_READY("combat.weapon_ready", false),

    /** A heavy mount's mechanism slamming back and venting after it fired. */
    WEAPON_VENT("combat.weapon_vent", false),

    /** A light phaser array's discharge. */
    PHASER_FIRE_LIGHT("combat.phaser_fire_light", false),

    /** A capital phaser array's discharge. */
    PHASER_FIRE_CAPITAL("combat.phaser_fire_capital", false),

    /** A capital beam turret's discharge. */
    BEAM_DISCHARGE_CAPITAL("combat.beam_discharge_capital", false),

    /** A Nullstar in flight: a loop that follows the warhead. */
    NULLSTAR_FLIGHT("combat.nullstar_flight", true),

    /** A committed hull impact of the highest intensity, heard from outside: the hull opened. */
    HULL_PENETRATION("combat.hull_penetration", false),

    /** The structure of the ship the viewer is aboard complaining after a very heavy hit. */
    STRUCTURAL_GROAN("combat.structural_groan", false),

    /** A heavy hit on the ship the viewer is aboard, close by: the blast and what burns after it. */
    INTERNAL_EXPLOSION("combat.internal_explosion", false),

    /** The same hit from elsewhere aboard, carried through the structure. */
    INTERNAL_EXPLOSION_MUFFLED("combat.internal_explosion_muffled", false),

    /** A compartment opening to vacuum: the rush of its air leaving. */
    DECOMPRESSION("combat.decompression", false),

    /** A reactor core's hum: a loop at the core. */
    REACTOR_HUM("combat.reactor_hum", true),

    /** Working machinery (life support, a gravity generator, a power plant): a loop at the machine. */
    MACHINERY_LOOP("combat.machinery_loop", true),

    /** Air moving through a vent: a loop at the vent. */
    VENT_LOOP("combat.vent_loop", true),

    /** A bridge console's electronics: a quiet loop at the console. */
    CONSOLE_LOOP("combat.console_loop", true),

    /** A pressure or blast door opening. */
    DOOR_OPEN("combat.door_open", false),

    /** A pressure or blast door closing. */
    DOOR_CLOSE("combat.door_close", false),

    /** An airlock's pump running as its cycle begins to equalise. */
    AIRLOCK_PUMP("combat.airlock_pump", false),

    /** A console screen opening for the viewer. */
    CONSOLE_OPEN("combat.console_open", false),

    /** A reactor core warming from cold. */
    SYSTEM_STARTUP("combat.system_startup", false),

    /** A reactor core going cold. */
    SYSTEM_SHUTDOWN("combat.system_shutdown", false),

    /** Issue #43: the warp field begins to charge (the crew hear it, from the drive's committed state). */
    WARP_ARM("combat.warp_arm", false),

    /** Issue #43: the warp field is full. */
    WARP_READY("combat.warp_ready", false),

    /** Issue #43: the spin-up, from ENGAGE to the jump. */
    WARP_ENGAGE("combat.warp_engage", false),

    /** Issue #43: the bubble forming at departure, heard by the crew and at the hull by anyone in earshot. */
    WARP_JUMP("combat.warp_jump", false),

    /** Issue #43: the bubble collapsing at a drop-out or arrival, heard as the jump is. */
    WARP_DROP_OUT("combat.warp_drop_out", false),

    /** Issue #43: a warp aborted, refused at spin-up or dropped by a fault. */
    WARP_ABORT("combat.warp_abort", false),

    /** Issue #43: subspace transit, a loop the crew hear for the whole transit (WarpAudioClient). */
    WARP_TRANSIT("combat.warp_transit", true),

    /** The warp proof of concept: the bridge demo Movie's spin-up and snap, rendered from its own synth. */
    WARP_MOVIE_ENGAGE("combat.warp_movie_engage", false),

    /** The Movie's sound under warp, a loop the crew hear for the transit. */
    WARP_MOVIE_TRANSIT("combat.warp_movie_transit", true),

    /** The Movie's drop-out: the rise, the net catching her and the calm after. */
    WARP_MOVIE_DROP_OUT("combat.warp_movie_drop_out", false),

    /** The Movie's departure, heard outside at the hull. */
    WARP_MOVIE_DEPART("combat.warp_movie_depart", false),

    /** The Movie's arrival, heard outside at the hull. */
    WARP_MOVIE_ARRIVE("combat.warp_movie_arrive", false),

    /** The Movie's transwarp aboard: space cracking, the pull down the hole and the tunnel closing round her. */
    TRANSWARP_MOVIE_ENGAGE("combat.transwarp_movie_engage", false),

    /** The Movie's transwarp tunnel, a loop the crew hear for the transit. */
    TRANSWARP_MOVIE_TRANSIT("combat.transwarp_movie_transit", true),

    /** The Movie's way out of transwarp aboard: the far end cracking, and her thrown out of it. */
    TRANSWARP_MOVIE_DROP_OUT("combat.transwarp_movie_drop_out", false),

    /** A ship going by transwarp, heard outside where she is. */
    TRANSWARP_MOVIE_DEPART("combat.transwarp_movie_depart", false),

    /** A transwarp's far end cracking open, heard outside where she is about to come out. */
    TRANSWARP_MOVIE_OPEN("combat.transwarp_movie_open", false),

    /** A ship thrown out of transwarp, heard outside where she is. */
    TRANSWARP_MOVIE_ARRIVE("combat.transwarp_movie_arrive", false),

    /** The Movie's Riptide aboard: her light winding up, the dive and the splash. */
    RIPTIDE_MOVIE_ENGAGE("combat.riptide_movie_engage", false),

    /** The Movie's Riptide under way, a loop the crew hear for the transit. */
    RIPTIDE_MOVIE_TRANSIT("combat.riptide_movie_transit", true),

    /** Her light closing into the stream that carries her, heard aboard. */
    RIPTIDE_MOVIE_STREAM("combat.riptide_movie_stream", false),

    /** The stream letting her go, heard aboard. */
    RIPTIDE_MOVIE_RELEASE("combat.riptide_movie_release", false),

    /** The Movie's way out of Riptide aboard: up through the water, and it letting go. */
    RIPTIDE_MOVIE_DROP_OUT("combat.riptide_movie_drop_out", false),

    /** A ship going by Riptide, heard outside where she is. */
    RIPTIDE_MOVIE_DEPART("combat.riptide_movie_depart", false),

    /** A Riptide's far end rising, heard outside where she is about to come up. */
    RIPTIDE_MOVIE_OPEN("combat.riptide_movie_open", false),

    /** A ship coming up out of a Riptide, heard outside where she is. */
    RIPTIDE_MOVIE_ARRIVE("combat.riptide_movie_arrive", false),

    /** Issue #684: a light collision or a contact that damaged nothing: a dull knock through plating. */
    COLLISION_BUMP("combat.collision_bump", false),

    /** Issue #684: a committed crush of the moderate band: a metal impact. */
    COLLISION_IMPACT_MODERATE("combat.collision_impact_moderate", false),

    /** Issue #684: a committed crush of the heavy band: a deep metal slam with plating ringing. */
    COLLISION_IMPACT_HEAVY("combat.collision_impact_heavy", false),

    /** Issue #684: a committed crush of the severe band: a huge, long metal impact. */
    COLLISION_IMPACT_SEVERE("combat.collision_impact_severe", false),

    /** Issue #684: structure crushing and tearing behind a heavy impact. */
    COLLISION_CRUSH("combat.collision_crush", false),

    /** Issue #684: a scrape beginning: metal biting onto a surface. */
    COLLISION_SCRAPE_START("combat.collision_scrape_start", false),

    /** Issue #684: a scrape under way: a grinding loop that always ends (CollisionScrapeLoops). */
    COLLISION_SCRAPE_LOOP("combat.collision_scrape_loop", true),

    /** Issue #684: a scrape ending: the grind letting go. */
    COLLISION_SCRAPE_END("combat.collision_scrape_end", false),

    /** Issue #684: a shield bubble taking a body: an energy crackle. */
    COLLISION_SHIELD_CRACKLE("combat.collision_shield_crackle", false),

    /** Issue #684: polarized plating absorbing a blow: a low electric thrum. */
    COLLISION_FIELD_THRUM("combat.collision_field_thrum", false),

    /** Issue #684: a hull coming down onto the ground: a heavy, dull thud. */
    COLLISION_LANDING_THUD("combat.collision_landing_thud", false),
    /** A landing strut buckles and its fittings snap. */
    COLLISION_GEAR_FAILURE("combat.collision_gear_failure", false),

    /** A breaker opened, by anyone or an overload trip: a contactor dropping out. */
    POWER_BREAKER_OPEN("power.breaker_open", false),

    /** A breaker closed: a contactor pulling in. */
    POWER_BREAKER_CLOSE("power.breaker_close", false),

    /** The life support lock came on: batteries now feed air only. Heard at the Engineering consoles. */
    LIFE_SUPPORT_LOCK_ON("life_support.lock_on", false),

    /** The life support lock released, or the crew turned it off. Heard at the Engineering consoles. */
    LIFE_SUPPORT_LOCK_OFF("life_support.lock_off", false);

    private final String eventPath;
    private final boolean looping;

    CombatCue(String eventPath, boolean looping) {
        this.eventPath = Objects.requireNonNull(eventPath, "eventPath");
        this.looping = looping;
    }

    /**
     * The sound event's path within the {@code voidcraft} namespace, and its {@code sounds.json} key.
     *
     * @return a dotted lower-case path starting {@code combat.}, {@code power.} or {@code life_support.}
     */
    public String eventPath() {
        return eventPath;
    }

    /**
     * Whether this cue is a sustained loop that something must start and stop, rather than a
     * one-shot that plays itself out.
     *
     * @return true only for the sustained sounds: engine burns, the tractor's hum, machines and the like
     */
    public boolean looping() {
        return looping;
    }
}

package dev.voidcraft.model.station;

import java.util.List;

/**
 * The command kinds Issue #18 registers, each with a handler that really runs.
 *
 * <p>ADR-0002 Decision D5 records that three earlier revisions declared twelve kinds, implemented
 * one, and acknowledged the other eleven {@code APPLIED} — "a fake success path AGENTS.md prohibits
 * outright". Every kind below now arrives with its real handler and subsystem in the issue that
 * owns it.
 *
 * <p>Issue #35 adds the first two SENSORS- and targeting-domain kinds, each with its real handler:
 * Science commands an array's mode and Tactical designates a contact and subsystem. Issue #283 adds
 * the Helm's throttle (FLIGHT) and the first two NAVIGATION kinds, the autopilot and the Helm's own
 * navigation target. Captain orders still arrive with their own handler in their own issue,
 * through {@link CommandDomain}'s declared extension points. A domain with no kind registered
 * grants nothing.
 */
public final class StationCommandKinds {

    /** Helm stick and assists. Desired state: a newer stick supersedes an older one. */
    public static final StationCommandKind HELM_SET_INTENT = new StationCommandKind(
            "voidcraft", "helm.set_intent", CommandDomain.FLIGHT, CommandDisposition.DESIRED_STATE);

    /** A consumer's shedding band. Desired state, per ADR-0002's own example list. */
    public static final StationCommandKind POWER_SET_PRIORITY = new StationCommandKind(
            "voidcraft", "power.set_priority", CommandDomain.POWER, CommandDisposition.DESIRED_STATE);

    /** A breaker throw. An action: losing one of two throws is not losing one of two throttles. */
    public static final StationCommandKind POWER_REQUEST_BREAKER = new StationCommandKind(
            "voidcraft", "power.request_breaker", CommandDomain.POWER, CommandDisposition.ACTION);

    /**
     * An order to turn the life support lock off until power returns: batteries feed every load again. Engineering's,
     * and the Captain's through their claim on Engineering (ADR-0132).
     */
    public static final StationCommandKind POWER_RELEASE_LIFE_SUPPORT_LOCK = new StationCommandKind(
            "voidcraft", "power.release_life_support_lock", CommandDomain.POWER, CommandDisposition.ACTION);

    /** Engineering's optional automatic emergency restoration policy. */
    public static final StationCommandKind POWER_SET_EMERGENCY_MODE = new StationCommandKind(
            "voidcraft", "power.set_emergency_mode", CommandDomain.POWER, CommandDisposition.DESIRED_STATE);

    /** A pressure or blast door request from a Damage Control station. */
    public static final StationCommandKind ATMOSPHERE_REQUEST_DOOR = new StationCommandKind(
            "voidcraft", "atmosphere.request_door", CommandDomain.DAMAGE_CONTROL,
            CommandDisposition.ACTION);

    /**
     * A request to cycle one airlock. Damage Control's surface, alongside the door it drives.
     *
     * <p>An action rather than desired state, for the door kind's own reason: losing one of two
     * cycle requests is not losing one of two throttle settings, and a cycle request is exactly the
     * event an exterior-access audit has to be able to count.
     */
    public static final StationCommandKind ATMOSPHERE_REQUEST_AIRLOCK = new StationCommandKind(
            "voidcraft", "atmosphere.request_airlock", CommandDomain.DAMAGE_CONTROL,
            CommandDisposition.ACTION);

    /** A request to hand-crank one door past the pressure interlock on a dead or dying ship. */
    public static final StationCommandKind ATMOSPHERE_REQUEST_OVERRIDE = new StationCommandKind(
            "voidcraft", "atmosphere.request_override", CommandDomain.DAMAGE_CONTROL,
            CommandDisposition.ACTION);

    /** Emergency reactor shutdown. Issue #19's Engineering surface, migrated from Issue #17. */
    public static final StationCommandKind REACTOR_SCRAM = new StationCommandKind(
            "voidcraft", "reactor.scram", CommandDomain.POWER, CommandDisposition.ACTION);

    /** Orderly reactor shutdown. */
    public static final StationCommandKind REACTOR_SHUTDOWN = new StationCommandKind(
            "voidcraft", "reactor.shutdown", CommandDomain.POWER, CommandDisposition.ACTION);

    /** Reactor restart sequence. */
    public static final StationCommandKind REACTOR_RESTART = new StationCommandKind(
            "voidcraft", "reactor.restart", CommandDomain.POWER, CommandDisposition.ACTION);

    /** Coolant flush. */
    public static final StationCommandKind REACTOR_FLUSH_COOLANT = new StationCommandKind(
            "voidcraft", "reactor.flush_coolant", CommandDomain.POWER, CommandDisposition.ACTION);

    /** A reactor's commanded output target. Desired state: a newer target supersedes an older one. */
    public static final StationCommandKind REACTOR_SET_TARGET = new StationCommandKind(
            "voidcraft", "reactor.set_target", CommandDomain.POWER, CommandDisposition.DESIRED_STATE);

    /**
     * One shield region's allocation band. Engineering's half of Issue #21: a power-allocation
     * question, so it lives in the POWER domain.
     */
    public static final StationCommandKind SHIELD_SET_ALLOCATION = new StationCommandKind(
            "voidcraft", "shield.set_allocation", CommandDomain.POWER,
            CommandDisposition.DESIRED_STATE);

    /**
     * One shield region's overcharge ceiling. Tactical's half of Issue #21: a combat risk
     * decision, so it lives in the SHIELDS domain.
     */
    public static final StationCommandKind SHIELD_SET_OVERCHARGE = new StationCommandKind(
            "voidcraft", "shield.set_overcharge", CommandDomain.SHIELDS,
            CommandDisposition.DESIRED_STATE);

    /**
     * One shield region's commanded Issue #22 frequency target. Tactical's frequency-warfare
     * control, so it lives in the SHIELDS domain alongside overcharge.
     */
    public static final StationCommandKind SHIELD_SET_FREQUENCY = new StationCommandKind(
            "voidcraft", "shield.set_frequency", CommandDomain.SHIELDS,
            CommandDisposition.DESIRED_STATE);

    /**
     * One shield region's commanded Issue #22 reinforcement level. Also Tactical's decision.
     */
    public static final StationCommandKind SHIELD_SET_REINFORCEMENT = new StationCommandKind(
            "voidcraft", "shield.set_reinforcement", CommandDomain.SHIELDS,
            CommandDisposition.DESIRED_STATE);

    /**
     * The colour of the ship's shield bubble (ADR-0063 D13). Tactical's, in the SHIELDS domain with
     * the rest of the field's commands, and desired state: a newer colour supersedes an undrained
     * older one. The whole ship has one bubble, so the target is the ship itself
     * ({@link CommandTarget#NONE}), not a region.
     */
    public static final StationCommandKind SHIELD_SET_COLOUR = new StationCommandKind(
            "voidcraft", "shield.set_colour", CommandDomain.SHIELDS,
            CommandDisposition.DESIRED_STATE);

    /**
     * Whether the ship's shield is raised at all. Tactical's, in the SHIELDS domain, and desired
     * state: the crew asks for ON or OFF and a newer request supersedes an undrained older one.
     * The whole ship has one bubble, so the target is the ship itself ({@link CommandTarget#NONE}).
     */
    public static final StationCommandKind SHIELD_SET_ENABLED = new StationCommandKind(
            "voidcraft", "shield.set_enabled", CommandDomain.SHIELDS,
            CommandDisposition.DESIRED_STATE);

    /**
     * A weapon mount's fire request. Tactical's WEAPONS-domain action, alongside SHIELDS: losing
     * one of two fire requests is not the same as losing one of two throttle settings.
     */
    public static final StationCommandKind WEAPON_REQUEST_FIRE = new StationCommandKind(
            "voidcraft", "weapon.request_fire", CommandDomain.WEAPONS, CommandDisposition.ACTION);

    /**
     * A launcher mount's launch request. Tactical's WEAPONS-domain action, alongside weapon fire:
     * losing one of two launch requests is not the same as losing one of two throttle settings.
     */
    public static final StationCommandKind LAUNCHER_REQUEST_LAUNCH = new StationCommandKind(
            "voidcraft", "launcher.request_launch", CommandDomain.WEAPONS, CommandDisposition.ACTION);

    /**
     * A point-defense mount's commanded engagement mode. Desired state, not an action: a mode is
     * a persistent setting, and a newer mode command supersedes an undrained older one exactly
     * like {@link #POWER_SET_PRIORITY} does for a shedding band.
     */
    public static final StationCommandKind POINT_DEFENSE_SET_MODE = new StationCommandKind(
            "voidcraft", "pointdefense.set_mode", CommandDomain.WEAPONS,
            CommandDisposition.DESIRED_STATE);

    /**
     * One sensor array's commanded mode. Science's SENSORS-domain control, and desired state: a
     * newer mode supersedes an undrained older one exactly as a shedding band does.
     */
    public static final StationCommandKind SENSOR_SET_MODE = new StationCommandKind(
            "voidcraft", "sensor.set_mode", CommandDomain.SENSORS,
            CommandDisposition.DESIRED_STATE);

    /**
     * A fire-control array's commanded mode (ADR-0192, plan 3.9 R3). The array serves the guns, so its mode is
     * Tactical's WEAPONS-domain control rather than Science's; desired state, as {@link #SENSOR_SET_MODE} is.
     */
    public static final StationCommandKind SENSOR_SET_FIRE_CONTROL_MODE = new StationCommandKind(
            "voidcraft", "sensor.set_fire_control_mode", CommandDomain.WEAPONS,
            CommandDisposition.DESIRED_STATE);

    /** Science requests one region of a plotted contact, or returns to automatic survey selection. */
    public static final StationCommandKind SENSOR_SET_SCAN_FOCUS = new StationCommandKind(
            "voidcraft", "sensor.set_scan_focus", CommandDomain.SENSORS, CommandDisposition.DESIRED_STATE);

    /** Tactical borrows one working survey array to focus on its own standing designation (plan 3.9 R3). */
    public static final StationCommandKind SENSOR_SCAN_TARGET = new StationCommandKind(
            "voidcraft", "sensor.scan_target", CommandDomain.WEAPONS, CommandDisposition.DESIRED_STATE);

    /**
     * Tactical's designated contact and optional subsystem. Desired state rather than an action:
     * a designation is a standing selection, and losing one of two designations in a tick is
     * losing an intermediate aim point, not losing a shot.
     */
    public static final StationCommandKind TARGETING_SELECT = new StationCommandKind(
            "voidcraft", "targeting.select_target", CommandDomain.WEAPONS,
            CommandDisposition.DESIRED_STATE);

    /**
     * One electronic-warfare emitter's commanded mode. Science's second SENSORS-domain control:
     * VISION.md puts electronic warfare on the Science console beside scanning, and a mode is a
     * standing setting exactly as a sensor array's is.
     */
    public static final StationCommandKind EWAR_SET_MODE = new StationCommandKind(
            "voidcraft", "ewar.set_mode", CommandDomain.SENSORS,
            CommandDisposition.DESIRED_STATE);

    /**
     * Science marking one part of a contact for Tactical on the same ship, or clearing the mark (plan 3.1,
     * ADR-0191). SENSORS-domain desired state: a newer mark supersedes an older one.
     */
    public static final StationCommandKind SENSOR_MARK_SUBSYSTEM = new StationCommandKind(
            "voidcraft", "sensor.mark_subsystem", CommandDomain.SENSORS,
            CommandDisposition.DESIRED_STATE);

    /**
     * Tactical letting go of its designation. Desired state, like the selection it undoes: losing
     * one of two releases in a tick loses an intermediate state, not an action.
     *
     * <p>Until this existed a seat could designate and re-designate but never stop, so a crew that
     * wanted to break a lock had to point their fire control at something else.
     */
    public static final StationCommandKind TARGETING_RELEASE = new StationCommandKind(
            "voidcraft", "targeting.release_target", CommandDomain.WEAPONS,
            CommandDisposition.DESIRED_STATE);

    /**
     * A bank fire (Issue #272, ADR-0071): one command that fans out, on the server, to every mount a
     * {@code BankSelector} names on the commanding ship — at most 64 — firing each that is ready, in
     * arc and has a clear line. Tactical's WEAPONS-domain action, aimed at the commanding ship itself
     * ({@link CommandTarget.OnShip} naming the envelope's own ship): the command is about the whole
     * hull's armament, not one mount.
     */
    public static final StationCommandKind WEAPON_REQUEST_BANK_FIRE = new StationCommandKind(
            "voidcraft", "weapon.request_bank_fire", CommandDomain.WEAPONS, CommandDisposition.ACTION);

    /**
     * Every point-defense mount's engagement mode at once (Issue #272): Tactical's "PD AUTO ALL" and
     * "PD OFF ALL". Desired state on the commanding ship, like the one-mount kind it widens: a newer
     * whole-ship mode supersedes an undrained older one.
     */
    public static final StationCommandKind POINT_DEFENSE_SET_MODE_ALL = new StationCommandKind(
            "voidcraft", "pointdefense.set_mode_all", CommandDomain.WEAPONS,
            CommandDisposition.DESIRED_STATE);

    /**
     * One tractor emitter's commanded mode (ADR-0072). A TRACTOR-domain control (Tactical and Operations), and desired
     * state: a newer mode for the same emitter supersedes an undrained older one, since the bus
     * coalesces per {@code (kind, target)} and the target is the emitter.
     */
    public static final StationCommandKind TRACTOR_SET_MODE = new StationCommandKind(
            "voidcraft", "tractor.set_mode", CommandDomain.TRACTOR,
            CommandDisposition.DESIRED_STATE);

    /**
     * Every tractor emitter's commanded mode at once (ADR-0119 Amendment 1): the Operations console's master Hold,
     * Pull, Push, Tow, Dock and Release. The server decides which emitters are in position to take part. Desired
     * state on the commanding ship, like the one-emitter kind it widens: a newer master order supersedes an
     * undrained older one.
     */
    public static final StationCommandKind TRACTOR_SET_MODE_ALL = new StationCommandKind(
            "voidcraft", "tractor.set_mode_all", CommandDomain.TRACTOR,
            CommandDisposition.DESIRED_STATE);

    /**
     * One tractor emitter's strength: a setting, or a step from the setting it holds when applied. An
     * action, not desired state (Issue #276's review): the Tactical page's Weaker and Stronger keys are
     * steps, and coalescing two pressed before one drain kept only the last, so two presses moved one step.
     * Two settings in one tick still leave the newer standing, since they apply in order.
     */
    public static final StationCommandKind TRACTOR_SET_STRENGTH = new StationCommandKind(
            "voidcraft", "tractor.set_strength", CommandDomain.TRACTOR,
            CommandDisposition.ACTION);

    /**
     * One tractor emitter's tow length (ADR-0081 D2): the tether a TOW beam holds its target at, as a setting
     * or a step from the setting it holds when applied. An action, as the strength is: the Tactical page's
     * tow length keys are steps, and two pressed before one drain are two steps. The server clamps it to the
     * emitter's standoff and range.
     */
    public static final StationCommandKind TRACTOR_SET_LENGTH = new StationCommandKind(
            "voidcraft", "tractor.set_length", CommandDomain.TRACTOR,
            CommandDisposition.ACTION);

    /**
     * One of the crew's switches on a tractor emitter, or on every emitter aboard (tractor v2): Arm, Stay armed,
     * Auto re-latch, Power. An action: two different switches on one emitter pressed in one tick must not coalesce
     * into the last.
     */
    public static final StationCommandKind TRACTOR_SET_SWITCH = new StationCommandKind(
            "voidcraft", "tractor.set_switch", CommandDomain.TRACTOR,
            CommandDisposition.ACTION);

    /**
     * The ship's tractor level (tractor v2): Manual, Auto group or Auto catch. A desired state: two presses in one tick
     * leave the last.
     */
    public static final StationCommandKind TRACTOR_SET_AUTO_LEVEL = new StationCommandKind(
            "voidcraft", "tractor.set_auto_level", CommandDomain.TRACTOR,
            CommandDisposition.DESIRED_STATE);

    /**
     * Engage or Release for the seat's designated hull (tractor v2): her group, at Manual every emitter in position,
     * at an automatic level one lead and the help the group calls. A desired state: two presses in one tick leave the
     * last.
     */
    public static final StationCommandKind TRACTOR_GROUP = new StationCommandKind(
            "voidcraft", "tractor.group", CommandDomain.TRACTOR, CommandDisposition.DESIRED_STATE);

    /**
     * One edit to the ship's auto catch list (tractor v2). An action: adding two ships in one tick adds both.
     */
    public static final StationCommandKind TRACTOR_AUTO_CATCH = new StationCommandKind(
            "voidcraft", "tractor.auto_catch", CommandDomain.TRACTOR, CommandDisposition.ACTION);

    /**
     * One press on the main viewer's controls (ADR-0078 D3): show a sector or the chase view, track,
     * zoom, reset. An action, not desired state: two zoom steps pressed in one tick are two steps, and
     * coalescing them would lose one.
     */
    public static final StationCommandKind VIEWSCREEN_REQUEST_VIEW = new StationCommandKind(
            "voidcraft", "viewscreen.request_view", CommandDomain.VIEWSCREEN, CommandDisposition.ACTION);

    /**
     * The Helm's throttle lever (Issue #283, ADR-0077): how much of a full key the stick asks for.
     *
     * <p>FLIGHT, beside the stick it scales, and an action rather than desired state: the console's
     * −10/−1/+1/+10 keys are steps, and two steps pressed inside one tick are two steps. Coalescing
     * would keep only the last and lose the other, which is the difference between 80 % and 90 %.
     */
    public static final StationCommandKind HELM_SET_THROTTLE = new StationCommandKind(
            "voidcraft", "helm.set_throttle", CommandDomain.FLIGHT, CommandDisposition.ACTION);

    /**
     * How hover flies Up and Down (ADR-0064 Amendment 1): FULL power or the FINE 10 m/s hover. FLIGHT, beside the
     * throttle it sits with, and an action: a toggle is meaningful only against where the mode stands when it drains,
     * so two presses in one tick are two toggles.
     */
    public static final StationCommandKind HELM_SET_VERTICAL_MODE = new StationCommandKind(
            "voidcraft", "helm.set_vertical_mode", CommandDomain.FLIGHT, CommandDisposition.ACTION);

    /**
     * The Helm's power distribution (task #35, ADR-0098): how her power is divided between engines, shields and
     * weapons, in pips. FLIGHT, beside the throttle it sits with on the Helm's flight page, and an action: a
     * family set and the others rebalanced is a step from where they stood, as a throttle step is.
     */
    public static final StationCommandKind HELM_SET_POWER_DISTRIBUTION = new StationCommandKind(
            "voidcraft", "helm.set_power_distribution", CommandDomain.FLIGHT, CommandDisposition.ACTION);

    /**
     * An order to the Helm's autopilot: off, hold, go to a waypoint, approach or follow the Helm's
     * target (Issue #283, ADR-0077). The first kind in NAVIGATION, the domain {@link CommandDomain}
     * reserved for autopilot and that the Helm role already holds. Desired state: a newer order
     * replaces an undrained older one, as a newer stick does.
     */
    public static final StationCommandKind NAV_SET_AUTOPILOT = new StationCommandKind(
            "voidcraft", "nav.set_autopilot", CommandDomain.NAVIGATION, CommandDisposition.DESIRED_STATE);

    /**
     * A planet transition the Helm asks for (Issue #41, ADR-0170): enter orbit, leave orbit or cancel. NAVIGATION,
     * beside the autopilot, and an action: each press is one request, judged and answered by the planet runtime,
     * and a repeat of one already in hand is answered as a duplicate rather than queued twice.
     */
    public static final StationCommandKind NAV_PLANET_TRANSITION = new StationCommandKind(
            "voidcraft", "nav.planet_transition", CommandDomain.NAVIGATION, CommandDisposition.ACTION);

    /**
     * The Helm's warp orders (Issue #43, ADR-0171 D4): arm the confirmed route's warp leg, engage, abort, and after a
     * drop-out resume or return along the same lane. NAVIGATION, an action: each press is one order the warp runtime
     * judges and answers by name, and a repeat of one already in hand is answered, not queued twice. On a ship where
     * nobody sits at Engineering or in the Captain's chair, the Helm also confirms through this kind.
     */
    public static final StationCommandKind WARP_HELM = new StationCommandKind(
            "voidcraft", "warp.helm", CommandDomain.NAVIGATION, CommandDisposition.ACTION);

    /**
     * Engineering's warp orders (ADR-0171 D4): confirm the drive may engage, or abort (in transit, an emergency
     * drop-out). POWER, beside the reactors whose output the field is.
     */
    public static final StationCommandKind WARP_ENGINEERING = new StationCommandKind(
            "voidcraft", "warp.engineering", CommandDomain.POWER, CommandDisposition.ACTION);

    /** The Captain's warp orders (ADR-0171 D4): confirm, or abort. COMMAND. */
    public static final StationCommandKind WARP_COMMAND = new StationCommandKind(
            "voidcraft", "warp.command", CommandDomain.COMMAND, CommandDisposition.ACTION);

    /**
     * The Helm seat's own navigation target: a contact it holds, or none (Issue #283, ADR-0077).
     *
     * <p>A NAVIGATION kind of its own rather than Tactical's {@link #TARGETING_SELECT}, which is in
     * WEAPONS and which the Helm does not and should not hold: choosing what to fly toward is not
     * choosing what to shoot, and granting the Helm WEAPONS to reach it would also grant it every
     * fire key. Desired state, like a designation: selecting and clearing in one tick leaves the
     * last one standing, which is the state the pilot asked for.
     */
    public static final StationCommandKind NAV_SET_TARGET = new StationCommandKind(
            "voidcraft", "nav.set_target", CommandDomain.NAVIGATION, CommandDisposition.DESIRED_STATE);

    /**
     * The ship's confirmed route: confirm one to a charted destination, or clear it (Issue #42, ADR-0169 D6).
     * NAVIGATION, so the Helm's seat holds it as it holds the autopilot. Desired state: the last of two orders
     * drained in one tick is the route that stands.
     */
    public static final StationCommandKind NAV_SET_ROUTE = new StationCommandKind(
            "voidcraft", "nav.set_route", CommandDomain.NAVIGATION, CommandDisposition.DESIRED_STATE);

    /**
     * INTERCEPT (ADR-0186): the Helm plans a route to the end of the lane a field her warp scanner reads is lined up
     * on, and arms her warp for it. NAVIGATION, under the Helm's lease, beside the route it confirms. An action:
     * each press plans from where she and the field are now.
     */
    public static final StationCommandKind NAV_INTERCEPT = new StationCommandKind(
            "voidcraft", "nav.intercept", CommandDomain.NAVIGATION, CommandDisposition.ACTION);

    /**
     * SLIPSTREAM (ADR-0187): the Helm pursues a field or a wake her warp scanner reads, to break into its bubble on a
     * side, or calls the chase off. NAVIGATION, under the Helm's lease, as INTERCEPT is; an action, each press decided
     * from where both ships are now.
     */
    public static final StationCommandKind NAV_SLIPSTREAM = new StationCommandKind(
            "voidcraft", "nav.slipstream", CommandDomain.NAVIGATION, CommandDisposition.ACTION);

    /**
     * ENGAGE ALL on or off (ADR-0087): hand the ship's Helm and Tactical to the engagement automation,
     * which designates, locks, fires and flies through the same station commands a crew presses, or
     * take them back. Tactical's WEAPONS-domain order about the commanding ship itself
     * ({@link CommandTarget.OnShip}); desired state, so the last of an on and an off pressed before one
     * drain is the one that stands.
     */
    public static final StationCommandKind WEAPON_SET_ENGAGE_ALL = new StationCommandKind(
            "voidcraft", "weapon.set_engage_all", CommandDomain.WEAPONS, CommandDisposition.DESIRED_STATE);

    /**
     * The contacts a Tactical seat tracks beside its designation (ADR-0106): every one is fed a fire-control lock,
     * and a {@code TRACKED} bank fire spreads over all of them. WEAPONS, beside the designation it widens, and
     * desired state: the last list stands. ENGAGE ALL sets it to every contact its rules allow, and return fire to
     * the ships shooting at her.
     */
    public static final StationCommandKind TARGETING_SET_TRACKS = new StationCommandKind(
            "voidcraft", "targeting.set_tracks", CommandDomain.WEAPONS, CommandDisposition.DESIRED_STATE);

    /**
     * Operations designating the contact its tractor beams aim at (ADR-0119): the same per-seat designation
     * {@link #TARGETING_SELECT} keeps, in the TRACTOR domain, so a seat that may work the beams can choose what
     * they hold without holding WEAPONS.
     */
    public static final StationCommandKind TRACTOR_SELECT_TARGET = new StationCommandKind(
            "voidcraft", "tractor.select_target", CommandDomain.TRACTOR, CommandDisposition.DESIRED_STATE);

    /** Operations letting go of its tractor designation (ADR-0119): {@link #TARGETING_RELEASE} for TRACTOR. */
    public static final StationCommandKind TRACTOR_RELEASE_TARGET = new StationCommandKind(
            "voidcraft", "tractor.release_target", CommandDomain.TRACTOR, CommandDisposition.DESIRED_STATE);

    /**
     * The Captain taking or handing back a console's controls (ADR-0132): one claim per call, every domain of the
     * named console's role the Captain lacks, all or none. COMMAND domain, so only a role holding it can ask.
     */
    public static final StationCommandKind COMMAND_CLAIM_CONSOLE = new StationCommandKind(
            "voidcraft", "command.claim_console", CommandDomain.COMMAND, CommandDisposition.ACTION);

    /**
     * A change to the ship's automation rules or switches from an Automation Console (ADR-0147 D2): AUTOMATION
     * domain, so only that console's seat may ask, and an action, because two edits are two edits.
     */
    public static final StationCommandKind AUTOMATION_REQUEST_EDIT = new StationCommandKind(
            "voidcraft", "automation.request_edit", CommandDomain.AUTOMATION, CommandDisposition.ACTION);

    /** Hull polarization on or off (ADR-0148): the Defense console's, desired state. */
    public static final StationCommandKind DEFENSE_SET_POLARIZATION = new StationCommandKind(
            "voidcraft", "defense.set_polarization", CommandDomain.DEFENSE, CommandDisposition.DESIRED_STATE);

    /** The polarization power level, 1 to 4 (ADR-0148): desired state. */
    public static final StationCommandKind DEFENSE_SET_POLARIZATION_POWER = new StationCommandKind(
            "voidcraft", "defense.set_polarization_power", CommandDomain.DEFENSE, CommandDisposition.DESIRED_STATE);


    /** The stealth mode: off, camouflage or cloak (ADR-0148): desired state. */
    public static final StationCommandKind DEFENSE_SET_STEALTH = new StationCommandKind(
            "voidcraft", "defense.set_stealth", CommandDomain.DEFENSE, CommandDisposition.DESIRED_STATE);

    /**
     * A transporter installation's source and destination pads (ADR-0152): desired state, because choosing again
     * replaces the choice.
     */
    public static final StationCommandKind TRANSPORTER_SELECT_TARGET = new StationCommandKind(
            "voidcraft", "transporter.select_target", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * A transporter installation's source pad and a landing marker's floor cell as its destination (ADR-0152
     * Amendment 7): desired state, because choosing again replaces the choice.
     */
    public static final StationCommandKind TRANSPORTER_SELECT_SITE = new StationCommandKind(
            "voidcraft", "transporter.select_site", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Choose open space beside the ship as the destination (plan section 8, mode 6; ADR-0152 Amendment 21): the
     * passengers on the pads, each in a sealed suit, go 4 to 12 m outside her hull. The server decides whether it is
     * offered.
     */
    public static final StationCommandKind TRANSPORTER_SELECT_DEPLOYMENT = new StationCommandKind(
            "voidcraft", "transporter.select_deployment", CommandDomain.TRANSPORTER,
            CommandDisposition.DESIRED_STATE);

    /**
     * Choose a station or derelict as the destination, and one of its landing sites (plan section 8, mode 5;
     * ADR-0152 Amendment 22). With no site, the station alone is chosen and held realized so its sites can be offered.
     */
    public static final StationCommandKind TRANSPORTER_SELECT_STATION = new StationCommandKind(
            "voidcraft", "transporter.select_station", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Choose a transport beacon as the destination (plan section 5.9; ADR-0152 Amendment 23): the cell over it, on a
     * ship by her rules, off one by the station rules.
     */
    public static final StationCommandKind TRANSPORTER_SELECT_BEACON = new StationCommandKind(
            "voidcraft", "transporter.select_beacon", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Beam up the one person standing on a beacon, when they crew this ship or the beacon's owner (plan section 5.9;
     * the owner's decision): an action, as a remote beam-up.
     */
    public static final StationCommandKind TRANSPORTER_EXTRACT_BEACON = new StationCommandKind(
            "voidcraft", "transporter.extract_beacon", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /**
     * Beam a paired crew member home, or extract them in an emergency (ADR-0152 Amendment 8): an action, decided
     * against their consent by the recall service.
     */
    public static final StationCommandKind TRANSPORTER_RECALL_CREW = new StationCommandKind(
            "voidcraft", "transporter.recall_crew", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /**
     * Start, or stop, a transporter scan of another ship (ADR-0155 D2): desired state, because scanning another
     * replaces the scan.
     */
    public static final StationCommandKind TRANSPORTER_SCAN_SHIP = new StationCommandKind(
            "voidcraft", "transporter.scan_ship", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Hold, or release, a pattern lock on one tracked life sign (ADR-0155 D2, level 4): desired state, because locking
     * another replaces the lock.
     */
    public static final StationCommandKind TRANSPORTER_PATTERN_LOCK = new StationCommandKind(
            "voidcraft", "transporter.pattern_lock", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Beam the person a pattern lock is held on against their will, to a brig receiver or into open space (ADR-0156
     * D5, plan section 11.4): an action, decided by the server's rules and the Captain's authorization.
     */
    public static final StationCommandKind TRANSPORTER_INVOLUNTARY_ENERGIZE = new StationCommandKind(
            "voidcraft", "transporter.involuntary_energize", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /** Release every prisoner the installation's brig receivers hold (plan section 5.12): an action. */
    public static final StationCommandKind TRANSPORTER_RELEASE_BRIG = new StationCommandKind(
            "voidcraft", "transporter.release_brig", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /**
     * The Captain authorizes involuntary transport for the next 60 s, or withdraws the authorization (ADR-0156 D5):
     * the COMMAND domain, so only a seat holding the Captain's role may; an action, because each grant is its own.
     */
    public static final StationCommandKind COMMAND_AUTHORIZE_INVOLUNTARY = new StationCommandKind(
            "voidcraft", "command.authorize_involuntary", CommandDomain.COMMAND, CommandDisposition.ACTION);

    /**
     * Sets a transport inhibitor's mode from the Transporter console (plan section 5.8): the inhibitor's desired state.
     */
    public static final StationCommandKind TRANSPORTER_SET_INHIBITOR = new StationCommandKind(
            "voidcraft", "transporter.set_inhibitor", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Revokes one of the ship's crew's communicators from the Transporter console (plan section 9.1): an action.
     */
    public static final StationCommandKind TRANSPORTER_REVOKE_COMMUNICATOR = new StationCommandKind(
            "voidcraft", "transporter.revoke_communicator", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /**
     * Asks for a transport window on the shield region an installation's chosen beam would cross (plan section 12.3,
     * D-07): an action.
     */
    public static final StationCommandKind TRANSPORTER_REQUEST_WINDOW = new StationCommandKind(
            "voidcraft", "transporter.request_window", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /** Tactical approves or denies a transport window request (plan section 12.3, D-07): an action. */
    public static final StationCommandKind SHIELD_ANSWER_TRANSPORT_WINDOW = new StationCommandKind(
            "voidcraft", "shield.answer_transport_window", CommandDomain.SHIELDS, CommandDisposition.ACTION);

    /** Whether a ship auto-approves friendly transport window requests (D-07): her desired state. */
    public static final StationCommandKind SHIELD_SET_WINDOW_POLICY = new StationCommandKind(
            "voidcraft", "shield.set_window_policy", CommandDomain.SHIELDS, CommandDisposition.DESIRED_STATE);

    /**
     * Engineering's transporter switch (plan section 13.5): every installation of the ship to STANDBY, its demand to
     * zero, or back.
     */
    public static final StationCommandKind TRANSPORTER_SET_ENABLED = new StationCommandKind(
            "voidcraft", "transporter.set_enabled", CommandDomain.POWER, CommandDisposition.DESIRED_STATE);

    /** Sets a transport inhibitor's mode from the Defense console (plan section 5.8). */
    public static final StationCommandKind DEFENSE_SET_INHIBITOR = new StationCommandKind(
            "voidcraft", "defense.set_inhibitor", CommandDomain.DEFENSE, CommandDisposition.DESIRED_STATE);

    /** Sets a transport inhibitor's mode from Damage Control (plan section 5.8). */
    public static final StationCommandKind DAMAGE_CONTROL_SET_INHIBITOR = new StationCommandKind(
            "voidcraft", "damage_control.set_inhibitor", CommandDomain.DAMAGE_CONTROL,
            CommandDisposition.DESIRED_STATE);

    /** Lock the selected target (ADR-0152): an action. */
    public static final StationCommandKind TRANSPORTER_LOCK = new StationCommandKind(
            "voidcraft", "transporter.lock", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /** Energize now, or after a countdown for the operator to step onto the pad (ADR-0152): an action. */
    public static final StationCommandKind TRANSPORTER_ENERGIZE = new StationCommandKind(
            "voidcraft", "transporter.energize", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /** Abort the installation's operation before its commit (ADR-0152): an action. */
    public static final StationCommandKind TRANSPORTER_ABORT = new StationCommandKind(
            "voidcraft", "transporter.abort", CommandDomain.TRANSPORTER, CommandDisposition.ACTION);

    /**
     * The operator's acknowledgement of a landing in vacuum (plan section 7.2): without it a vacuum site is not
     * offered and no transport lands in vacuum; desired state, held until the operation ends.
     */
    public static final StationCommandKind TRANSPORTER_ACKNOWLEDGE_VACUUM = new StationCommandKind(
            "voidcraft", "transporter.acknowledge_vacuum", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /** Put an installation in or out of STANDBY (ADR-0152): desired state. */
    public static final StationCommandKind TRANSPORTER_SET_STANDBY = new StationCommandKind(
            "voidcraft", "transporter.set_standby", CommandDomain.TRANSPORTER, CommandDisposition.DESIRED_STATE);

    /**
     * Stand one shield region down for a friendly transport (ADR-0156, plan section 12.3): SHIELDS domain, so
     * Tactical's (or a one-seat ship's Conn's); an action, because each window is its own.
     */
    public static final StationCommandKind SHIELD_OPEN_TRANSPORT_WINDOW = new StationCommandKind(
            "voidcraft", "shield.open_transport_window", CommandDomain.SHIELDS, CommandDisposition.ACTION);

    /**
     * A Capital flak cannon's Barrage (Issue #716): three real shells from one press. Tactical's WEAPONS-domain
     * action, the same pipeline and the same mount target as a single fire request; the weapon system refuses it
     * for any mount that is not a Capital flak cannon. No bank key, FIRE ALL or ENGAGE ALL ever sends it.
     */
    public static final StationCommandKind WEAPON_REQUEST_BARRAGE = new StationCommandKind(
            "voidcraft", "weapon.request_barrage", CommandDomain.WEAPONS, CommandDisposition.ACTION);

    /** Turns automatic drone dispatch on or off (drone spec section 14). */
    public static final StationCommandKind DRONE_SET_AUTO = new StationCommandKind(
            "voidcraft", "drone.set_auto", CommandDomain.DAMAGE_CONTROL, CommandDisposition.DESIRED_STATE);

    /** Chooses which of the six repair tiers automatic dispatch serves (drone spec section 14). */
    public static final StationCommandKind DRONE_SET_PRIORITY = new StationCommandKind(
            "voidcraft", "drone.set_priority", CommandDomain.DAMAGE_CONTROL, CommandDisposition.DESIRED_STATE);

    /** Sets the drone policy, launch weight, backlog and battery reserve (drone spec section 14). */
    public static final StationCommandKind DRONE_SET_BEHAVIOR = new StationCommandKind(
            "voidcraft", "drone.set_behavior", CommandDomain.DAMAGE_CONTROL, CommandDisposition.DESIRED_STATE);

    /** Launches one docked drone onto the best open task it may do (drone spec section 14). */
    public static final StationCommandKind DRONE_LAUNCH = new StationCommandKind(
            "voidcraft", "drone.launch", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Recalls one drone to its bay (drone spec section 14). */
    public static final StationCommandKind DRONE_RECALL = new StationCommandKind(
            "voidcraft", "drone.recall", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Recalls every drone to its bay (drone spec section 14). */
    public static final StationCommandKind DRONE_RECALL_ALL = new StationCommandKind(
            "voidcraft", "drone.recall_all", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Orders an emergency fleet recall under the Captain's COMMAND authority. */
    public static final StationCommandKind COMMAND_RECALL_DRONES = new StationCommandKind(
            "voidcraft", "command.recall_drones", CommandDomain.COMMAND, CommandDisposition.ACTION);

    /** Sends one drone to one repair task (drone spec section 14). */
    public static final StationCommandKind DRONE_ASSIGN_TASK = new StationCommandKind(
            "voidcraft", "drone.assign_task", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Holds one drone where it is (drone spec section 14). */
    public static final StationCommandKind DRONE_PAUSE = new StationCommandKind(
            "voidcraft", "drone.pause", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Lets a paused drone carry on (drone spec section 14). */
    public static final StationCommandKind DRONE_RESUME = new StationCommandKind(
            "voidcraft", "drone.resume", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Orders a replacement drone from a bay, paid from the bay locker (drone spec section 14). */
    public static final StationCommandKind DRONE_FABRICATE = new StationCommandKind(
            "voidcraft", "drone.fabricate", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Cancels a bay's fabrication order and refunds it in full (drone spec section 14). */
    public static final StationCommandKind DRONE_CANCEL_FABRICATION = new StationCommandKind(
            "voidcraft", "drone.cancel_fabrication", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    /** Services one docked drone back to full hull (drone spec section 14). */
    public static final StationCommandKind DRONE_SERVICE = new StationCommandKind(
            "voidcraft", "drone.service", CommandDomain.DAMAGE_CONTROL, CommandDisposition.ACTION);

    private StationCommandKinds() {
    }

    /**
     * The kinds this issue ships.
     *
     * @return the registered kinds
     */
    public static List<StationCommandKind> registered() {
        return List.of(
                HELM_SET_INTENT,
                POWER_SET_PRIORITY,
                POWER_REQUEST_BREAKER,
                POWER_SET_EMERGENCY_MODE,
                ATMOSPHERE_REQUEST_DOOR,
                ATMOSPHERE_REQUEST_AIRLOCK,
                ATMOSPHERE_REQUEST_OVERRIDE,
                REACTOR_SCRAM,
                REACTOR_SHUTDOWN,
                REACTOR_RESTART,
                REACTOR_FLUSH_COOLANT,
                REACTOR_SET_TARGET,
                SHIELD_SET_ALLOCATION,
                SHIELD_SET_OVERCHARGE,
                SHIELD_SET_FREQUENCY,
                SHIELD_SET_REINFORCEMENT,
                SHIELD_SET_COLOUR,
                SHIELD_SET_ENABLED,
                WEAPON_REQUEST_FIRE,
                LAUNCHER_REQUEST_LAUNCH,
                POINT_DEFENSE_SET_MODE,
                SENSOR_SET_MODE,
                TARGETING_SELECT,
                EWAR_SET_MODE,
                TARGETING_RELEASE,
                WEAPON_REQUEST_BANK_FIRE,
                POINT_DEFENSE_SET_MODE_ALL,
                TRACTOR_SET_MODE,
                TRACTOR_SET_STRENGTH,
                TRACTOR_SELECT_TARGET,
                TRACTOR_RELEASE_TARGET,
                VIEWSCREEN_REQUEST_VIEW,
                HELM_SET_THROTTLE,
                NAV_SET_AUTOPILOT,
                NAV_SET_TARGET,
                TRACTOR_SET_LENGTH,
                WEAPON_SET_ENGAGE_ALL,
                HELM_SET_POWER_DISTRIBUTION,
                TARGETING_SET_TRACKS,
                COMMAND_CLAIM_CONSOLE,
                TRACTOR_SET_MODE_ALL,
                AUTOMATION_REQUEST_EDIT,
                DEFENSE_SET_POLARIZATION,
                DEFENSE_SET_POLARIZATION_POWER,
                DEFENSE_SET_STEALTH,
                TRANSPORTER_SELECT_TARGET,
                TRANSPORTER_LOCK,
                TRANSPORTER_ENERGIZE,
                TRANSPORTER_ABORT,
                TRANSPORTER_SET_STANDBY,
                SHIELD_OPEN_TRANSPORT_WINDOW,
                TRANSPORTER_SELECT_SITE,
                TRANSPORTER_RECALL_CREW,
                TRANSPORTER_SCAN_SHIP,
                TRANSPORTER_PATTERN_LOCK,
                TRANSPORTER_INVOLUNTARY_ENERGIZE,
                TRANSPORTER_RELEASE_BRIG,
                COMMAND_AUTHORIZE_INVOLUNTARY,
                TRANSPORTER_SET_INHIBITOR,
                DEFENSE_SET_INHIBITOR,
                DAMAGE_CONTROL_SET_INHIBITOR,
                TRANSPORTER_REVOKE_COMMUNICATOR,
                TRANSPORTER_REQUEST_WINDOW,
                SHIELD_ANSWER_TRANSPORT_WINDOW,
                SHIELD_SET_WINDOW_POLICY,
                TRANSPORTER_SET_ENABLED,
                TRANSPORTER_ACKNOWLEDGE_VACUUM,
                TRANSPORTER_SELECT_DEPLOYMENT,
                TRANSPORTER_SELECT_STATION,
                TRANSPORTER_SELECT_BEACON,
                TRANSPORTER_EXTRACT_BEACON,
                WEAPON_REQUEST_BARRAGE,
                NAV_PLANET_TRANSITION,
                NAV_SET_ROUTE,
                HELM_SET_VERTICAL_MODE,
                WARP_HELM,
                WARP_ENGINEERING,
                WARP_COMMAND,
                DRONE_SET_AUTO,
                DRONE_SET_PRIORITY,
                DRONE_SET_BEHAVIOR,
                DRONE_LAUNCH,
                DRONE_RECALL,
                DRONE_RECALL_ALL,
                COMMAND_RECALL_DRONES,
                DRONE_ASSIGN_TASK,
                DRONE_PAUSE,
                DRONE_RESUME,
                DRONE_FABRICATE,
                DRONE_CANCEL_FABRICATION,
                DRONE_SERVICE,
                SENSOR_MARK_SUBSYSTEM,
                SENSOR_SET_FIRE_CONTROL_MODE,
                SENSOR_SCAN_TARGET,
                SENSOR_SET_SCAN_FOCUS,
                POWER_RELEASE_LIFE_SUPPORT_LOCK,
                NAV_INTERCEPT,
                NAV_SLIPSTREAM,
                TRACTOR_SET_SWITCH,
                TRACTOR_SET_AUTO_LEVEL,
                TRACTOR_GROUP,
                TRACTOR_AUTO_CATCH);
    }
}

package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.station.CommandDomain;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Issue #161's alert vocabulary: every message the ship can put in front of its crew.
 *
 * <p>Typed, never free text. Each entry names its default severity, the command domains whose seats
 * can act on it (read against {@code StationPermissions}' own role-to-domain table, never a second
 * routing table), what kind of subject it may name, and how long an event-raised occurrence stays
 * live after the last one. The display name is a translation key derived from the constant, so a
 * client localizes every alert and a server can never put a sentence of its own on the wire.
 *
 * <p><b>Declaration order is priority within a severity.</b> Severity is compared first, and among
 * equal severities the earlier constant wins — which is how "a hull breach outranks a weapon
 * overheat, always" is made structural rather than hoped for: {@link #HULL_BREACH} is
 * {@link AlertLevel#CRITICAL} and declared first, {@link #WEAPON_OVERHEATED} can never exceed
 * {@link AlertLevel#WARNING} ({@link #maximumLevel()}).
 *
 * <p>Two natures share one entry. <i>Event</i> occurrences ({@code raise}) are discrete committed
 * outcomes — a shield hit, a launch aimed at this hull — and expire {@link #lifetimeTicks()} after
 * the most recent one. <i>Condition</i> occurrences ({@code hold}) are committed state that is still
 * true — a reactor in a thermal alarm, a pressure path to vacuum — and live exactly while the
 * condition does, then vanish. A kind with a zero lifetime is condition-only.
 */
public enum ShipAlertKind {

    /**
     * The ship is destroyed (Issue #312, ADR-0121): every generator she carried is lost, or her hull is
     * broken past the structural threshold. Terminal, so it outranks everything, and announced to
     * everyone aboard: there is no seat a destroyed ship's crew can fight from.
     */
    SHIP_DESTROYED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.FLIGHT, CommandDomain.WEAPONS, CommandDomain.POWER, CommandDomain.DAMAGE_CONTROL),

    /**
     * The ship is out of the fight (Issue #312, ADR-0121): her weapons, propulsion or power are lost.
     * Each occurrence names one lost core component, or none when only power is lost; what to repair to
     * bring her back is Damage Control's and Engineering's, and it is announced to everyone aboard.
     */
    MISSION_KILLED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.ANNOUNCED,
            CommandDomain.FLIGHT, CommandDomain.WEAPONS, CommandDomain.POWER, CommandDomain.DAMAGE_CONTROL),

    /**
     * The hull has been opened by committed damage: raised as an event when a plan removes hull, and
     * held as a condition for as long as the ship carries a durable breach cell.
     */
    HULL_BREACH(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.CELL, 200, Visibility.ANNOUNCED,
            CommandDomain.DAMAGE_CONTROL),

    /** A guided munition was launched with this hull as its target. */
    TORPEDO_INCOMING(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 200, Visibility.SEATED,
            CommandDomain.WEAPONS, CommandDomain.FLIGHT),

    /** A shield region has collapsed. */
    SHIELDS_COLLAPSED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.REGION, 100, Visibility.ANNOUNCED,
            CommandDomain.SHIELDS, CommandDomain.POWER),

    /** An active pressure path is venting a compartment. */
    DECOMPRESSION(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.CONNECTION, 0, Visibility.LIGHTS,
            CommandDomain.DAMAGE_CONTROL),

    /** A reactor is in a heat alarm. */
    REACTOR_WARNING(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.REACTOR, 0, Visibility.LIGHTS,
            CommandDomain.POWER),

    /** A reactor's coolant is exhausted or its cooling is degraded. */
    COOLANT_LOW(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.REACTOR, 0, Visibility.LIGHTS,
            CommandDomain.POWER),

    /** A secondary hazard — a fire — is burning aboard. */
    FIRE(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.CELL, 0, Visibility.LIGHTS,
            CommandDomain.DAMAGE_CONTROL),

    /** Thrust has been lost from one or more actuators, or from all of them. */
    PROPULSION_OFFLINE(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.SEATED,
            CommandDomain.FLIGHT, CommandDomain.POWER),

    /**
     * The power networks are serving less than their load: short, starved, or with nothing left to
     * serve it from. Critical when almost nothing demanded is served.
     */
    POWER_SUPPLY_LOW(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.NONE, 0, Visibility.LIGHTS,
            CommandDomain.POWER, CommandDomain.DAMAGE_CONTROL),

    /**
     * Reactors, generators, storage, breakers or conduits are physically damaged; critical when no
     * generator is left able to produce.
     */
    POWER_DAMAGED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.POWER, CommandDomain.DAMAGE_CONTROL),

    /** Weapon mounts, launchers or point defense are physically damaged; critical when no weapon is left. */
    WEAPONS_DAMAGED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.WEAPONS, CommandDomain.DAMAGE_CONTROL),

    /** Shield emitters are physically damaged; critical when none is left. */
    SHIELD_EMITTERS_DAMAGED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.SHIELDS, CommandDomain.DAMAGE_CONTROL),

    /** Sensor or electronic-warfare arrays are physically damaged; critical when no array is left. */
    SENSORS_DAMAGED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.SENSORS, CommandDomain.DAMAGE_CONTROL),

    /** Life support, airlock controllers or doors are physically damaged; critical when no life support is left. */
    LIFE_SUPPORT_DAMAGED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.DAMAGE_CONTROL),

    /** Hull, console, conduit or coolant blocks were destroyed and have not been rebuilt. */
    HULL_DAMAGED(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.CELL, 0, Visibility.LIGHTS,
            CommandDomain.DAMAGE_CONTROL),

    /** Any other system — a hull camera, a fixture — is physically damaged. */
    SYSTEMS_DAMAGED(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.DAMAGE_CONTROL),

    /**
     * Healthy equipment is not being fed because of something upstream of it — a cut conduit, a
     * lost generator, a saturated cable. No repair is owed to the equipment itself.
     */
    SYSTEMS_UNPOWERED(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.COMPONENT, 0, Visibility.LIGHTS,
            CommandDomain.POWER, CommandDomain.DAMAGE_CONTROL),

    /** A conduit network is carrying more than its rating. */
    POWER_OVERLOAD(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NETWORK, 0, Visibility.LIGHTS,
            CommandDomain.POWER),

    /** A shield region has tripped or is otherwise in alarm, short of collapse. */
    SHIELD_FAULT(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.REGION, 0, Visibility.LIGHTS,
            CommandDomain.SHIELDS, CommandDomain.POWER),

    /** A weapon mount has reached its tripping heat. */
    WEAPON_OVERHEATED(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.COMPONENT, 0, Visibility.SEATED,
            CommandDomain.WEAPONS),

    /** Electronic warfare is degrading this hull's sensor suite. */
    JAMMING_DETECTED(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.NONE, 0, Visibility.SEATED,
            CommandDomain.SENSORS, CommandDomain.WEAPONS),

    /** A fire-control lock this hull's crew held has broken. */
    TARGET_LOCK_LOST(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 100, Visibility.SEATED,
            CommandDomain.WEAPONS),

    /**
     * A tractor beam this hull held broke on a fault (ADR-0072 D10): raised on the source, naming
     * only its own emitter. A crew's own release and a completed push are not losses and raise nothing.
     */
    TRACTOR_LOST(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.COMPONENT, 100, Visibility.SEATED,
            CommandDomain.WEAPONS),

    /**
     * Another hull's tractor beam is holding this one (ADR-0072 D10): a condition on the target, warning
     * once the beam's strain passes half its limit, announced to everyone aboard — the hull is not
     * where the helm puts it — and never naming who holds it.
     */
    TRACTOR_HELD(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.FLIGHT, CommandDomain.WEAPONS, CommandDomain.SHIELDS),

    /** A reactor is not producing power. */
    REACTOR_OFFLINE(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.REACTOR, 0, Visibility.LIGHTS,
            CommandDomain.POWER),

    /** A shot struck this hull's shields. */
    SHIELDS_HIT(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.REGION, 60, Visibility.ANNOUNCED,
            CommandDomain.SHIELDS),

    /** Point defense has fired at an inbound munition. */
    POINT_DEFENSE_ENGAGING(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.NONE, 40, Visibility.ANNOUNCED,
            CommandDomain.WEAPONS),

    /**
     * The ship is near the edge of a match arena's play volume (CAUTION) or outside it (CRITICAL), Issue #315: outside
     * for ten seconds, she counts as out of the fight until she is back. Raised on this ship only, so only her own crew
     * are told, and announced to everyone aboard: the Helm can act on it, and everyone else should know why.
     * Declared last so no existing kind's wire number moves.
     */
    ARENA_BOUNDARY(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.NONE, 40, Visibility.ANNOUNCED,
            CommandDomain.FLIGHT),

    /**
     * A hostile transport committed aboard this ship (ADR-0152 Amendment 9, plan section 11.5): her own crew know her
     * interior, so they are told someone was beamed aboard, announced to everyone aboard and routed to the Captain and
     * Tactical, naming no one. It names the cell they arrived in (plan section 11.5's room) when her security sensing
     * saw it: a working inhibitor in that room or a working sensor array of her own; otherwise she is raised
     * {@link #UNAUTHORIZED_TRANSPORT_SIGNATURE} instead (ADR-0152 Amendment 15).
     */
    INTRUDER_ALERT(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.CELL, 200, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.WEAPONS, CommandDomain.TRANSPORTER,
            CommandDomain.DEFENSE),

    /**
     * A hostile transporter holds a pattern lock on someone aboard and is beaming them out against their will (ADR-0156
     * D5, plan section 11.4): her crew have the warning's seconds to raise a shield, switch on an inhibitor or jam.
     * Announced, as the intruder alert is, naming no one. Declared last so no existing kind's wire number moves.
     */
    HOSTILE_TRANSPORTER_LOCK(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 190, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.WEAPONS, CommandDomain.TRANSPORTER,
            CommandDomain.DEFENSE),

    /**
     * A transport inhibitor that was on stopped working: unserved, inoperative or destroyed (plan section 5.8). It
     * names the inhibitor, and its rooms are no longer protected.
     */
    TRANSPORT_INHIBITOR_OFFLINE(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.COMPONENT, 200,
            Visibility.SEATED, CommandDomain.TRANSPORTER, CommandDomain.DEFENSE, CommandDomain.DAMAGE_CONTROL),

    /**
     * A hostile transport committed aboard, but nothing of hers saw where (plan section 11.5): no working inhibitor
     * in the room and no working sensor array of her own. Names no room.
     */
    UNAUTHORIZED_TRANSPORT_SIGNATURE(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 200,
            Visibility.ANNOUNCED, CommandDomain.COMMAND, CommandDomain.WEAPONS, CommandDomain.TRANSPORTER,
            CommandDomain.DEFENSE),

    /**
     * Someone fell out of her warp bubble in transit (Issue #43, ADR-0171): left in deep space at the point on the lane
     * where she was. Announced to everyone aboard and routed to the Captain and the Helm, naming no one; the crew's
     * message and the star map's marker say who and where. Declared last so no existing kind's wire number moves.
     */
    MAN_OVERBOARD(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 400, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.FLIGHT),

    /**
     * ADR-0171 Amendment 5: the Captain (or a Helm with nobody in the chair) authorised an emergency warp, which
     * overrides the drive's safety procedures for one warp. Announced: everyone aboard should know she is about to
     * leave whatever her condition. Declared last so no existing kind's wire number moves.
     */
    EMERGENCY_WARP_AUTHORIZED(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 200, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.NAVIGATION, CommandDomain.POWER),

    /** ADR-0171 Amendment 5: the emergency override took Engineering's confirmation out of the warp; Engineering's. */
    ENGINEERING_CONFIRMATION_OVERRIDDEN(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 200,
            Visibility.SEATED, CommandDomain.POWER, CommandDomain.COMMAND, CommandDomain.NAVIGATION),

    /** ADR-0171 Amendment 5: an emergency warp's field is charging. Announced. */
    EMERGENCY_WARP_CHARGING(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.NONE, 200, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.NAVIGATION, CommandDomain.POWER),

    /** ADR-0171 Amendment 5: the Helm (or the Captain) engaged an emergency warp; the spin-up has begun. Announced. */
    EMERGENCY_WARP_ENGAGING(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 120, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.NAVIGATION, CommandDomain.POWER),

    /**
     * ADR-0171 Amendment 5: an emergency warp failed for something other than power: what it needed was lost before
     * departure, or a hazard, a lost coil or the destination ended its transit early. Announced.
     */
    EMERGENCY_WARP_FAILED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 300, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.NAVIGATION, CommandDomain.POWER),

    /** ADR-0171 Amendment 5: an emergency warp failed for power: no reactor, a scram, or the sustain load short. */
    EMERGENCY_WARP_POWER_FAILED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 300,
            Visibility.ANNOUNCED, CommandDomain.COMMAND, CommandDomain.NAVIGATION, CommandDomain.POWER),

    /**
     * Issue #685 (E3), plan section 11.5's "external hull crushed": a collision committed damage to the hull, in a
     * crash with the ground or another ship. It names the first cell the slice changed and is raised once a slice, so
     * one crash is one alert that updates. WARNING when a block was crushed away, CAUTION when the hull was only
     * dented. Felt by everyone aboard. A crash is not called a breach: {@link #HULL_BREACH} stays the weapons' event,
     * and the breach condition still holds while a crushed hull is open.
     */
    HULL_CRUSHED(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.CELL, 200, Visibility.ANNOUNCED,
            CommandDomain.FLIGHT, CommandDomain.DAMAGE_CONTROL),

    /** ADR-0180: the hull is past the warning line. Announced: everyone aboard needs to know. */
    HULL_HEAT(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.SHIELDS, CommandDomain.DAMAGE_CONTROL, CommandDomain.FLIGHT),

    /** ADR-0180: the crew is being irradiated. */
    RADIATION_EXPOSURE(AlertLevel.CAUTION, AlertLevel.CRITICAL, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.SHIELDS, CommandDomain.FLIGHT),

    /** ENV-F1: a stellar flare is coming or erupting. */
    SOLAR_FLARE(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.COMMAND, CommandDomain.SHIELDS, CommandDomain.FLIGHT, CommandDomain.SENSORS),

    /** Battery output is reserved for air. */
    LIFE_SUPPORT_LOCK(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 0, Visibility.ANNOUNCED,
            CommandDomain.POWER, CommandDomain.COMMAND, CommandDomain.DAMAGE_CONTROL),

    /**
     * ADR-0187 C7: another ship has torn into this ship's warp bubble. Raised once at the tear, aboard the ship whose
     * bubble it is and never aboard the one breaking in (her crew know; the owner's live test of 30 Dec), through the
     * same book as every alert: red from the tear for 10 s, past the film's fight, then it lapses and her level is what
     * her own alerts make it. Not raised when the chaser's stealth hides her from all the host's crew. Announced: the
     * tear is felt by everyone aboard. Appended, so every kind before it keeps its number on the wire.
     */
    SLIPSTREAM_BREACH(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 200, Visibility.ANNOUNCED,
            CommandDomain.NAVIGATION, CommandDomain.COMMAND);

    /** The translation key prefix every kind's display name is under. */
    public static final String TRANSLATION_PREFIX = "voidcraft.ship_alert.";

    private final AlertLevel defaultLevel;
    private final AlertLevel maximumLevel;
    private final SubjectType subjectType;
    private final int lifetimeTicks;
    private final Visibility visibility;
    private final Set<CommandDomain> domains;

    ShipAlertKind(
            AlertLevel defaultLevel,
            AlertLevel maximumLevel,
            SubjectType subjectType,
            int lifetimeTicks,
            Visibility visibility,
            CommandDomain first,
            CommandDomain... rest) {
        if (defaultLevel == AlertLevel.NOMINAL || maximumLevel.compareTo(defaultLevel) < 0) {
            throw new IllegalArgumentException("an alert kind must be at least CAUTION and its ceiling");
        }
        this.defaultLevel = defaultLevel;
        this.maximumLevel = maximumLevel;
        this.subjectType = Objects.requireNonNull(subjectType, "subjectType");
        this.lifetimeTicks = lifetimeTicks;
        this.visibility = Objects.requireNonNull(visibility, "visibility");
        this.domains = Set.copyOf(EnumSet.of(first, rest));
    }

    /** @return the severity an occurrence carries when its source names none */
    public AlertLevel defaultLevel() {
        return defaultLevel;
    }

    /** @return the most severe level an occurrence of this kind may carry */
    public AlertLevel maximumLevel() {
        return maximumLevel;
    }

    /** @return what an occurrence's subject is allowed to name */
    public SubjectType subjectType() {
        return subjectType;
    }

    /** @return how long an event occurrence stays live after the last one; zero for condition-only */
    public int lifetimeTicks() {
        return lifetimeTicks;
    }

    /** @return whether occurrences of this kind may be raised as discrete events */
    public boolean raisable() {
        return lifetimeTicks > 0;
    }

    /** @return how far beyond a relevant seat this kind is disclosed */
    public Visibility visibility() {
        return visibility;
    }

    /** @return the command domains whose seats this kind is relevant to, never empty */
    public Set<CommandDomain> domains() {
        return domains;
    }

    /**
     * The level an occurrence is recorded at, clamped into this kind's range.
     *
     * @param requested the level a source asked for
     * @return the level between {@link #defaultLevel()} and {@link #maximumLevel()}
     */
    public AlertLevel clamp(AlertLevel requested) {
        Objects.requireNonNull(requested, "requested");
        if (requested.compareTo(defaultLevel) < 0) {
            return defaultLevel;
        }
        return requested.compareTo(maximumLevel) > 0 ? maximumLevel : requested;
    }

    /** @return the client translation key this kind is displayed under */
    public String translationKey() {
        return TRANSLATION_PREFIX + name().toLowerCase(Locale.ROOT);
    }

    /**
     * How far beyond a relevant seat a kind is disclosed, which is decided by what someone standing
     * on the deck can already perceive without one.
     */
    public enum Visibility {

        /**
         * Only a seat the kind is relevant to, or the Captain's overview. What a reactor, a mount, a
         * lock or the sensor suite is doing is not visible from the deck.
         */
        SEATED,

        /**
         * As {@link #SEATED}, and its level also lights the bridge: Issue #19's console alert lights
         * already show this kind's severity to anyone aboard, so it counts towards the ship level a
         * player aboard is shown — the level, never the alert itself.
         */
        LIGHTS,

        /**
         * Announced to everyone aboard, without a subject: a shield flash, missing hull and
         * point-defense tracers are already visible from the deck.
         */
        ANNOUNCED
    }

    /** What an occurrence of a kind may name aboard its own hull. */
    public enum SubjectType {

        /** Nothing; the alert is about the ship as a whole. */
        NONE,

        /** One of the ship's own shield regions. */
        REGION,

        /** One of the ship's own components. */
        COMPONENT,

        /** One of the ship's own block cells. */
        CELL,

        /** One of the ship's own reactor nodes. */
        REACTOR,

        /** One of the ship's own conduit networks. */
        NETWORK,

        /** One of the ship's own compartment pressure paths. */
        CONNECTION
    }
}

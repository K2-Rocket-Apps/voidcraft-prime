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

    /** The hull has been opened by committed damage. */
    HULL_BREACH(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.CELL, 200,
            CommandDomain.DAMAGE_CONTROL),

    /** A guided munition was launched with this hull as its target. */
    TORPEDO_INCOMING(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.NONE, 200,
            CommandDomain.WEAPONS, CommandDomain.FLIGHT),

    /** A shield region has collapsed. */
    SHIELDS_COLLAPSED(AlertLevel.CRITICAL, AlertLevel.CRITICAL, SubjectType.REGION, 100,
            CommandDomain.SHIELDS, CommandDomain.POWER),

    /** An active pressure path is venting a compartment. */
    DECOMPRESSION(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.CONNECTION, 0,
            CommandDomain.DAMAGE_CONTROL),

    /** A reactor is in a heat alarm. */
    REACTOR_WARNING(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.REACTOR, 0,
            CommandDomain.POWER),

    /** A reactor's coolant is exhausted or its cooling is degraded. */
    COOLANT_LOW(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.REACTOR, 0,
            CommandDomain.POWER),

    /** A secondary hazard — a fire — is burning aboard. */
    FIRE(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.CELL, 0,
            CommandDomain.DAMAGE_CONTROL),

    /** Thrust has been lost from one or more actuators, or from all of them. */
    PROPULSION_OFFLINE(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.COMPONENT, 0,
            CommandDomain.FLIGHT, CommandDomain.POWER),

    /** A conduit network is carrying more than its rating. */
    POWER_OVERLOAD(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NETWORK, 0,
            CommandDomain.POWER),

    /** A shield region has tripped or is otherwise in alarm, short of collapse. */
    SHIELD_FAULT(AlertLevel.WARNING, AlertLevel.CRITICAL, SubjectType.REGION, 0,
            CommandDomain.SHIELDS, CommandDomain.POWER),

    /** A weapon mount has reached its tripping heat. */
    WEAPON_OVERHEATED(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.COMPONENT, 0,
            CommandDomain.WEAPONS),

    /** Electronic warfare is degrading this hull's sensor suite. */
    JAMMING_DETECTED(AlertLevel.CAUTION, AlertLevel.WARNING, SubjectType.NONE, 0,
            CommandDomain.SENSORS, CommandDomain.WEAPONS),

    /** A fire-control lock this hull's crew held has broken. */
    TARGET_LOCK_LOST(AlertLevel.WARNING, AlertLevel.WARNING, SubjectType.NONE, 100,
            CommandDomain.WEAPONS),

    /** A reactor is not producing power. */
    REACTOR_OFFLINE(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.REACTOR, 0,
            CommandDomain.POWER),

    /** A shot struck this hull's shields. */
    SHIELDS_HIT(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.REGION, 60,
            CommandDomain.SHIELDS),

    /** Point defense has fired at an inbound munition. */
    POINT_DEFENSE_ENGAGING(AlertLevel.CAUTION, AlertLevel.CAUTION, SubjectType.NONE, 40,
            CommandDomain.WEAPONS);

    /** The translation key prefix every kind's display name is under. */
    public static final String TRANSLATION_PREFIX = "voidcraft.ship_alert.";

    private final AlertLevel defaultLevel;
    private final AlertLevel maximumLevel;
    private final SubjectType subjectType;
    private final int lifetimeTicks;
    private final Set<CommandDomain> domains;

    ShipAlertKind(
            AlertLevel defaultLevel,
            AlertLevel maximumLevel,
            SubjectType subjectType,
            int lifetimeTicks,
            CommandDomain first,
            CommandDomain... rest) {
        if (defaultLevel == AlertLevel.NOMINAL || maximumLevel.compareTo(defaultLevel) < 0) {
            throw new IllegalArgumentException("an alert kind must be at least CAUTION and its ceiling");
        }
        this.defaultLevel = defaultLevel;
        this.maximumLevel = maximumLevel;
        this.subjectType = Objects.requireNonNull(subjectType, "subjectType");
        this.lifetimeTicks = lifetimeTicks;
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

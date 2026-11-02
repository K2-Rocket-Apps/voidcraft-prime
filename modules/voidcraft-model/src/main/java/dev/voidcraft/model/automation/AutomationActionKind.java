package dev.voidcraft.model.automation;

import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Locale;

/**
 * THEN: one action, which is always one or more existing station commands (ADR-0146 D4).
 *
 * <p>An action names the console roles that may carry it out, best first, and the command kinds it submits. The rule
 * engine sends it from a server seat at the ship's own console of one of those roles, only while no crew member or
 * other automation holds a console of that role, so the station pipeline and the subsystem's own handler decide it
 * exactly as they decide a crew member's press. An action never names a ship, a contact or a world position: what
 * it acts on is the rule's own ship, and, for a door, a breaker or an airlock, one ship-local cell.
 */
public enum AutomationActionKind {

    /** Set the Helm throttle lever. */
    THROTTLE("set throttle to %1$s", List.of(StationRoles.HELM),
            List.of(StationCommandKinds.HELM_SET_THROTTLE), AutomationValue.PERCENT, AutomationValue.NONE, false),
    /** Press ALL STOP. */
    ALL_STOP("press ALL STOP", List.of(StationRoles.HELM), List.of(StationCommandKinds.HELM_SET_INTENT),
            AutomationValue.NONE, AutomationValue.NONE, false),
    /** Press EMERGENCY STOP. */
    EMERGENCY_STOP("press EMERGENCY STOP", List.of(StationRoles.HELM), List.of(StationCommandKinds.HELM_SET_INTENT),
            AutomationValue.NONE, AutomationValue.NONE, false),
    /** Move the Helm's power pips. */
    POWER_PIPS("set power pips: %1$s %2$s", List.of(StationRoles.HELM),
            List.of(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION), AutomationValue.POWER_FAMILY,
            AutomationValue.PIPS, false),
    /** Give the autopilot an order that needs no target. */
    AUTOPILOT("autopilot %1$s", List.of(StationRoles.HELM), List.of(StationCommandKinds.NAV_SET_AUTOPILOT),
            AutomationValue.AUTOPILOT_ORDER, AutomationValue.NONE, false),
    /** Press ENGAGE ALL or DISENGAGE. */
    ENGAGE_ALL("%1$s", List.of(StationRoles.TACTICAL), List.of(StationCommandKinds.WEAPON_SET_ENGAGE_ALL),
            AutomationValue.ENGAGEMENT, AutomationValue.NONE, false),
    /** Set every point-defense mount's mode. */
    POINT_DEFENSE("point defense %1$s", List.of(StationRoles.TACTICAL),
            List.of(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL), AutomationValue.POINT_DEFENSE_MODE,
            AutomationValue.NONE, false),
    /** Raise or lower the shields. */
    SHIELDS("shields %1$s", List.of(StationRoles.TACTICAL), List.of(StationCommandKinds.SHIELD_SET_ENABLED),
            AutomationValue.ON_OFF, AutomationValue.NONE, false),
    /** Boost one shield face (overcharge to 130%) or return it to nominal. */
    SHIELD_BOOST("shield boost on %1$s %2$s", List.of(StationRoles.TACTICAL),
            List.of(StationCommandKinds.SHIELD_SET_OVERCHARGE), AutomationValue.SHIELD_FACE, AutomationValue.ON_OFF,
            false),
    /** Command one reactor, or every reactor. */
    REACTOR("%2$s on %1$s", List.of(StationRoles.ENGINEERING),
            List.of(StationCommandKinds.REACTOR_SCRAM, StationCommandKinds.REACTOR_SHUTDOWN,
                    StationCommandKinds.REACTOR_RESTART, StationCommandKinds.REACTOR_FLUSH_COOLANT,
                    StationCommandKinds.REACTOR_SET_TARGET),
            AutomationValue.REACTOR_SELECTION, AutomationValue.REACTOR_COMMAND, false),
    /** Open or close one breaker. */
    BREAKER("%1$s the breaker at %3$s", List.of(StationRoles.ENGINEERING),
            List.of(StationCommandKinds.POWER_REQUEST_BREAKER), AutomationValue.BREAKER_POSITION, AutomationValue.NONE,
            true),
    /** Open, close or set one door to automatic. */
    DOOR("set the door at %3$s to %1$s", List.of(StationRoles.DAMAGE_CONTROL),
            List.of(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR), AutomationValue.DOOR_COMMAND, AutomationValue.NONE,
            true),
    /** Cycle one airlock. */
    AIRLOCK("cycle airlock at %3$s to %1$s", List.of(StationRoles.DAMAGE_CONTROL),
            List.of(StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK), AutomationValue.AIRLOCK_SIDE,
            AutomationValue.NONE, true),
    /** Set every sensor array's mode. */
    SENSOR_MODE("sensors %1$s", List.of(StationRoles.SCIENCE), List.of(StationCommandKinds.SENSOR_SET_MODE),
            AutomationValue.SENSOR_MODE, AutomationValue.NONE, false),
    /** Release every tractor beam. */
    TRACTOR_RELEASE("release every tractor beam", List.of(StationRoles.OPERATIONS, StationRoles.TACTICAL),
            List.of(StationCommandKinds.TRACTOR_SET_MODE_ALL), AutomationValue.NONE, AutomationValue.NONE, false),
    /** Change what the main viewscreen shows. */
    VIEWSCREEN("viewscreen %1$s", List.of(StationRoles.VIEWSCREEN, StationRoles.CAPTAIN, StationRoles.HELM,
            StationRoles.TACTICAL, StationRoles.SCIENCE, StationRoles.ENGINEERING),
            List.of(StationCommandKinds.VIEWSCREEN_REQUEST_VIEW), AutomationValue.VIEW, AutomationValue.NONE, false);

    private final String phrase;
    private final List<StationRole> roles;
    private final List<StationCommandKind> commands;
    private final AutomationValue first;
    private final AutomationValue second;
    private final boolean needsCell;

    AutomationActionKind(String phrase, List<StationRole> roles, List<StationCommandKind> commands,
            AutomationValue first, AutomationValue second, boolean needsCell) {
        this.phrase = phrase;
        this.roles = roles;
        this.commands = commands;
        this.first = first;
        this.second = second;
        this.needsCell = needsCell;
    }

    /** @return the console roles that may carry it out, best first */
    public List<StationRole> roles() {
        return roles;
    }

    /** @return every command kind it may submit */
    public List<StationCommandKind> commands() {
        return commands;
    }

    /** @return what its first argument may hold */
    public AutomationValue first() {
        return first;
    }

    /** @return what its second argument may hold */
    public AutomationValue second() {
        return second;
    }

    /** @return whether it acts on one ship-local cell: a breaker, a door or an airlock */
    public boolean needsCell() {
        return needsCell;
    }

    /**
     * @param a its first argument
     * @param b its second argument
     * @param cell the cell it names, as words, or empty
     * @return the action in words
     */
    public String describe(int a, int b, String cell) {
        String secondWords = this == POWER_PIPS && a == 3 ? "" : second.label(b);
        return String.format(Locale.ROOT, phrase, first.label(a), secondWords, cell).trim();
    }
}

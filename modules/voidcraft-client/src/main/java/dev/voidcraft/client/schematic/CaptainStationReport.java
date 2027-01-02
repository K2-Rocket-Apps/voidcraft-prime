package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.contract.bridge.PowerNetworkDetailProjection;
import dev.voidcraft.contract.bridge.ReactorNodeProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * AT EVERY STATION: one line for each of the ship's stations, for the Captain's Overview card, from only what the
 * Captain's seat is really sent.
 *
 * <p>The seat's bridge readout carries each station's own detail only to a seat whose role is granted that station's
 * domain. The Captain's role is granted command and the main viewer, so by default the readout brings it the crew
 * roster and the alerts and no station's detail; a server that lends the seat more domains sends more. What the
 * Captain is always sent is the whole-ship systems feed (ADR-0061), so each line is taken from the station's own
 * detail when the seat has it, from the systems feed otherwise, and says NO REPORT when neither has anything for it.
 * The feed lists a capped number of components; on a hull past the cap every count taken from the list says it is of
 * the listed parts only, and finding none of a kind there is not taken as proof she has none.
 *
 * <p>Each line also says who is at the station, from the roster: at the controls, manned, or unmanned. A roster that
 * was capped or names a seat with no role cannot prove a station is empty, and says so.
 *
 * @param rows one per station, in {@link Station} order; the transporter's only when she has one or it is crewed
 */
public record CaptainStationReport(List<Row> rows) {

    private static final String PREFIX = "voidcraft.captain.station.";

    public CaptainStationReport {
        rows = List.copyOf(rows);
    }

    /** The stations the report has a line for. */
    public enum Station {
        HELM(StationRoles.HELM),
        TACTICAL(StationRoles.TACTICAL),
        ENGINEERING(StationRoles.ENGINEERING),
        SCIENCE(StationRoles.SCIENCE),
        DAMAGE_CONTROL(StationRoles.DAMAGE_CONTROL),
        TRANSPORTER(StationRoles.TRANSPORTER);

        private final StationRole role;

        Station(StationRole role) {
            this.role = role;
        }

        /** @return the role a crew member sits at it in */
        public StationRole role() {
            return role;
        }

        /** @return the translation key of its name */
        public String nameKey() {
            return PREFIX + "name." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** Who is at a station, as the roster tells it. */
    public enum Crew {
        /** A crew member sits there and holds its controls. */
        AT_CONTROLS,
        /** A crew member sits there. */
        MANNED,
        /** A crew member's seat there is suspended. */
        SUSPENDED,
        /** Nobody sits there. */
        UNMANNED,
        /** The roster could not list every seat, so it cannot say. */
        NOT_LISTED,
        /** The seat has no roster. */
        NO_REPORT;

        /** @return the translation key of its word */
        public String key() {
            return PREFIX + "crew." + name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * One station's line.
     *
     * @param station the station
     * @param value what is happening there, in about 22 characters
     * @param state the state the value is drawn in
     * @param crew who is at it
     */
    public record Row(Station station, ConsoleText value, ConsoleState state, Crew crew) {

        public Row {
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(crew, "crew");
        }

        /** @return the translation key of the station's name */
        public String nameKey() {
            return station.nameKey();
        }
    }

    /**
     * The report for one ship.
     *
     * @param readout the seat's bridge readout, empty before it arrives
     * @param systems the seat's systems feed, empty before it arrives
     * @param sensors what she can see with, from the same feed
     * @param transporter her transporters' status, only when it was sent to this seat while it is open
     * @return the lines
     */
    public static CaptainStationReport of(Optional<BridgeReadoutProjection> readout,
            Optional<ShipSystemsProjection> systems, SensorFitReport sensors,
            Optional<TransporterShipStatus> transporter) {
        Objects.requireNonNull(readout, "readout");
        Objects.requireNonNull(systems, "systems");
        Objects.requireNonNull(sensors, "sensors");
        Objects.requireNonNull(transporter, "transporter");
        Optional<BridgeReadoutProjection> crewed = readout.filter(BridgeReadoutProjection::available);
        List<Row> rows = new ArrayList<>();
        rows.add(line(Station.HELM, helm(crewed.map(BridgeReadoutProjection::helm), systems), crewed));
        rows.add(line(Station.TACTICAL, tactical(crewed.map(BridgeReadoutProjection::tactical), systems), crewed));
        rows.add(line(Station.ENGINEERING, engineering(crewed.map(BridgeReadoutProjection::engineering), systems),
                crewed));
        TextValue science = new TextValue(sensors.headline().text(), sensors.headline().state());
        rows.add(line(Station.SCIENCE, science, crewed));
        rows.add(line(Station.DAMAGE_CONTROL,
                damageControl(crewed.map(BridgeReadoutProjection::damageControl), systems), crewed));
        Crew transporterCrew = crewOf(crewed, Station.TRANSPORTER.role());
        boolean fitted = transporter.map(status -> !status.loads().isEmpty()).orElse(false);
        if (fitted || transporterCrew == Crew.AT_CONTROLS || transporterCrew == Crew.MANNED
                || transporterCrew == Crew.SUSPENDED) {
            rows.add(new Row(Station.TRANSPORTER, transporter(transporter).text(), transporter(transporter).state(),
                    transporterCrew));
        }
        return new CaptainStationReport(rows);
    }

    private record TextValue(ConsoleText text, ConsoleState state) {
    }

    private static final TextValue NO_REPORT = new TextValue(ConsoleText.of(PREFIX + "no_report"),
            ConsoleState.DISABLED);

    private static Row line(Station station, TextValue value, Optional<BridgeReadoutProjection> readout) {
        return new Row(station, value.text(), value.state(), crewOf(readout, station.role()));
    }

    /**
     * Who is at a station, from the roster.
     *
     * @param readout the seat's readout, empty when it has none
     * @param role the station's role
     * @return who is there
     */
    static Crew crewOf(Optional<BridgeReadoutProjection> readout, StationRole role) {
        if (readout.isEmpty()) {
            return Crew.NO_REPORT;
        }
        boolean open = false;
        boolean controls = false;
        boolean suspended = false;
        boolean unnamed = false;
        for (StationSessionProjection seat : readout.get().crew()) {
            if (seat.role().isEmpty()) {
                unnamed = true;
                continue;
            }
            if (!seat.role().get().equals(role)) {
                continue;
            }
            SessionState state = seat.state().orElse(null);
            if (state == SessionState.OPEN) {
                open = true;
                controls |= seat.holdsControl();
            } else if (state == SessionState.SUSPENDED) {
                suspended = true;
            }
        }
        if (controls) {
            return Crew.AT_CONTROLS;
        }
        if (open) {
            return Crew.MANNED;
        }
        if (suspended) {
            return Crew.SUSPENDED;
        }
        return unnamed || readout.get().omittedCrewCount() > 0 ? Crew.NOT_LISTED : Crew.UNMANNED;
    }

    private static TextValue helm(Optional<HelmStationProjection> detail, Optional<ShipSystemsProjection> systems) {
        if (detail.isPresent() && detail.get().present()) {
            HelmStationProjection helm = detail.get();
            Optional<HelmWarningProjection> warning = helm.warning().filter(HelmWarningProjection::shown);
            if (warning.isPresent()) {
                boolean grave = warning.get().band() == HelmWarningProjection.Band.COLLISION;
                return new TextValue(ConsoleText.of(PREFIX + (warning.get().terrain() ? "helm.terrain"
                        : "helm.collision")), grave ? ConsoleState.CRITICAL : ConsoleState.WARNING);
            }
            if (helm.authority().present()) {
                HelmStatus status = helm.authority().status();
                ConsoleText word = ConsoleText.of(PREFIX + "helm.status." + status.name().toLowerCase(Locale.ROOT));
                ConsoleText text = helm.kinematics().map(motion -> ConsoleText.of(PREFIX + "helm.moving",
                        Math.round(motion.linearVelocityMetresPerSecond().length()), word)).orElse(word);
                return new TextValue(text, stateOf(status));
            }
        }
        if (systems.isEmpty()) {
            return NO_REPORT;
        }
        return equipment(systems.get(), SchematicPalette.Family.PROPULSION, "helm.engines", "helm.no_engines");
    }

    /** The console state a Helm's control authority reads in. */
    static ConsoleState stateOf(HelmStatus status) {
        return switch (status) {
            case IDLE, UNDER_CONTROL, ACHIEVED -> ConsoleState.NORMAL;
            case EMERGENCY_STOP, SATURATED -> ConsoleState.WARNING;
            case INFEASIBLE, POWER_STARVED, ALLOCATOR_FAILED -> ConsoleState.CRITICAL;
            case DISCONNECTED, UNLOADED -> ConsoleState.DISABLED;
        };
    }

    /**
     * How many of one system's components are in order: neither destroyed, out of service, degraded nor unfed.
     */
    private static TextValue equipment(ShipSystemsProjection projection, SchematicPalette.Family family,
            String countKey, String noneKey) {
        int fitted = 0;
        int sound = 0;
        boolean lost = false;
        for (SystemsComponentRow row : projection.components()) {
            if (SystemsDisplayPresentation.familyOfType(projection.typeOf(row)) != family) {
                continue;
            }
            fitted++;
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == Condition.NOMINAL) {
                sound++;
            }
            lost |= condition == Condition.DESTROYED;
        }
        boolean capped = projection.omittedComponents() > 0;
        if (fitted == 0) {
            return capped ? NO_REPORT : new TextValue(ConsoleText.of(PREFIX + noneKey), ConsoleState.WARNING);
        }
        ConsoleState state = sound == fitted ? ConsoleState.NORMAL : lost || sound == 0 ? ConsoleState.CRITICAL
                : ConsoleState.WARNING;
        return new TextValue(ConsoleText.of(PREFIX + countKey + (capped ? "_listed" : ""), sound, fitted), state);
    }

    private static TextValue tactical(Optional<TacticalStationProjection> detail,
            Optional<ShipSystemsProjection> systems) {
        int faces = 0;
        int up = 0;
        int collapsed = 0;
        boolean known = false;
        if (detail.isPresent() && detail.get().present()) {
            known = true;
            for (TacticalStationProjection.ShieldRegionRow region : detail.get().regions()) {
                faces++;
                up += region.enabled() && !region.collapsed() && region.chargePermille() > 0 ? 1 : 0;
                collapsed += region.collapsed() ? 1 : 0;
            }
        } else if (systems.isPresent()) {
            known = true;
            for (SystemsShieldFace face : systems.get().shields()) {
                faces++;
                up += face.holding() ? 1 : 0;
                collapsed += face.collapsed() ? 1 : 0;
            }
        }
        if (!known) {
            return NO_REPORT;
        }
        int arms = 0;
        int armed = 0;
        if (systems.isPresent()) {
            for (SystemsComponentRow row : systems.get().components()) {
                if (SystemsDisplayPresentation.isWeapon(systems.get().typeOf(row))) {
                    arms++;
                    armed += SystemsDisplayPresentation.conditionOf(row) == Condition.NOMINAL ? 1 : 0;
                }
            }
        }
        ConsoleState shields = faces == 0 ? ConsoleState.WARNING : collapsed > 0 ? ConsoleState.CRITICAL
                : up < faces ? ConsoleState.WARNING : ConsoleState.NORMAL;
        ConsoleState weapons = arms == 0 || armed == arms ? ConsoleState.NORMAL
                : armed == 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING;
        ConsoleState state = worse(shields, weapons);
        // Weapons are only on the systems feed; a seat without it names the shields alone.
        if (systems.isEmpty()) {
            return new TextValue(ConsoleText.of(PREFIX + "tactical.shields", up, faces), shields);
        }
        // The shield faces are sent whole; the weapons are counted from a component list that may be capped, and
        // then are said to be of the listed ones, and none listed is not proof she is unarmed.
        if (systems.get().omittedComponents() > 0) {
            if (arms == 0) {
                return faces == 0
                        ? new TextValue(ConsoleText.of(PREFIX + "tactical.no_shields_unlisted"), ConsoleState.WARNING)
                        : new TextValue(ConsoleText.of(PREFIX + "tactical.shields_unlisted", up, faces), shields);
            }
            return faces == 0
                    ? new TextValue(ConsoleText.of(PREFIX + "tactical.arms_only_listed", armed, arms), state)
                    : new TextValue(ConsoleText.of(PREFIX + "tactical.both_listed", up, faces, armed, arms), state);
        }
        if (faces == 0) {
            return arms == 0 ? new TextValue(ConsoleText.of(PREFIX + "tactical.nothing"), ConsoleState.WARNING)
                    : new TextValue(ConsoleText.of(PREFIX + "tactical.arms_only", armed, arms), state);
        }
        return arms == 0 ? new TextValue(ConsoleText.of(PREFIX + "tactical.unarmed", up, faces), state)
                : new TextValue(ConsoleText.of(PREFIX + "tactical.both", up, faces, armed, arms), state);
    }

    private static TextValue engineering(Optional<EngineeringStationProjection> detail,
            Optional<ShipSystemsProjection> systems) {
        boolean engineering = detail.isPresent() && detail.get().present();
        if (!engineering && systems.isEmpty()) {
            return NO_REPORT;
        }
        boolean scrammed = false;
        boolean hot = false;
        if (engineering) {
            for (ReactorNodeProjection reactor : detail.get().reactors()) {
                scrammed |= reactor.mode() == ReactorMode.SCRAMMED;
                hot |= reactor.alarmLevel() == ThermalAlarmLevel.CRITICAL;
            }
        }
        if (systems.isPresent()) {
            for (SystemsReactorRow reactor : systems.get().reactors()) {
                scrammed |= reactor.mode() == ReactorMode.SCRAMMED;
                hot |= reactor.alarm() == ThermalAlarmLevel.CRITICAL;
            }
        }
        if (scrammed) {
            return new TextValue(ConsoleText.of(PREFIX + "engineering.scrammed"), ConsoleState.CRITICAL);
        }
        if (hot) {
            return new TextValue(ConsoleText.of(PREFIX + "engineering.hot"), ConsoleState.CRITICAL);
        }
        if (engineering) {
            for (PowerNetworkDetailProjection network : detail.get().networks()) {
                if (network.overloaded()) {
                    return new TextValue(ConsoleText.of(PREFIX + "engineering.overloaded"), ConsoleState.WARNING);
                }
            }
            if (detail.get().queuedTripCount() > 0) {
                return new TextValue(ConsoleText.of(PREFIX + "engineering.trips", detail.get().queuedTripCount()),
                        ConsoleState.WARNING);
            }
        }
        if (systems.isEmpty() || !systems.get().power().available()) {
            return new TextValue(ConsoleText.of(PREFIX + "engineering.unsolved"), ConsoleState.DISABLED);
        }
        int served = SystemsDisplayPresentation.servedPermille(systems.get().power());
        return new TextValue(ConsoleText.of(PREFIX + "engineering.supply", served / 10),
                SystemsDisplayPresentation.supplyState(served));
    }

    private static TextValue damageControl(Optional<DamageControlStationProjection> detail,
            Optional<ShipSystemsProjection> systems) {
        if (detail.isPresent() && detail.get().present()) {
            DamageControlStationProjection dc = detail.get();
            int tasks = dc.tasks().size() + dc.omittedTasks();
            int breaches = dc.breachTotal();
            if (tasks == 0 && breaches == 0) {
                return new TextValue(ConsoleText.of(PREFIX + "damage.clear"), ConsoleState.NORMAL);
            }
            return new TextValue(ConsoleText.of(PREFIX + "damage.tasks", tasks, breaches),
                    breaches > 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING);
        }
        if (systems.isEmpty()) {
            return NO_REPORT;
        }
        ShipSystemsProjection projection = systems.get();
        int open = projection.breaches().size() + projection.omittedBreaches();
        int hit = projection.damagedBlocks() + projection.destroyedBlocks();
        if (open == 0 && hit == 0) {
            return new TextValue(ConsoleText.of(PREFIX + "damage.whole"), ConsoleState.NORMAL);
        }
        return new TextValue(ConsoleText.of(PREFIX + "damage.hull", hit, open),
                open > 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING);
    }

    private static TextValue transporter(Optional<TransporterShipStatus> status) {
        if (status.isEmpty()) {
            return NO_REPORT;
        }
        TransporterShipStatus ship = status.get();
        if (ship.loads().isEmpty()) {
            return new TextValue(ConsoleText.of(PREFIX + "transporter.none"), ConsoleState.DISABLED);
        }
        int online = 0;
        boolean tripped = false;
        for (TransporterShipStatus.Load load : ship.loads()) {
            online += load.state() == TransporterShipStatus.LoadState.ONLINE ? 1 : 0;
            tripped |= load.tripped();
        }
        if (tripped) {
            return new TextValue(ConsoleText.of(PREFIX + "transporter.tripped"), ConsoleState.CRITICAL);
        }
        if (!ship.requests().isEmpty()) {
            return new TextValue(ConsoleText.of(PREFIX + "transporter.requests", ship.requests().size()),
                    ConsoleState.WARNING);
        }
        if (!ship.windows().isEmpty()) {
            return new TextValue(ConsoleText.of(PREFIX + "transporter.windows", ship.windows().size()),
                    ConsoleState.WARNING);
        }
        return new TextValue(ConsoleText.of(PREFIX + "transporter.online", online, ship.loads().size()),
                online == ship.loads().size() ? ConsoleState.NORMAL : ConsoleState.WARNING);
    }

    private static ConsoleState worse(ConsoleState a, ConsoleState b) {
        return rank(a) >= rank(b) ? a : b;
    }

    private static int rank(ConsoleState state) {
        return switch (state) {
            case CRITICAL -> 3;
            case WARNING -> 2;
            case NORMAL -> 1;
            default -> 0;
        };
    }
}

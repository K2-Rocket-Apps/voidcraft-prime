package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What a Transporter Operations console shows its seat (ADR-0152 Amendment 3), and its wire form on
 * {@code voidcraft:transporter_view}. Built by the server from its own state; the client draws it and decides nothing.
 * It names the installation's pads by cell, which the seat is entitled to: they are on the ship it sits aboard.
 *
 * @param bound whether a core is within binding reach of the console; nothing else is meaningful when not
 * @param core the installation's core key
 * @param grade the core's class
 * @param online whether the installation is IDLE (served and intact)
 * @param standby whether it stands by
 * @param stage the operation's stage, empty while nothing is chosen
 * @param sequenceTick ticks since ENERGIZE, or -1
 * @param capacitorPermille the capacitor's fill against what the chosen transport needs
 * @param heatPermille the core's heat against its capacity
 * @param alarm the heat's alarm level
 * @param cooldownTicks ticks until it may energize again
 * @param selfCountdownTicks ticks until a self-energize fires, or -1
 * @param lockPermille the lock's quality, 0 to 1000
 * @param source the chosen source pad's index in {@code pads}, or -1
 * @param destination the chosen destination pad's index in {@code pads}, or -1
 * @param pads the installation's pads, in key order
 * @param lastFault what was last refused, or cancelled an operation
 * @param transports passengers moved since boot
 * @param target the other ship chosen as the destination, 0 when it is this ship (then {@code destination} names the
 *     pad)
 * @param targetPad the chosen pad's index among the target ship's pads, or -1
 * @param targetPads how many pads the target ship has
 * @param distanceMetres the beam's length, whole metres
 * @param hologramShip the ship the console's hologram draws, by its client-facing id, 0 when none (Amendment 6)
 * @param rooms the room labels the markers name, at most {@link #MAX_ROOMS} (Amendment 7)
 * @param markers the landing markers on the hologram's ship, at most {@link #MAX_MARKERS} (Amendment 7)
 * @param selectedMarker the chosen marker's id, or -1
 * @param scan the installation's transporter scan of another ship (ADR-0155 D2), {@link Scan#NONE} when none
 * @param tracks the life signs that scan tracks, at most {@link #MAX_TRACKS}, each quantized and only in disclosed
 *     rooms
 * @param crew the ship's paired crew, the CREW SIGNALS tab, at most {@link #MAX_CREW} (plan section 9.4)
 * @param involuntary whether involuntary transport may be used and the brig's state (ADR-0156 D4)
 * @param inhibitors the ship's transport inhibitors, at most {@link #MAX_INHIBITORS} (plan section 5.8)
 * @param vacuumAcknowledged whether the operator acknowledged the hazard of a landing in vacuum (plan section 7.2)
 * @param path the shield faces the chosen beam crosses and whether each is open, the server's verdict for the
 *     hologram's shield-path line (plan section 6.5)
 * @param attitude a hostile target's rotation in world space, disclosed only at DEEP while this installation's lock on
 *     her is held (ADR-0154 D3, decision D-04), so her appearance shell is drawn the way she lies
 * @param deployment whether open space beside the ship is the chosen destination and what the SPACE key offers
 *     (plan section 8, mode 6; ADR-0152 Amendment 21)
 * @param stations the stations and derelicts within reach and the chosen one's landing sites, the STATIONS tab (plan
 *     section 8, mode 5; ADR-0152 Amendment 22)
 * @param beacons the transport beacons offered within reach, the BEACONS tab (plan section 5.9; Amendment 23)
 * @param ships the ships offered as destinations, her own first and then what her crew's sensors hold, the SHIPS
 *     tab (plan section 7.1, step 1; Amendment 24)
 */
public record TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
        Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
        ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
        int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
        int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
        List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
        Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path,
        Optional<Attitude> attitude, Deployment deployment, Stations stations, List<BeaconRow> beacons,
        List<ShipRow> ships) {

    /**
     * The wire version: 2 adds the hologram's ship, rooms and markers; 3 the scan, tracks, crew and brig; 4 the
     * inhibitors; 5 the vacuum acknowledgement; 6 the shield path; 7 the target's attitude; 8 the space deployment;
     * 9 the stations; 10 the beacons; 11 the ships.
     */
    public static final int VERSION = 11;

    /** The most ships a view lists, her own included. */
    public static final int MAX_SHIPS = 8;

    /** What a listed ship is to the console's own. */
    public enum Relation {
        /** The console's own ship. */
        OWN,
        /** A ship her side may beam to as a friend. */
        FRIENDLY,
        /** A hostile ship: boarding, under the server's rules. */
        HOSTILE
    }

    /**
     * A ship the console offers (Amendment 24): never her key, only what her crew's sensors hold of her.
     *
     * @param bearingDegrees her bearing from the console's ship, clockwise from north, 0 to 359 (the middle of the
     *     disclosed sector when only a sector is), or -1 when none is disclosed
     * @param bearingSpanDegrees the disclosed sector's width, 0 when her position is disclosed
     * @param distanceMetres how far the crew believe she is, whole metres, or -1 when her position is not disclosed
     * @param rangeBand the disclosed range band, nearest 0, or -1 when none is
     * @param rangeBands how many bands the range scale has, 0 when none is disclosed
     * @param relation what she is to the console's ship
     * @param chosen whether she is the chosen destination ship
     * @param unavailable why she cannot be chosen now, empty when she can
     */
    public record ShipRow(int bearingDegrees, int bearingSpanDegrees, int distanceMetres, int rangeBand,
            int rangeBands, Relation relation, boolean chosen, Optional<TransportFaultCode> unavailable) {

        public ShipRow {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(unavailable, "unavailable");
            if (bearingDegrees < -1 || bearingDegrees > 359 || bearingSpanDegrees < 0 || bearingSpanDegrees > 360
                    || distanceMetres < -1 || rangeBands < 0 || rangeBands > 255 || rangeBand < -1
                    || rangeBand >= Math.max(1, rangeBands)) {
                throw new IllegalArgumentException("a ship row out of range: bearing " + bearingDegrees + " over "
                        + bearingSpanDegrees + ", " + distanceMetres + " m, band " + rangeBand + " of "
                        + rangeBands);
            }
        }
    }

    /** The most beacons a view lists. */
    public static final int MAX_BEACONS = 5;

    /**
     * A transport beacon within reach (plan section 5.9).
     *
     * @param label what the row is called: the ship it stands on, or WORLD, at most {@link #MAX_ROOM_CHARS} characters
     * @param distanceMetres how far, whole metres
     * @param state how it looks and whether it may be used
     * @param cellPermille its cell, 0 to 1000
     * @param chosen whether it is the chosen destination
     * @param occupied how many people stand on it, for an extraction
     */
    public record BeaconRow(String label, int distanceMetres, BeaconState state, int cellPermille, boolean chosen,
            int occupied) {

        public BeaconRow {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(state, "state");
            if (label.length() > MAX_ROOM_CHARS) {
                throw new IllegalArgumentException("a beacon's label is at most " + MAX_ROOM_CHARS + " characters");
            }
        }
    }

    /** The most stations a view lists. */
    public static final int MAX_STATIONS = 8;
    /** The most landing sites of the chosen station a view lists. */
    public static final int MAX_STATION_SITES = 32;

    /**
     * A station or derelict within the installation's reach (ADR-0152 Amendment 22).
     *
     * @param name what it is called, at most {@link #MAX_ROOM_CHARS} characters
     * @param distanceMetres how far its centre is, whole metres
     * @param ready whether it is built and resident, so its sites can be landed on
     * @param chosen whether it is the chosen destination
     */
    public record StationRow(String name, int distanceMetres, boolean ready, boolean chosen) {

        public StationRow {
            Objects.requireNonNull(name, "name");
            if (name.length() > MAX_ROOM_CHARS) {
                throw new IllegalArgumentException("a station's name is at most " + MAX_ROOM_CHARS + " characters");
            }
        }
    }

    /**
     * One landing site of the chosen station.
     *
     * @param id its id in the station's catalog
     * @param dx its floor's offset from the station's centre, whole metres
     * @param dy the same
     * @param dz the same
     * @param colour how it is offered
     * @param reasons why, {@link LandingMarkerReason#bits}
     */
    public record StationSite(int id, int dx, int dy, int dz, LandingMarkerColour colour, int reasons) {

        public StationSite {
            Objects.requireNonNull(colour, "colour");
        }
    }

    /**
     * The STATIONS tab.
     *
     * @param rows the stations within reach, nearest first
     * @param sites the chosen station's sites, empty while it is not built or none is chosen
     * @param selectedSite the chosen site's id, or -1
     */
    public record Stations(List<StationRow> rows, List<StationSite> sites, int selectedSite) {

        /** Nothing within reach. */
        public static final Stations NONE = new Stations(List.of(), List.of(), -1);

        public Stations {
            rows = List.copyOf(rows);
            sites = List.copyOf(sites);
            if (rows.size() > MAX_STATIONS || sites.size() > MAX_STATION_SITES) {
                throw new IllegalArgumentException("a view carries at most " + MAX_STATIONS + " stations and "
                        + MAX_STATION_SITES + " sites");
            }
        }
    }

    /**
     * A view with no beacons: the version 9 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     * @param path the shield path
     * @param attitude the target's attitude
     * @param deployment the space deployment
     * @param stations the stations
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path,
            Optional<Attitude> attitude, Deployment deployment, Stations stations) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, path, attitude, deployment, stations,
                List.of());
    }

    /**
     * A view with no stations: the version 8 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     * @param path the shield path
     * @param attitude the target's attitude
     * @param deployment the space deployment
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path,
            Optional<Attitude> attitude, Deployment deployment) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, path, attitude, deployment,
                Stations.NONE);
    }

    /**
     * What the SPACE key would do now (plan section 8, mode 6): put the passengers on the pads into open space beside
     * the ship, offered only while every one of them wears a sealed suit and helmet.
     */
    public enum DeploymentOffer {
        /** Every passenger is suited and there is open space beside her: the key is lit. */
        OFFERED,
        /** A passenger on the pads wears no sealed suit and helmet: the key is amber, SUIT REQUIRED. */
        SUIT_REQUIRED,
        /** Nobody stands on the pads. */
        NO_PASSENGER,
        /** No place 4 to 12 m outside her hull is clear. */
        NO_SLOT,
        /** She is not in space, where open space would be a fall. */
        NOT_IN_SPACE
    }

    /**
     * The space deployment (ADR-0152 Amendment 21).
     *
     * @param chosen whether open space is the installation's chosen destination
     * @param offer what the SPACE key offers
     */
    public record Deployment(boolean chosen, DeploymentOffer offer) {

        /** Nothing chosen, nobody on the pads. */
        public static final Deployment NONE = new Deployment(false, DeploymentOffer.NO_PASSENGER);

        public Deployment {
            Objects.requireNonNull(offer, "offer");
        }
    }

    /**
     * A view with no space deployment: the version 7 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     * @param path the shield path
     * @param attitude the target's attitude
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path,
            Optional<Attitude> attitude) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, path, attitude, Deployment.NONE,
                Stations.NONE);
    }

    /**
     * A ship's rotation in world space, a unit quaternion.
     *
     * @param x its x
     * @param y its y
     * @param z its z
     * @param w its w
     */
    public record Attitude(float x, float y, float z, float w) {

        public Attitude {
            double norm = Math.sqrt((double) x * x + (double) y * y + (double) z * z + (double) w * w);
            if (!(Math.abs(norm - 1.0) < 1e-3)) {
                throw new IllegalArgumentException("an attitude is a unit quaternion, its norm was " + norm);
            }
        }
    }

    /**
     * A view with no attitude: the version 6 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     * @param path the shield path
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, path, Optional.empty());
    }

    /**
     * The shield faces a chosen beam crosses (plan section 6.5): the source's exit and the destination's entry, each a
     * {@code ShieldRegion} ordinal or -1 for none, and whether it is open now.
     *
     * @param exit the source's face, or -1
     * @param exitOpen whether the beam may leave through it
     * @param entry the destination's face, or -1
     * @param entryOpen whether the beam may arrive through it
     * @param onTarget whether the hologram draws the destination ship, so the line runs from her entry face to the
     *     chosen marker; otherwise it runs from the source pad to her own exit face
     */
    public record ShieldPath(int exit, boolean exitOpen, int entry, boolean entryOpen, boolean onTarget) {

        /** Nothing crossed: a beam within one ship, or nothing chosen. */
        public static final ShieldPath NONE = new ShieldPath(-1, true, -1, true, false);

        public ShieldPath {
            if (exit < -1 || exit > 5 || entry < -1 || entry > 5) {
                throw new IllegalArgumentException("a shield face is a region ordinal or -1: " + exit + ", " + entry);
            }
        }

        /** @return whether the beam crosses any face */
        public boolean crosses() {
            return exit >= 0 || entry >= 0;
        }
    }

    /**
     * A view with no shield path: the version 5 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, ShieldPath.NONE, Optional.empty());
    }

    /** The most inhibitor rows a view carries. */
    public static final int MAX_INHIBITORS = 8;

    /** The most life-sign tracks a view carries (the disclosure matrix's cap for {@code PERSONNEL_TRACKS}). */
    public static final int MAX_TRACKS = 16;

    /** The most crew rows a view carries. */
    public static final int MAX_CREW = 8;

    /** The most characters of a name (a Minecraft name is at most 16). */
    public static final int MAX_NAME_CHARS = 16;

    /** The most room labels a view carries. */
    public static final int MAX_ROOMS = 16;

    /** The most characters of a room label. */
    public static final int MAX_ROOM_CHARS = 32;

    /** The most markers a view carries (plan section 7.3: 64 on screen). */
    public static final int MAX_MARKERS = 64;

    /** The most pads a view carries. */
    public static final int MAX_PADS = 16;

    /** The most bytes a view's wire form may take. */
    public static final int MAX_BYTES = 6_144;

    /** A console with no core in reach. */
    public static final TransporterConsoleView UNBOUND = new TransporterConsoleView(false, 0, ComponentGrade.STANDARD,
            false, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, List.of(),
            Optional.empty(), 0, 0, -1, 0, 0, 0, List.of(), List.of(), -1, Scan.NONE, List.of(), List.of(),
            Involuntary.NONE, List.of());

    /**
     * A view with no scan, tracks, crew or brig: the version 2 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the other ship
     * @param targetPad its pad
     * @param targetPads its pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms room labels
     * @param markers markers
     * @param selectedMarker the chosen marker
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker,
                Scan.NONE, List.of(), List.of(), Involuntary.NONE, List.of());
    }

    /**
     * A view with no inhibitor rows: the version 3 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the other ship
     * @param targetPad its pad
     * @param targetPads its pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms room labels
     * @param markers markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, List.of(), false);
    }

    /**
     * A view with no vacuum acknowledgement.
     *
     * @param bound whether bound
     * @param core the core
     * @param grade its class
     * @param online whether online
     * @param standby whether standing by
     * @param stage the stage
     * @param sequenceTick the sequence tick
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports the transports
     * @param target the target ship
     * @param targetPad the target pad
     * @param targetPads the target's pads
     * @param distanceMetres the distance
     * @param hologramShip the hologram's ship
     * @param rooms room labels
     * @param markers markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, false);
    }

    /**
     * A view with no ships: the version 10 fields only.
     *
     * @param bound whether a core is in reach
     * @param core the core
     * @param grade its class
     * @param online whether IDLE
     * @param standby whether it stands by
     * @param stage the stage
     * @param sequenceTick ticks since ENERGIZE
     * @param capacitorPermille the capacitor
     * @param heatPermille the heat
     * @param alarm the alarm
     * @param cooldownTicks the cooldown
     * @param selfCountdownTicks the self-energize countdown
     * @param lockPermille the lock
     * @param source the source pad
     * @param destination the destination pad
     * @param pads the pads
     * @param lastFault the last fault
     * @param transports passengers moved
     * @param target the target ship
     * @param targetPad the target's pad
     * @param targetPads the target's pad count
     * @param distanceMetres the beam's length
     * @param hologramShip the hologram's ship
     * @param rooms the room labels
     * @param markers the markers
     * @param selectedMarker the chosen marker
     * @param scan the scan
     * @param tracks the tracks
     * @param crew the crew
     * @param involuntary the involuntary block
     * @param inhibitors the inhibitors
     * @param vacuumAcknowledged the vacuum acknowledgement
     * @param path the shield path
     * @param attitude the target's attitude
     * @param deployment the space deployment
     * @param stations the stations
     * @param beacons the beacons
     */
    public TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
            Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
            ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
            int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
            int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
            List<Marker> markers, int selectedMarker, Scan scan, List<Track> tracks, List<CrewSignal> crew,
            Involuntary involuntary, List<InhibitorRow> inhibitors, boolean vacuumAcknowledged, ShieldPath path,
            Optional<Attitude> attitude, Deployment deployment, Stations stations, List<BeaconRow> beacons) {
        this(bound, core, grade, online, standby, stage, sequenceTick, capacitorPermille, heatPermille, alarm,
                cooldownTicks, selfCountdownTicks, lockPermille, source, destination, pads, lastFault, transports,
                target, targetPad, targetPads, distanceMetres, hologramShip, rooms, markers, selectedMarker, scan,
                tracks, crew, involuntary, inhibitors, vacuumAcknowledged, path, attitude, deployment, stations,
                beacons, List.of());
    }

    public TransporterConsoleView {
        Objects.requireNonNull(deployment, "deployment");
        ships = List.copyOf(ships);
        if (ships.size() > MAX_SHIPS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_SHIPS + " ships");
        }
        beacons = List.copyOf(beacons);
        if (beacons.size() > MAX_BEACONS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_BEACONS + " beacons");
        }
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(attitude, "attitude");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(alarm, "alarm");
        pads = List.copyOf(pads);
        Objects.requireNonNull(lastFault, "lastFault");
        if (pads.size() > MAX_PADS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_PADS + " pads, got " + pads.size());
        }
        if (source < -1 || source >= pads.size() || destination < -1 || destination >= pads.size()) {
            throw new IllegalArgumentException("pad indices out of range: " + source + ", " + destination);
        }
        rooms = List.copyOf(rooms);
        markers = List.copyOf(markers);
        if (rooms.size() > MAX_ROOMS || markers.size() > MAX_MARKERS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_ROOMS + " rooms and " + MAX_MARKERS
                    + " markers");
        }
        for (String room : rooms) {
            if (room.length() > MAX_ROOM_CHARS) {
                throw new IllegalArgumentException("a room label is at most " + MAX_ROOM_CHARS + " characters");
            }
        }
        for (Marker marker : markers) {
            if (marker.room() < -1 || marker.room() >= rooms.size()) {
                throw new IllegalArgumentException("a marker names room " + marker.room() + " of " + rooms.size());
            }
        }
        Objects.requireNonNull(scan, "scan");
        Objects.requireNonNull(involuntary, "involuntary");
        tracks = List.copyOf(tracks);
        crew = List.copyOf(crew);
        Objects.requireNonNull(inhibitors, "inhibitors");
        inhibitors = List.copyOf(inhibitors);
        if (inhibitors.size() > MAX_INHIBITORS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_INHIBITORS + " inhibitors, got "
                    + inhibitors.size());
        }
        if (tracks.size() > MAX_TRACKS || crew.size() > MAX_CREW) {
            throw new IllegalArgumentException("a view carries at most " + MAX_TRACKS + " tracks and " + MAX_CREW
                    + " crew rows");
        }
    }

    /**
     * A transporter scan of another ship (ADR-0155 D2): which ship, and how long the scan has been held.
     *
     * @param ship the scanned ship's key, 0 for none
     * @param heldTicks how long the scan has been held
     * @param tracking whether it is held long enough to track (3 s) and not jammed
     * @param jammed whether the observer's sensors are jammed too hard to track
     * @param shielded whether a raised shield region on the scan's path keeps it to counts
     */
    public record Scan(long ship, int heldTicks, boolean tracking, boolean jammed, boolean shielded) {

        /** No scan. */
        public static final Scan NONE = new Scan(0, 0, false, false, false);

        public Scan {
            if (ship < 0 || heldTicks < 0) {
                throw new IllegalArgumentException("a scan's ship and time are not negative");
            }
        }
    }

    /**
     * One life sign a scan tracks (ADR-0155 D2 and D5): where it was last measured, on a 2-block grid of a disclosed
     * room, in the scanned ship's model space.
     *
     * @param label its stable number, LIFE SIGN n
     * @param name its name when the rules let the observer know it (one's own side, an ally, a paired communicator),
     *     else empty
     * @param x the measured cell's centre
     * @param y the measured cell's floor
     * @param z the measured cell's centre
     * @param ageTicks ticks since it was measured
     * @param lost whether it is no longer tracked: frozen where it was last measured
     * @param scrambler whether it carries an active scrambler (plan section 5.11)
     * @param patternPermille the quality of a pattern lock on it, 0 to 1000, or -1 for none
     * @param patternHeld whether that lock is held long enough to be a level-4 lock (2 s)
     */
    public record Track(int label, String name, float x, float y, float z, int ageTicks, boolean lost,
            boolean scrambler, int patternPermille, boolean patternHeld) {

        public Track {
            Objects.requireNonNull(name, "name");
            if (label <= 0 || name.length() > MAX_NAME_CHARS || ageTicks < 0 || patternPermille < -1
                    || patternPermille > 1000) {
                throw new IllegalArgumentException("a track's label is positive, its name at most " + MAX_NAME_CHARS
                        + " characters, its age not negative and its lock -1 to 1000");
            }
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                throw new IllegalArgumentException("a track's place must be finite");
            }
        }
    }

    /**
     * One paired crew member, as the CREW SIGNALS tab lists them (plan section 9.4).
     *
     * @param communicator their communicator's id
     * @param name their name
     * @param online whether they are on the server
     * @param rangeMetres how far they are from the ship, whole metres, -1 when not in her dimension
     * @param standingConsent whether they let the crew beam them up without a prompt
     * @param emergencyConsent whether they allow an emergency extraction
     * @param emergency whether an emergency condition holds for them now
     * @param verdict why a beam-up would be refused now, empty when it would be tried
     */
    public record CrewSignal(long communicator, String name, boolean online, int rangeMetres, boolean standingConsent,
            boolean emergencyConsent, boolean emergency, Optional<TransportFaultCode> verdict) {

        public CrewSignal {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(verdict, "verdict");
            if (communicator <= 0 || name.length() > MAX_NAME_CHARS || rangeMetres < -1) {
                throw new IllegalArgumentException("a crew row names a positive communicator and a name of at most "
                        + MAX_NAME_CHARS + " characters");
            }
        }
    }

    /**
     * Involuntary transport and the brig (ADR-0156 D4, plan sections 5.12 and 11.4).
     *
     * @param allowed whether the server's rules allow involuntary transport now
     * @param authorizedTicks ticks left on the Captain's authorization, 0 when none
     * @param brigs how many brig receivers the installation has in service
     * @param brigsFree how many of them are free
     * @param holdingTicks ticks left on the longest detention, 0 when nobody is held
     * @param immuneTicks ticks left on the chosen track's immunity, 0 when none
     */
    public record Involuntary(boolean allowed, int authorizedTicks, int brigs, int brigsFree, int holdingTicks,
            int immuneTicks) {

        /** Off, and no brig. */
        public static final Involuntary NONE = new Involuntary(false, 0, 0, 0, 0, 0);

        public Involuntary {
            if (authorizedTicks < 0 || brigs < 0 || brigsFree < 0 || brigsFree > brigs || holdingTicks < 0
                    || immuneTicks < 0) {
                throw new IllegalArgumentException("involuntary counts are not negative, and no more brigs free than "
                        + "there are");
            }
        }
    }

    /**
     * One of the ship's transport inhibitors (plan section 5.8).
     *
     * @param key its component key, which the console sends back to set its mode
     * @param grade its class
     * @param mode its mode
     * @param working whether it is on and served now
     * @param rooms how many rooms it protects
     */
    public record InhibitorRow(long key, ComponentGrade grade, InhibitorMode mode, boolean working, int rooms) {

        public InhibitorRow {
            Objects.requireNonNull(grade, "grade");
            Objects.requireNonNull(mode, "mode");
            if (key <= 0 || rooms < 0) {
                throw new IllegalArgumentException("an inhibitor's key is positive and its rooms not negative");
            }
        }
    }

    /**
     * One landing marker, where the hologram's ship holds it (plan section 7.2). The client sends back only its id.
     *
     * @param id the marker's id, as the server knows it
     * @param room its room label's index, or -1
     * @param x its slot's centre, in the hologram ship's model space
     * @param y the slot's floor
     * @param z its slot's centre
     * @param colour its state
     * @param reasons why it is not GREEN, as {@link LandingMarkerReason#bits}
     */
    public record Marker(int id, int room, float x, float y, float z, LandingMarkerColour colour, int reasons) {

        public Marker {
            Objects.requireNonNull(colour, "colour");
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                throw new IllegalArgumentException("a marker's place must be finite");
            }
        }
    }

    /**
     * One pad as the console lists it.
     *
     * @param key its component key
     * @param x its cell
     * @param y its cell
     * @param z its cell
     * @param inService whether it may be used
     * @param occupants how many players stand on it
     * @param emitter whether an emitter hangs over it
     */
    public record Pad(long key, int x, int y, int z, boolean inService, int occupants, boolean emitter) {
    }

    /**
     * @return the view's bytes
     */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeBoolean(bound);
            out.writeLong(core);
            out.writeByte(grade.ordinal());
            out.writeBoolean(online);
            out.writeBoolean(standby);
            out.writeByte(stage.map(Enum::ordinal).orElse(-1));
            out.writeInt(sequenceTick);
            out.writeShort(capacitorPermille);
            out.writeShort(heatPermille);
            out.writeByte(alarm.ordinal());
            out.writeInt(cooldownTicks);
            out.writeInt(selfCountdownTicks);
            out.writeShort(lockPermille);
            out.writeByte(source);
            out.writeByte(destination);
            out.writeByte(pads.size());
            for (Pad pad : pads) {
                out.writeLong(pad.key());
                out.writeInt(pad.x());
                out.writeInt(pad.y());
                out.writeInt(pad.z());
                out.writeBoolean(pad.inService());
                out.writeByte(Math.min(127, pad.occupants()));
                out.writeBoolean(pad.emitter());
            }
            out.writeShort(lastFault.map(Enum::ordinal).orElse(-1));
            out.writeLong(transports);
            out.writeLong(target);
            out.writeShort(targetPad);
            out.writeShort(targetPads);
            out.writeInt(distanceMetres);
            out.writeLong(hologramShip);
            out.writeByte(rooms.size());
            for (String room : rooms) {
                out.writeUTF(room);
            }
            out.writeByte(markers.size());
            for (Marker marker : markers) {
                out.writeInt(marker.id());
                out.writeByte(marker.room());
                out.writeFloat(marker.x());
                out.writeFloat(marker.y());
                out.writeFloat(marker.z());
                out.writeByte(marker.colour().ordinal());
                out.writeInt(marker.reasons());
            }
            out.writeInt(selectedMarker);
            out.writeLong(scan.ship());
            out.writeInt(scan.heldTicks());
            out.writeBoolean(scan.tracking());
            out.writeBoolean(scan.jammed());
            out.writeBoolean(scan.shielded());
            out.writeByte(tracks.size());
            for (Track track : tracks) {
                out.writeShort(track.label());
                out.writeUTF(track.name());
                out.writeFloat(track.x());
                out.writeFloat(track.y());
                out.writeFloat(track.z());
                out.writeShort(Math.min(Short.MAX_VALUE, track.ageTicks()));
                out.writeBoolean(track.lost());
                out.writeBoolean(track.scrambler());
                out.writeShort(track.patternPermille());
                out.writeBoolean(track.patternHeld());
            }
            out.writeByte(crew.size());
            for (CrewSignal row : crew) {
                out.writeLong(row.communicator());
                out.writeUTF(row.name());
                out.writeBoolean(row.online());
                out.writeInt(row.rangeMetres());
                out.writeBoolean(row.standingConsent());
                out.writeBoolean(row.emergencyConsent());
                out.writeBoolean(row.emergency());
                out.writeShort(row.verdict().map(Enum::ordinal).orElse(-1));
            }
            out.writeBoolean(involuntary.allowed());
            out.writeInt(involuntary.authorizedTicks());
            out.writeByte(Math.min(127, involuntary.brigs()));
            out.writeByte(Math.min(127, involuntary.brigsFree()));
            out.writeInt(involuntary.holdingTicks());
            out.writeInt(involuntary.immuneTicks());
            out.writeByte(inhibitors.size());
            for (InhibitorRow row : inhibitors) {
                out.writeLong(row.key());
                out.writeByte(row.grade().ordinal());
                out.writeByte(row.mode().ordinal());
                out.writeBoolean(row.working());
                out.writeShort(Math.min(Short.MAX_VALUE, row.rooms()));
            }
            out.writeBoolean(vacuumAcknowledged);
            out.writeByte(path.exit());
            out.writeBoolean(path.exitOpen());
            out.writeByte(path.entry());
            out.writeBoolean(path.entryOpen());
            out.writeBoolean(path.onTarget());
            out.writeBoolean(attitude.isPresent());
            if (attitude.isPresent()) {
                out.writeFloat(attitude.get().x());
                out.writeFloat(attitude.get().y());
                out.writeFloat(attitude.get().z());
                out.writeFloat(attitude.get().w());
            }
            out.writeBoolean(deployment.chosen());
            out.writeByte(deployment.offer().ordinal());
            out.writeByte(stations.rows().size());
            for (StationRow row : stations.rows()) {
                out.writeUTF(row.name());
                out.writeInt(row.distanceMetres());
                out.writeBoolean(row.ready());
                out.writeBoolean(row.chosen());
            }
            out.writeByte(stations.sites().size());
            for (StationSite site : stations.sites()) {
                out.writeByte(site.id());
                out.writeShort(site.dx());
                out.writeShort(site.dy());
                out.writeShort(site.dz());
                out.writeByte(site.colour().ordinal());
                out.writeShort(site.reasons());
            }
            out.writeByte(stations.selectedSite());
            out.writeByte(beacons.size());
            for (BeaconRow row : beacons) {
                out.writeUTF(row.label());
                out.writeInt(row.distanceMetres());
                out.writeByte(row.state().ordinal());
                out.writeShort(row.cellPermille());
                out.writeBoolean(row.chosen());
                out.writeByte(row.occupied());
            }
            out.writeByte(ships.size());
            for (ShipRow row : ships) {
                out.writeShort(row.bearingDegrees());
                out.writeShort(row.bearingSpanDegrees());
                out.writeInt(row.distanceMetres());
                out.writeByte(row.rangeBand() + 1);
                out.writeByte(row.rangeBands());
                out.writeByte(row.relation().ordinal());
                out.writeBoolean(row.chosen());
                out.writeByte(row.unavailable().map(fault -> fault.ordinal() + 1).orElse(0));
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a view's bytes, from the server
     * @return the view
     * @throws IllegalArgumentException when the bytes are not a view this version reads
     */
    public static TransporterConsoleView decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a transporter view is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unknown transporter view version " + version);
            }
            boolean bound = in.readBoolean();
            long core = in.readLong();
            ComponentGrade grade = pick(ComponentGrade.values(), in.readByte());
            boolean online = in.readBoolean();
            boolean standby = in.readBoolean();
            int stageOrdinal = in.readByte();
            Optional<TransportStage> stage = stageOrdinal < 0 ? Optional.empty()
                    : Optional.of(pick(TransportStage.values(), stageOrdinal));
            int sequenceTick = in.readInt();
            int capacitor = in.readShort();
            int heat = in.readShort();
            ThermalAlarmLevel alarm = pick(ThermalAlarmLevel.values(), in.readByte());
            int cooldown = in.readInt();
            int countdown = in.readInt();
            int lock = in.readShort();
            int source = in.readByte();
            int destination = in.readByte();
            int count = in.readByte();
            if (count < 0 || count > MAX_PADS) {
                throw new IllegalArgumentException("pad count out of range: " + count);
            }
            List<Pad> pads = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                pads.add(new Pad(in.readLong(), in.readInt(), in.readInt(), in.readInt(), in.readBoolean(),
                        in.readByte(), in.readBoolean()));
            }
            int faultOrdinal = in.readShort();
            Optional<TransportFaultCode> fault = faultOrdinal < 0 ? Optional.empty()
                    : Optional.of(pick(TransportFaultCode.values(), faultOrdinal));
            long transports = in.readLong();
            long target = in.readLong();
            int targetPad = in.readShort();
            int targetPads = in.readShort();
            int distance = in.readInt();
            long hologramShip = in.readLong();
            int roomCount = in.readByte();
            if (roomCount < 0 || roomCount > MAX_ROOMS) {
                throw new IllegalArgumentException("room count out of range: " + roomCount);
            }
            List<String> rooms = new ArrayList<>();
            for (int i = 0; i < roomCount; i++) {
                rooms.add(in.readUTF());
            }
            int markerCount = in.readByte();
            if (markerCount < 0 || markerCount > MAX_MARKERS) {
                throw new IllegalArgumentException("marker count out of range: " + markerCount);
            }
            List<Marker> markers = new ArrayList<>();
            for (int i = 0; i < markerCount; i++) {
                markers.add(new Marker(in.readInt(), in.readByte(), in.readFloat(), in.readFloat(), in.readFloat(),
                        pick(LandingMarkerColour.values(), in.readByte()), in.readInt()));
            }
            int selectedMarker = in.readInt();
            Scan scan = new Scan(in.readLong(), in.readInt(), in.readBoolean(), in.readBoolean(), in.readBoolean());
            int trackCount = in.readByte();
            if (trackCount < 0 || trackCount > MAX_TRACKS) {
                throw new IllegalArgumentException("track count out of range: " + trackCount);
            }
            List<Track> tracks = new ArrayList<>();
            for (int i = 0; i < trackCount; i++) {
                tracks.add(new Track(in.readShort(), in.readUTF(), in.readFloat(), in.readFloat(), in.readFloat(),
                        in.readShort(), in.readBoolean(), in.readBoolean(), in.readShort(), in.readBoolean()));
            }
            int crewCount = in.readByte();
            if (crewCount < 0 || crewCount > MAX_CREW) {
                throw new IllegalArgumentException("crew count out of range: " + crewCount);
            }
            List<CrewSignal> crew = new ArrayList<>();
            for (int i = 0; i < crewCount; i++) {
                long communicator = in.readLong();
                String name = in.readUTF();
                boolean present = in.readBoolean();
                int range = in.readInt();
                boolean standing = in.readBoolean();
                boolean emergencyConsent = in.readBoolean();
                boolean emergency = in.readBoolean();
                int verdictOrdinal = in.readShort();
                crew.add(new CrewSignal(communicator, name, present, range, standing, emergencyConsent, emergency,
                        verdictOrdinal < 0 ? Optional.empty()
                                : Optional.of(pick(TransportFaultCode.values(), verdictOrdinal))));
            }
            Involuntary involuntary = new Involuntary(in.readBoolean(), in.readInt(), in.readByte(), in.readByte(),
                    in.readInt(), in.readInt());
            int inhibitorCount = in.readByte();
            if (inhibitorCount < 0 || inhibitorCount > MAX_INHIBITORS) {
                throw new IllegalArgumentException("inhibitor count out of range: " + inhibitorCount);
            }
            List<InhibitorRow> inhibitors = new ArrayList<>();
            for (int i = 0; i < inhibitorCount; i++) {
                inhibitors.add(new InhibitorRow(in.readLong(), pick(ComponentGrade.values(), in.readByte()),
                        pick(InhibitorMode.values(), in.readByte()), in.readBoolean(), in.readShort()));
            }
            boolean vacuumAcknowledged = in.readBoolean();
            ShieldPath path = new ShieldPath(in.readByte(), in.readBoolean(), in.readByte(), in.readBoolean(),
                    in.readBoolean());
            Optional<Attitude> attitude = in.readBoolean()
                    ? Optional.of(new Attitude(in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat()))
                    : Optional.empty();
            boolean deploymentChosen = in.readBoolean();
            int offer = in.readUnsignedByte();
            if (offer >= DeploymentOffer.values().length) {
                throw new IllegalArgumentException("unknown deployment offer " + offer);
            }
            Deployment deployment = new Deployment(deploymentChosen, DeploymentOffer.values()[offer]);
            int stationCount = in.readUnsignedByte();
            if (stationCount > MAX_STATIONS) {
                throw new IllegalArgumentException("too many stations: " + stationCount);
            }
            List<StationRow> stationRows = new ArrayList<>(stationCount);
            for (int i = 0; i < stationCount; i++) {
                stationRows.add(new StationRow(in.readUTF(), in.readInt(), in.readBoolean(), in.readBoolean()));
            }
            int siteCount = in.readUnsignedByte();
            if (siteCount > MAX_STATION_SITES) {
                throw new IllegalArgumentException("too many station sites: " + siteCount);
            }
            List<StationSite> stationSites = new ArrayList<>(siteCount);
            for (int i = 0; i < siteCount; i++) {
                stationSites.add(new StationSite(in.readUnsignedByte(), in.readShort(), in.readShort(), in.readShort(),
                        pick(LandingMarkerColour.values(), in.readUnsignedByte()), in.readUnsignedShort()));
            }
            Stations stations = new Stations(stationRows, stationSites, in.readByte());
            int beaconCount = in.readUnsignedByte();
            if (beaconCount > MAX_BEACONS) {
                throw new IllegalArgumentException("too many beacons: " + beaconCount);
            }
            List<BeaconRow> beaconRows = new ArrayList<>(beaconCount);
            for (int i = 0; i < beaconCount; i++) {
                beaconRows.add(new BeaconRow(in.readUTF(), in.readInt(), pick(BeaconState.values(),
                        in.readUnsignedByte()), in.readUnsignedShort(), in.readBoolean(), in.readUnsignedByte()));
            }
            int shipCount = in.readUnsignedByte();
            if (shipCount > MAX_SHIPS) {
                throw new IllegalArgumentException("too many ships: " + shipCount);
            }
            List<ShipRow> shipRows = new ArrayList<>(shipCount);
            for (int i = 0; i < shipCount; i++) {
                int bearing = in.readShort();
                int span = in.readShort();
                int metres = in.readInt();
                int band = in.readUnsignedByte() - 1;
                int bands = in.readUnsignedByte();
                Relation relation = pick(Relation.values(), in.readUnsignedByte());
                boolean chosen = in.readBoolean();
                int why = in.readUnsignedByte();
                shipRows.add(new ShipRow(bearing, span, metres, band, bands, relation, chosen, why == 0
                        ? Optional.empty() : Optional.of(pick(TransportFaultCode.values(), why - 1))));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter view");
            }
            return new TransporterConsoleView(bound, core, grade, online, standby, stage, sequenceTick, capacitor,
                    heat, alarm, cooldown, countdown, lock, source, destination, pads, fault, transports, target,
                    targetPad, targetPads, distance, hologramShip, rooms, markers, selectedMarker, scan, tracks, crew,
                    involuntary, inhibitors, vacuumAcknowledged, path, attitude, deployment, stations, beaconRows,
                    shipRows);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated transporter view", truncated);
        }
    }

    private static <T> T pick(T[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("ordinal out of range: " + ordinal);
        }
        return values[ordinal];
    }
}

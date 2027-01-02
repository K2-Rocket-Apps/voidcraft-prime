package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What a Transporter Operations console reads and asks (ADR-0152), installed by the composition root: the view of the
 * installation the console is bound to, and the station command each of its keys is. The adapter decides neither; a
 * key's command is still admitted or refused by the station pipeline.
 */
public final class TransporterConsoles {

    /** Source pad: the next pad of the installation. */
    public static final int BUTTON_SOURCE_NEXT = 140;
    /** Destination pad: the next pad of the installation. */
    public static final int BUTTON_DESTINATION_NEXT = 141;
    /** LOCK the chosen target. */
    public static final int BUTTON_LOCK = 142;
    /** ENERGIZE as soon as the lock is stable and the capacitor full. */
    public static final int BUTTON_ENERGIZE = 143;
    /** ENERGIZE SELF: a countdown for the operator to step onto any pad of it, which becomes the source. */
    public static final int BUTTON_ENERGIZE_SELF = 144;
    /** ABORT before the commit. */
    public static final int BUTTON_ABORT = 145;
    /** STANDBY on or off. */
    public static final int BUTTON_STANDBY = 146;
    /** Destination ship: this ship, then each friendly ship with pads in reach, in turn. */
    public static final int BUTTON_SHIP_NEXT = 147;

    /** The first landing-marker key: marker {@code n} of the view is {@code BUTTON_MARKER_BASE + n} (Amendment 7). */
    public static final int BUTTON_MARKER_BASE = 160;

    /** The last landing-marker key. */
    public static final int BUTTON_MARKER_LAST = BUTTON_MARKER_BASE + TransporterConsoleView.MAX_MARKERS - 1;

    /** SCAN: the next hostile ship the ship's sensors hold deep within the core's range, then none (ADR-0155). */
    public static final int BUTTON_SCAN_NEXT = 148;
    /** PATTERN: a pattern lock on the next tracked life sign, then none (ADR-0155, level 4). */
    public static final int BUTTON_PATTERN_NEXT = 149;
    /** INVOLUNTARY to the brig: the pattern-locked person to a brig receiver (ADR-0156 D5). */
    public static final int BUTTON_INVOLUNTARY_BRIG = 150;
    /** INVOLUNTARY to open space: the pattern-locked person to an exterior slot (ADR-0156 D5). */
    public static final int BUTTON_INVOLUNTARY_EXTERIOR = 151;
    /** RELEASE: every prisoner the installation's brig receivers hold (plan section 5.12). */
    public static final int BUTTON_RELEASE_BRIG = 152;
    /** REQUEST WINDOW: ask the ship whose shield region is in the beam's way to open it (plan section 12.3). */
    public static final int BUTTON_REQUEST_WINDOW = 153;
    /** ACK VACUUM: acknowledge, or withdraw, the hazard of a landing in vacuum (plan section 7.2). */
    public static final int BUTTON_ACKNOWLEDGE_VACUUM = 154;
    /**
     * SPACE: choose open space beside the ship as the destination for the chosen source pad's passengers (plan section
     * 8, mode 6; ADR-0152 Amendment 21). The server offers it only while every passenger wears a sealed suit.
     */
    public static final int BUTTON_DEPLOY = 155;
    /**
     * SHIPS: ship row {@code n} of the view is {@code BUTTON_SHIP_BASE + n}; a press chooses her as the destination
     * ship, landing on her first pad in service or, with none, her first landing site (ADR-0152 Amendment 24).
     */
    public static final int BUTTON_SHIP_BASE = 40;

    /** The last ship row's key. */
    public static final int BUTTON_SHIP_LAST = BUTTON_SHIP_BASE + TransporterConsoleView.MAX_SHIPS - 1;

    /**
     * STATIONS: station row {@code n} of the view is {@code BUTTON_STATION_BASE + n}; a press chooses it, which holds
     * it realized so its landing sites can be offered (plan section 8, mode 5; ADR-0152 Amendment 22).
     */
    public static final int BUTTON_STATION_BASE = 122;
    /** The last station row's key. */
    public static final int BUTTON_STATION_LAST = BUTTON_STATION_BASE + TransporterConsoleView.MAX_STATIONS - 1;
    /**
     * BEACONS: beam the chosen pad's passenger to beacon row {@code n} of the view, {@code BUTTON_BEACON_BASE + n}
     * (plan section 5.9; ADR-0152 Amendment 23).
     */
    public static final int BUTTON_BEACON_BASE = 130;
    /** The last beacon row's BEAM TO key. */
    public static final int BUTTON_BEACON_LAST = BUTTON_BEACON_BASE + TransporterConsoleView.MAX_BEACONS - 1;
    /** BEACONS: beam up the one person standing on beacon row {@code n}, {@code BUTTON_BEACON_EXTRACT_BASE + n}. */
    public static final int BUTTON_BEACON_EXTRACT_BASE = BUTTON_BEACON_LAST + 1;
    /** The last beacon row's BEAM UP key. */
    public static final int BUTTON_BEACON_EXTRACT_LAST = BUTTON_BEACON_EXTRACT_BASE
            + TransporterConsoleView.MAX_BEACONS - 1;
    /** STATIONS: the chosen station's site {@code n} of the view is {@code BUTTON_STATION_SITE_BASE + n}. */
    public static final int BUTTON_STATION_SITE_BASE = 56;
    /** The last station site's key. */
    public static final int BUTTON_STATION_SITE_LAST = BUTTON_STATION_SITE_BASE
            + TransporterConsoleView.MAX_STATION_SITES - 1;
    /**
     * INHIBITORS: inhibitor row {@code n} of the view is {@code BUTTON_INHIBITOR_BASE + n}; each press steps its mode
     * OFF, HOSTILE ONLY, LOCKDOWN and round again (plan section 5.8). The same ids at the Defense console and Damage
     * Control. A console's ids are its page's own, except the main viewer's 110 to 121, which every console reads
     * first (ADR-0078 D3), so these stay below them.
     */
    public static final int BUTTON_INHIBITOR_BASE = 88;
    /** The last inhibitor row's key. */
    public static final int BUTTON_INHIBITOR_LAST = BUTTON_INHIBITOR_BASE + TransporterConsoleView.MAX_INHIBITORS - 1;
    /** CREW SIGNALS: REVOKE crew row {@code n}'s communicator is {@code BUTTON_CREW_REVOKE_BASE + n} (9.1). */
    public static final int BUTTON_CREW_REVOKE_BASE = BUTTON_INHIBITOR_BASE + TransporterConsoleView.MAX_INHIBITORS;
    /** CREW SIGNALS: BEAM UP crew row {@code n} is {@code BUTTON_CREW_BEAM_BASE + n} (plan section 9.4). */
    public static final int BUTTON_CREW_BEAM_BASE = 224;
    /** CREW SIGNALS: EMERGENCY EXTRACT crew row {@code n} is {@code BUTTON_CREW_EXTRACT_BASE + n}. */
    public static final int BUTTON_CREW_EXTRACT_BASE = BUTTON_CREW_BEAM_BASE + TransporterConsoleView.MAX_CREW;
    /** LIFE SIGNS: a pattern lock on track row {@code n} is {@code BUTTON_TRACK_BASE + n}. */
    public static final int BUTTON_TRACK_BASE = BUTTON_CREW_EXTRACT_BASE + TransporterConsoleView.MAX_CREW;
    /** The last track key, and the last key a menu button byte can carry. */
    public static final int BUTTON_TRACK_LAST = BUTTON_TRACK_BASE + TransporterConsoleView.MAX_TRACKS - 1;

    /** The server's side of a console. */
    public interface Source {

        /**
         * @param ship the console's ship
         * @param console the console's cell in her model space
         * @param tick the server tick now
         * @return the view of the installation it is bound to, {@link TransporterConsoleView#UNBOUND} when none
         */
        TransporterConsoleView view(ShipKey ship, BlockCell console, long tick);

        /**
         * The appearance shell of the hostile ship the console's installation has chosen or scans, at the tier the
         * operator's ship knows her at (ADR-0154 D3): BETTER or DEEP, empty below BETTER, for a friendly ship (drawn
         * from the client's own blocks) or when nothing is chosen.
         *
         * @param ship the console's ship
         * @param console the console's cell
         * @param tick the server tick now
         * @return the shell to send, if any
         */
        default Optional<dev.voidcraft.model.transporter.HullAppearanceShell> appearance(ShipKey ship,
                BlockCell console, long tick) {
            return Optional.empty();
        }

        /**
         * The press that steps one of a ship's transport inhibitors to its next mode (plan section 5.8), from whichever
         * console lists them: the Transporter console, the Defense console or Damage Control.
         *
         * @param ship the console's ship
         * @param row the inhibitor's row, in key order
         * @param kind the command kind of the console it is pressed at
         * @return the press, empty when there is no such row
         */
        default Optional<Press> inhibitor(ShipKey ship, int row, StationCommandKind kind) {
            return Optional.empty();
        }

        /**
         * What a ship's bridge seats are told of her transporters (plan sections 12.3 and 13.5).
         *
         * @param ship the ship
         * @param tick the server tick now
         * @return her status
         */
        default dev.voidcraft.model.transporter.TransporterShipStatus shipStatus(ShipKey ship, long tick) {
            return dev.voidcraft.model.transporter.TransporterShipStatus.NONE;
        }

        /**
         * @param ship the console's ship
         * @param console the console's cell in her model space
         * @param button one of this class's keys
         * @return the station command the key is, empty when it is not one or nothing is bound
         */
        Optional<Press> press(ShipKey ship, BlockCell console, int button);

        /**
         * The operator's picture for the console's projection (ADR-0152 Amendment 6).
         *
         * @param ship the console's ship
         * @param console the console's cell in her model space
         * @param camera the operator's camera, as last reported
         * @param tick the server tick now
         * @return the picture, empty when nothing is bound or the ship has no client-facing id
         */
        Optional<TransporterProjectionView> projection(ShipKey ship, BlockCell console, TransporterCameraReport camera,
                long tick);

        /**
         * @param ship the console's ship
         * @param console the console's cell
         * @return where the console stands in the world, empty when her frame cannot be read
         */
        Optional<ConsolePlace> consoleWorld(ShipKey ship, BlockCell console);

        /**
         * @param ship the console's ship
         * @param observer a player near it
         * @param operator who holds it
         * @param full the operator's picture
         * @return what that observer is sent
         */
        TransporterProjectionView forObserver(ShipKey ship, UUID observer, UUID operator,
                TransporterProjectionView full);

        /**
         * What the ship computer works the transporter with (ADR-0152 Amendment 10): her first installation's core
         * and its pads in service, in the order her consoles list them.
         *
         * @param ship the ship
         * @return the installation, empty when she has none
         */
        Optional<Installation> installation(ShipKey ship);

        /**
         * The ship's first installation as a console bound to it shows it (ADR-0152 Amendment 25): what the ship
         * computer reads its targets from.
         *
         * @param ship the ship
         * @return the view, empty when she has no installation
         */
        default Optional<TransporterConsoleView> computerView(ShipKey ship) {
            return Optional.empty();
        }

        /**
         * A console key pressed at the ship's first installation (Amendment 25): the ship computer chooses a target
         * exactly as a crew member's click does, and is refused where the click would be.
         *
         * @param ship the ship
         * @param button the console key
         * @return the command it sends, empty when the key does nothing now
         */
        default Optional<Press> computerPress(ShipKey ship, int button) {
            return Optional.empty();
        }
    }

    /**
     * An installation as the ship computer names it.
     *
     * @param core its core's component key
     * @param pads its pads in service, in console order
     */
    public record Installation(long core, java.util.List<Long> pads) {

        public Installation {
            pads = java.util.List.copyOf(pads);
        }
    }

    /**
     * Where a console stands.
     *
     * @param dimension its dimension
     * @param at its centre, world space
     */
    public record ConsolePlace(DimensionKey dimension, WorldPoint at) {

        public ConsolePlace {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(at, "at");
        }
    }

    /**
     * One key as a station command.
     *
     * @param kind the command kind
     * @param payload its payload
     */
    public record Press(StationCommandKind kind, CommandPayload payload) {

        public Press {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payload, "payload");
        }
    }

    private static volatile Source source;

    private TransporterConsoles() {
    }

    /**
     * @param installed the server's side
     */
    public static void install(Source installed) {
        source = Objects.requireNonNull(installed, "installed");
    }

    /** Forgets the server's side at shutdown. */
    public static void clear() {
        source = null;
    }

    /** @return the server's side, empty before a server installs it */
    public static Optional<Source> source() {
        return Optional.ofNullable(source);
    }

    /**
     * @param button a console button id
     * @return whether it is one of the transporter console's keys
     */
    public static boolean isKey(int button) {
        return button >= BUTTON_SOURCE_NEXT && button <= BUTTON_DEPLOY
                || button >= BUTTON_MARKER_BASE && button <= BUTTON_TRACK_LAST
                || button >= BUTTON_INHIBITOR_BASE && button <= BUTTON_INHIBITOR_LAST
                || button >= BUTTON_BEACON_BASE && button <= BUTTON_BEACON_EXTRACT_LAST
                || button >= BUTTON_STATION_BASE && button <= BUTTON_STATION_LAST
                || button >= BUTTON_STATION_SITE_BASE && button <= BUTTON_STATION_SITE_LAST
                || button >= BUTTON_SHIP_BASE && button <= BUTTON_SHIP_LAST
                || button >= BUTTON_CREW_REVOKE_BASE
                && button < BUTTON_CREW_REVOKE_BASE + TransporterConsoleView.MAX_CREW;
    }
}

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
    /** ENERGIZE SELF: a countdown for the operator to step onto the source pad. */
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
        return button >= BUTTON_SOURCE_NEXT && button <= BUTTON_RELEASE_BRIG
                || button >= BUTTON_MARKER_BASE && button <= BUTTON_TRACK_LAST;
    }
}

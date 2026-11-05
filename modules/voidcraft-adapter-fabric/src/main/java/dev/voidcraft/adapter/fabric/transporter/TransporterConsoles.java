package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.Objects;
import java.util.Optional;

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
        return button >= BUTTON_SOURCE_NEXT && button <= BUTTON_SHIP_NEXT;
    }
}

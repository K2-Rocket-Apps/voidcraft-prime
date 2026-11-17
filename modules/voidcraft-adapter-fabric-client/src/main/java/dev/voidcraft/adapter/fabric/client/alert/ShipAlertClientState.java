package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.client.alert.AlertCueSink;
import dev.voidcraft.client.alert.AlertCueTracker;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread holder of the Issue #161 alert board and the tick clock its local expiry counts on.
 *
 * <p>Everything it holds arrived from the server: {@link ShipAlertBoard} computes nothing but order,
 * expiry and fit. It is a thin static shell so the receiver, the HUD, and every console's alert
 * strip read one board.
 */
public final class ShipAlertClientState {

    private static final ShipAlertBoard BOARD = new ShipAlertBoard();
    private static final AlertCueTracker CUES = new AlertCueTracker();
    private static volatile AlertCueSink cueSink = AlertCueSink.NONE;
    private static volatile AlertCueSink soundSink = AlertCueSink.NONE;
    private static long clientTick;

    private ShipAlertClientState() {
    }

    /** Applies one received projection. */
    public static void accept(long shipId, ShipAlertProjection projection) {
        BOARD.accept(shipId, projection, clientTick);
    }

    /** Forgets one ship on an entitlement removal. */
    public static void clear(long shipId) {
        BOARD.clear(shipId);
    }

    /** Forgets everything on connect and disconnect. */
    public static void reset() {
        BOARD.reset();
    }

    /**
     * What a surface shows for one ship now.
     *
     * @param shipId the rendered ship id
     * @param cap the surface's row cap
     * @return the display, empty when nothing is held for that ship
     */
    public static Optional<ShipAlertBoard.Display> display(long shipId, int cap) {
        return BOARD.display(shipId, clientTick, cap);
    }

    /** @return the client tick the board counts on */
    public static long tick() {
        return clientTick;
    }

    /**
     * Advances the clock and raises at most one severity cue for the ship the viewer is aboard.
     *
     * @param aboard the ship the viewer is aboard, if any
     */
    public static void advanceTick(Optional<Long> aboard) {
        clientTick++;
        ShipAlertBoard.Display shown = aboard
                .flatMap(ship -> BOARD.display(ship, clientTick, ShipAlertBoard.HUD_DISPLAY_CAP))
                .orElse(null);
        AlertCueSink spoken = cueSink;
        AlertCueSink sounded = soundSink;
        CUES.update(shown, clientTick, (cue, kind) -> {
            sounded.raise(cue, kind);
            spoken.raise(cue, kind);
        });
    }

    /**
     * Installs where alert cues go; the combat audio pass's hook, as {@code setLockCueSink} is.
     *
     * @param sink the sink
     */
    public static void setCueSink(AlertCueSink sink) {
        cueSink = Objects.requireNonNull(sink, "sink");
    }

    /**
     * Installs where an alert cue's sound goes. It is raised with the cue sink, on the same edge, so the tone and
     * Lumen's words cannot disagree about when the board rose.
     *
     * @param sink the receiver of each raised cue
     */
    public static void setSoundSink(AlertCueSink sink) {
        soundSink = Objects.requireNonNull(sink, "sink");
    }
}

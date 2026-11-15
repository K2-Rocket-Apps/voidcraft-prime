package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * The Operations console's master tractor keys (ADR-0119 Amendment 1): Hold, Pull, Push, Tow, Dock and Release
 * for every emitter aboard at once, so the crew give one order instead of one per emitter and page.
 *
 * <p>Ids {@value #FIRST} to {@code FIRST + 5}, in {@link #MODES} order, on the Operations page only: they never
 * meet the per-emitter keys' negative ids, the designation keys, the viewer's or Next Emitters
 * ({@code OperationsMasterButtonsTest} pins them). What a press asks for is {@link TractorPresets#modeAll}'s
 * answer; which emitters take part is the server's.
 */
public final class OperationsMasterButtons {

    /** The master keys' modes, in id and screen order. */
    public static final TractorMode[] MODES = {
        TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH, TractorMode.TOW, TractorMode.DOCK, TractorMode.RELEASE,
    };

    /** The master Hold key's id. */
    public static final int FIRST = 1;

    /** The last master key's id. */
    public static final int LAST = FIRST + MODES.length - 1;

    private OperationsMasterButtons() {
    }

    /**
     * One master key's id.
     *
     * @param mode the mode it orders
     * @return its id
     */
    public static int id(TractorMode mode) {
        Objects.requireNonNull(mode, "mode");
        for (int index = 0; index < MODES.length; index++) {
            if (MODES[index] == mode) {
                return FIRST + index;
            }
        }
        throw new IllegalArgumentException("no master key for " + mode);
    }

    /**
     * What one id orders.
     *
     * @param buttonId the pressed id
     * @return the mode, empty for any id that is not a master key
     */
    public static Optional<TractorMode> modeOf(int buttonId) {
        return buttonId >= FIRST && buttonId <= LAST ? Optional.of(MODES[buttonId - FIRST]) : Optional.empty();
    }

    /**
     * The envelope body one press asks for, decided on the server.
     *
     * @param buttonId the pressed id
     * @param source the server's bridge status
     * @param session the pressing seat's session
     * @param ship the seat's own ship
     * @param role the seat's role
     * @return the body or a named refusal; empty when the id is not a master key
     */
    public static Optional<TacticalFirePresets.Press> pressFor(
            int buttonId, BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        return modeOf(buttonId).map(mode -> TractorPresets.modeAll(source, session, ship, role, mode));
    }
}

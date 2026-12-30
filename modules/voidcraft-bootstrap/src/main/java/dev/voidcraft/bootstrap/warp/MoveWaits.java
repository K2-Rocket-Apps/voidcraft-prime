package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * How long each pending move has waited for its ground, and what that wait says (ADR-0171 Amendment 13 as amended
 * by the exacthull review's finding 4). She is never moved before every chunk she will stand in is built; what this
 * adds is what the wait tells and when a ship that has not left yet gives up:
 *
 * <ul>
 *   <li>Only ticks whose gate is {@link WarpRuntime.MoveGate#CHUNKS} are counted: a join held on purpose for its
 *       tear ({@link WarpRuntime.MoveGate#TEAR}) is not waiting for her ground.</li>
 *   <li>A join that passes its tear's tick still waiting is {@link Step#holdTear() told once} that her tear is held,
 *       so that no film rips the wall before she comes and none gives her up as too late.</li>
 *   <li>Past {@link #SAY_TICKS} of waiting her crew read why ({@link Warp.Waiting#DESTINATION_LOADING}).</li>
 *   <li>A ship still where she stood (her move into the corridor) that has waited {@link #STAND_DOWN_TICKS} stands
 *       down where she is. A ship already in the corridor waits on, however long: nothing is lost or doubled.</li>
 * </ul>
 *
 * <p>Pure; the server thread's.
 */
final class MoveWaits {

    /** How often a move still waiting says so in the log. */
    static final int WARN_TICKS = WarpRuntime.CHUNK_WAIT_TICKS;
    /** How long a wait goes before her crew are told what it is for: 5 s. */
    static final int SAY_TICKS = 100;
    /** How long a ship that has not left yet waits for her corridor's ground before she stands down: 3 minutes. */
    static final int STAND_DOWN_TICKS = 3_600;

    /**
     * What one pending move does about her wait on one tick.
     *
     * @param waited ticks she has waited for her ground so far, this one included
     * @param warn whether the log says she still waits
     * @param holdTear whether the crews told of her tear are told now that it is held
     * @param standDown whether she gives up and stands down where she is
     */
    record Step(int waited, boolean warn, boolean holdTear, boolean standDown) {
    }

    private static final class Wait {
        private int ticks;
        private boolean tearHeld;
    }

    private final Map<ShipKey, Wait> waits = new HashMap<>();

    /**
     * @param ship the ship whose move it is
     * @param gate what her move does this tick
     * @param clock the tick
     * @param notBefore her tear's tick for a join, 0 otherwise
     * @param join whether the move is a join
     * @param departing whether she is still where she stood: her move into the corridor
     * @return what she does about her wait
     */
    Step step(ShipKey ship, WarpRuntime.MoveGate gate, long clock, long notBefore, boolean join, boolean departing) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(gate, "gate");
        Wait wait = waits.computeIfAbsent(ship, k -> new Wait());
        if (gate != WarpRuntime.MoveGate.CHUNKS) {
            return new Step(wait.ticks, false, false, false);
        }
        wait.ticks++;
        boolean holdTear = join && clock >= notBefore && !wait.tearHeld;
        if (holdTear) {
            wait.tearHeld = true;
        }
        return new Step(wait.ticks, wait.ticks % WARN_TICKS == 0, holdTear,
                departing && wait.ticks >= STAND_DOWN_TICKS);
    }

    /**
     * @param ship a ship
     * @return what her crew are told her move waits for
     */
    Warp.Waiting waiting(ShipKey ship) {
        Wait wait = waits.get(ship);
        return wait != null && wait.ticks > SAY_TICKS ? Warp.Waiting.DESTINATION_LOADING : Warp.Waiting.NONE;
    }

    /**
     * @param ship a ship
     * @return whether her tear was told held: her real tear is told when she is moved
     */
    boolean tearHeld(ShipKey ship) {
        Wait wait = waits.get(ship);
        return wait != null && wait.tearHeld;
    }

    /** @param ship a ship whose move was made, called off or ended */
    void forget(ShipKey ship) {
        waits.remove(ship);
    }
}

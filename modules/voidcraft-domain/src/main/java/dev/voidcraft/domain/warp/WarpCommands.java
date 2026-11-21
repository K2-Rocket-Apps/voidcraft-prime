package dev.voidcraft.domain.warp;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;

/** The warp runtime as the station pipeline's handlers reach it (Issue #43, ADR-0171 D4). */
@FunctionalInterface
public interface WarpCommands {

    /**
     * One crew order, admitted by the station pipeline (identity, role, lease and replay already decided).
     *
     * @param ship the ship's incarnation
     * @param intent what was asked
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    Refusal command(ShipHandle ship, Intent intent, WarpMachine.Actor actor, TickStamp tick);
}

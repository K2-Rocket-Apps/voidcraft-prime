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

    /**
     * ADR-0185: the warp factor her crew ask for, admitted as {@link #command} is. A runtime that knows no factors
     * (a test's, or one from before them) refuses it as unavailable rather than pretending to take it.
     *
     * @param ship the ship's incarnation
     * @param factor the factor, 1 to 9
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    default Refusal factor(ShipHandle ship, int factor, WarpMachine.Actor actor, TickStamp tick) {
        return Refusal.UNAVAILABLE;
    }

    /**
     * ADR-0186: INTERCEPT, admitted as {@link #command} is: plan a route to the end of the lane the field named by
     * this handle is lined up on, and arm her warp for it. A runtime that knows no scanner refuses it as unavailable.
     *
     * @param ship the ship's incarnation
     * @param handle the field's handle in her crew's own scanner picture
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    default Refusal intercept(ShipHandle ship, int handle, WarpMachine.Actor actor, TickStamp tick) {
        return Refusal.UNAVAILABLE;
    }
}

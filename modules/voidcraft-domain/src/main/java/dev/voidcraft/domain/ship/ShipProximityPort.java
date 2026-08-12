package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * Whether an actor is near enough to a station to operate it.
 *
 * <p>This port exists because ADR-0002 requires it by name: command validation stage 7 checks
 * "station, proximity, or authorised remote context", and doing that with a Minecraft position
 * would put a Minecraft type inside {@code voidcraft-application}, which is the one thing that
 * keeps the whole tick pipeline testable without a game runtime.
 *
 * <p>It answers a question rather than returning a position, and that is the security property.
 * Handing back "the actor is at (x, y, z)" would let any caller with a proximity check compute
 * where every crew member on the ship is standing.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipProximityPort {

    /**
     * Evaluate one proximity question.
     *
     * <p>Legal in phase P3, where command validation runs.
     *
     * @param query the question
     * @return the verdict, or a fault when the ship itself cannot be addressed
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    ShipResult<ProximityVerdict> evaluate(ProximityQuery query);
}

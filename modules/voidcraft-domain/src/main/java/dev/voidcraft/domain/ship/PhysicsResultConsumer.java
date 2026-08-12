package dev.voidcraft.domain.ship;

import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * Receives raw physics result frames as phase P1 drains them.
 *
 * <p>Deliberately raw. ADR-0002's rejection rules R1 through R7 test a frame against lifecycle
 * state, an epoch, a per-ship ordering watermark, and an actuator generation — all of which are
 * authoritative Voidcraft state that the adapter neither owns nor may see. The adapter's job ends
 * at handing over what the backend produced; the application decides what to believe.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
@CalledIn(TickPhase.P1_INGEST_PHYSICS_RESULTS)
public interface PhysicsResultConsumer {

    /**
     * Handle one drained frame.
     *
     * @param frame the frame, not yet checked against any rejection rule
     */
    void accept(PhysicsResultFrame frame);
}

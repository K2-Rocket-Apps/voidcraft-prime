package dev.voidcraft.domain.ship;

import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * The game thread's two ends of ADR-0002's physics bridge.
 *
 * <p>Both methods are called from the game thread; the physics thread is on the far side of the
 * command slot and the result ring and never appears in this interface. That is deliberate — the
 * Ship API has no method a physics-thread caller may invoke at all, so there is nowhere for a
 * subsystem to accidentally reach a Minecraft object or a Voidcraft graph from
 * {@code @PhysTickOnly} code.
 *
 * <p>Voidcraft never attempts to join the physics thread. Valkyrien Skies owns it and publishes no
 * server unload event, so no ordering with its teardown can be relied on; epoch-based rejection is
 * what makes a late frame harmless instead.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipPhysicsPort {

    /**
     * Publish this tick's actuator frame for one ship.
     *
     * <p>The slot holds one frame per ship and an unread frame is replaced rather than queued, so
     * the physics thread always integrates the newest instruction and there is no backlog to bound.
     *
     * <p>Legal only in phase P10, because ADR-0002's expectation C5 requires a published frame to
     * reflect state committed in phase P8 of the same tick.
     *
     * @param frame the frame; its version must be strictly greater than the last frame published
     *     for that ship
     * @throws dev.voidcraft.model.fault.ShipApiContractViolation when the version does not advance,
     *     or when the ship is not the one the caller resolved. A non-advancing version is a defect
     *     in the game thread rather than backpressure, and ADR-0002 refuses it as a specification
     *     violation rather than counting it
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    void publish(ActuatorFrame frame);

    /**
     * Drain everything the physics thread has produced for one ship since the last drain.
     *
     * <p>Legal only in phase P1, because ADR-0002's guarantee G5 fixes the physics view for the
     * whole tick at that point and a later drain would change it underneath a solver.
     *
     * @param ship the incarnation
     * @param consumer receives each frame in the order the ring holds it
     * @return what the drain produced, including how many frames the bounded ring had already
     *     discarded
     */
    @CalledIn(TickPhase.P1_INGEST_PHYSICS_RESULTS)
    PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer);
}

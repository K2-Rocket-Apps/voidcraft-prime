package dev.voidcraft.domain.ship;

import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;

/**
 * Where a subsystem asks to be told about ship lifecycle transitions.
 *
 * <p>Registration only. There is no method here to <i>cause</i> a transition, and that absence is a
 * decision: ADR-0001 established that the qualified Valkyrien Skies release publishes no supported
 * assembly, disassembly, create, delete, or semantic teleport API, and that
 * {@code unsafeSetTransform} is not a teleport transaction. A Ship API that offered
 * {@code createShip} would be offering something no adapter can implement.
 *
 * <p>Lifecycle is <i>observed</i> and converted into Voidcraft's own states by the adapter and the
 * tick driver. Ships come into existence because a player assembles one.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipLifecyclePort {

    /**
     * Subscribe to lifecycle transitions.
     *
     * <p>Registration is a composition-root activity and belongs before the first tick.
     *
     * @param listener the subscriber
     */
    void addLifecycleListener(ShipLifecycleListener listener);
}

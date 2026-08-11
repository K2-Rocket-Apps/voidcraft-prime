// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.domain.port;

import dev.voidcraft.model.ShipRuntimeId;

import java.util.List;

/**
 * Illustrative outbound port. The domain names only Voidcraft types here; the
 * Valkyrien Skies call sites live behind an implementation in the VS adapter
 * module. Adapter implementations of this port are the only place where
 * org.valkyrienskies.core.impl style packages could ever be reached, and the
 * rules forbid that everywhere, including inside the adapter.
 *
 * <p>The force is an immutable list rather than an array on purpose: this value
 * crosses to the physics thread, and ADR-0002's immutability gate refuses an
 * array because the sender keeps a mutable alias to it.</p>
 */
public interface ShipPhysicsPort {

    void submitActuatorFrame(ShipRuntimeId ship, long frameVersion, List<Double> forceInModel);
}

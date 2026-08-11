// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.port.ShipPhysicsPort;
import dev.voidcraft.model.ShipRuntimeId;

import java.util.ArrayList;
import java.util.List;

/**
 * Illustrative deterministic adapter used by contract and simulation tests. It
 * is deliberately on the allowlist policy: a test double that needs Valkyrien
 * Skies on the classpath is not a test double.
 */
public final class FakeShipPhysicsAdapter implements ShipPhysicsPort {

    private final List<String> submitted = new ArrayList<>();

    @Override
    public void submitActuatorFrame(ShipRuntimeId ship, long frameVersion, List<Double> forceInModel) {
        submitted.add(ship.value() + "@" + frameVersion + ":" + forceInModel.size());
    }

    public List<String> submitted() {
        return List.copyOf(submitted);
    }
}

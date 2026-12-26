// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.bootstrap;

// violation: the module may build on the adapter, but only its engine binding package may name it.
import dev.voidcraft.adapter.vs.VsShipPhysicsAdapter;

public final class EngineAdapterInHook {

    private VsShipPhysicsAdapter ships;
}

// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.bootstrap.engine.vs;

import dev.voidcraft.adapter.vs.VsShipPhysicsAdapter;
import dev.voidcraft.domain.port.ShipPhysicsPort;

import net.minecraft.server.MinecraftServer;

/** Illustrative binding: the only package that may name the engine's adapter. */
public final class VsShipEngine {

    private VsShipEngine() {
    }

    public static ShipPhysicsPort physicsPortFor(MinecraftServer server) {
        return new VsShipPhysicsAdapter(server);
    }
}

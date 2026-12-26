// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;
import dev.voidcraft.domain.port.ShipPhysicsPort;

import net.minecraft.server.MinecraftServer;

/** Illustrative selector: the only class that names an engine binding. */
public final class ShipEngines {

    private ShipEngines() {
    }

    public static ShipPhysicsPort physicsPortFor(MinecraftServer server) {
        return VsShipEngine.physicsPortFor(server);
    }
}

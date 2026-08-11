// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// The Valkyrien Skies and Minecraft type names below are illustrative; only the
// package prefixes are meaningful to this check, and ADR-0001 owns the exact
// public symbol inventory.
package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.port.ShipPhysicsPort;
import dev.voidcraft.model.ShipRuntimeId;

import net.minecraft.server.MinecraftServer;

import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.mod.api.ValkyrienSkies;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Illustrative Valkyrien Skies adapter: one of only two modules allowed to name
 * a VS package, and only through the approved public surfaces.
 *
 * <p>Every VS type stays in a private field or a local. No public or protected
 * signature exposes one, so a caller in another module cannot obtain a raw VS
 * object and operate on it outside the adapter — the leak a package-only rule
 * would never see.</p>
 */
public final class VsShipPhysicsAdapter implements ShipPhysicsPort {

    private final MinecraftServer server;
    private final Map<Long, ServerShip> tracked = new TreeMap<>();

    public VsShipPhysicsAdapter(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public void submitActuatorFrame(ShipRuntimeId ship, long frameVersion, List<Double> forceInModel) {
        ServerShip target = tracked.get(ship.value());
        if (target instanceof LoadedServerShip loaded) {
            ValkyrienSkies.api().enqueuePhysicsFrame(loaded, frameVersion, forceInModel);
        }
    }
}

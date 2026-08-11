// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.adapter.vs.client;

import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;

import net.minecraft.client.Minecraft;

import org.valkyrienskies.core.api.ships.ClientShip;

/**
 * Illustrative client-side Valkyrien Skies adapter. ADR-0001 recorded that VS
 * publishes client-only load and unload events and a client-only ship world
 * overload, which must be compiled in a client source set. Keeping them in a
 * separate module is what stops a dedicated server classloading a client-only
 * type through the server adapter.
 *
 * <p>As on the server side, no VS type appears in a public signature.</p>
 */
public final class VsClientTransformAdapter {

    private ClientShip current;

    public boolean render(Minecraft client, ShipRuntimeId ship, ReplicationStreamId stream) {
        return current != null && ship.value() > 0 && stream.stream().length() > 0;
    }
}

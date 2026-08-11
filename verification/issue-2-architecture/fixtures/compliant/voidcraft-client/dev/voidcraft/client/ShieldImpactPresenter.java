// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.client;

import dev.voidcraft.adapter.vs.client.VsClientTransformAdapter;
import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;
import dev.voidcraft.model.StateVersion;

import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Illustrative presentation consumer. It renders what the server already
 * committed. It can reach neither a domain solver nor a persistence codec, and
 * it reaches Valkyrien Skies transforms only through the client adapter, never
 * by naming a VS package itself.
 */
public final class ShieldImpactPresenter {

    private final VsClientTransformAdapter transforms = new VsClientTransformAdapter();

    public void present(Minecraft client, List<ReplicationStreamId> events) {
        for (ReplicationStreamId event : events) {
            StateVersion version = event.version();
            if (version != null && version.version() > 0L) {
                transforms.render(client, new ShipRuntimeId(1L, 1L), event);
            }
        }
    }
}

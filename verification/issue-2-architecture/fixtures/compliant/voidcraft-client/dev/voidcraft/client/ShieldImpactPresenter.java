// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.client;

import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;
import dev.voidcraft.model.StateVersion;

import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Illustrative presentation consumer. It renders what the server already
 * committed. It can reach neither a domain solver nor a persistence codec, nor
 * the ship engine's adapter: whoever builds it hands it a way to draw on a ship.
 */
public final class ShieldImpactPresenter {

    /** What the presenter needs of whichever engine draws ships. */
    public interface ShipRenderer {
        boolean render(Minecraft client, ShipRuntimeId ship, ReplicationStreamId stream);
    }

    private final ShipRenderer ships;

    public ShieldImpactPresenter(ShipRenderer ships) {
        this.ships = ships;
    }

    public void present(Minecraft client, List<ReplicationStreamId> events) {
        for (ReplicationStreamId event : events) {
            StateVersion version = event.version();
            if (version != null && version.version() > 0L) {
                ships.render(client, new ShipRuntimeId(1L, 1L), event);
            }
        }
    }
}

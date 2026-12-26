// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.vs.client.VsClientTransformAdapter;
import dev.voidcraft.client.ShieldImpactPresenter;
import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;

import net.minecraft.client.Minecraft;

/** Illustrative binding: the one client class that may name the ship engine's adapter. */
public final class VsClientShipEngine implements ShieldImpactPresenter.ShipRenderer {

    private final VsClientTransformAdapter transforms = new VsClientTransformAdapter();

    @Override
    public boolean render(Minecraft client, ShipRuntimeId ship, ReplicationStreamId stream) {
        return transforms.render(client, ship, stream);
    }
}

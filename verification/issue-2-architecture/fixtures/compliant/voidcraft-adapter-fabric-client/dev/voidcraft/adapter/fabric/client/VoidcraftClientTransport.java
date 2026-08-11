// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.adapter.fabric.client;

import dev.voidcraft.adapter.vs.client.VsClientTransformAdapter;
import dev.voidcraft.client.ShieldImpactPresenter;
import dev.voidcraft.contract.ReplicationStreamId;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;

import java.util.List;

/**
 * Illustrative client transport and entry point. It decodes replication
 * payloads and hands them to a presenter. It can reach neither a domain module
 * nor a dedicated-server type, so the client cannot resolve an outcome even by
 * accident.
 */
public final class VoidcraftClientTransport implements ClientModInitializer {

    private final ShieldImpactPresenter presenter = new ShieldImpactPresenter();
    private final VsClientTransformAdapter transforms = new VsClientTransformAdapter();

    @Override
    public void onInitializeClient() {
        // Client packet receiver registration happens here.
    }

    public void onReplicationPacket(Minecraft client, FriendlyByteBuf buffer) {
        presenter.present(client, List.of(new ReplicationStreamId(buffer.readUtf(64), null)));
    }
}

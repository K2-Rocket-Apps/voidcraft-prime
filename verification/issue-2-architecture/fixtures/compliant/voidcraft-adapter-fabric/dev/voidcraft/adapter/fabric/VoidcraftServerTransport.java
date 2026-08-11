// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.adapter.fabric;

import dev.voidcraft.application.CommandIngress;
import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;

/**
 * Illustrative server transport. It decodes client bytes and hands them to the
 * application's command ingress. It cannot name a domain, persistence, or
 * replication-authoring type at all, so a packet handler physically cannot
 * mutate authoritative state — which is the structural half of "clients request,
 * the server resolves".
 */
public final class VoidcraftServerTransport implements DedicatedServerModInitializer {

    private final CommandIngress ingress;

    public VoidcraftServerTransport(CommandIngress ingress) {
        this.ingress = ingress;
    }

    @Override
    public void onInitializeServer() {
        // Packet and tick callback registration happens here.
    }

    public void onCommandPacket(MinecraftServer server, FriendlyByteBuf buffer) {
        ingress.submit(buffer.readLong(), buffer.readLong(), buffer.readUtf(32));
    }

    public void onTick(MinecraftServer server) {
        ingress.runServerTick();
    }

    public ReplicationStreamId lastStream(ShipRuntimeId ship) {
        return ingress.lastStreamFor(ship);
    }
}

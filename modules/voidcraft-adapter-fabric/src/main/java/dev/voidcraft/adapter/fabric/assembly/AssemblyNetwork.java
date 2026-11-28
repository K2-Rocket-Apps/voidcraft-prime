package dev.voidcraft.adapter.fabric.assembly;

import dev.voidcraft.model.assembly.AssemblyProposal;
import dev.voidcraft.model.assembly.AssemblyIngress;
import dev.voidcraft.model.assembly.AssemblySummaryCodec;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Requests never contain a position or an authoritative summary. */
public final class AssemblyNetwork {
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "assembly_request");
    public static final ResourceLocation SUMMARY = new ResourceLocation("voidcraft", "assembly_summary");
    private static final Map<UUID, Long> LAST_SCAN = new HashMap<>();
    private static final AssemblyIngress INGRESS = new AssemblyIngress();
    private AssemblyNetwork() {}
    public static void register() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                server.execute(() -> { LAST_SCAN.remove(handler.getPlayer().getUUID());
                    INGRESS.remove(handler.getPlayer().getUUID()); }));
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, handler, buf, sender) -> {
            final int id;
            final int action;
            final String name;
            try {
                id = buf.readVarInt(); action = buf.readUnsignedByte(); name = buf.readUtf(256);
                if (buf.isReadable() || action > 2) return;
            } catch (RuntimeException malformed) { return; }
            var ticket = INGRESS.acquire(player.getUUID(), System.nanoTime());
            if (ticket.isEmpty()) return;
            var reservation = ticket.orElseThrow();
            server.execute(() -> {
                try {
                    if (INGRESS.current(reservation)) request(player, id, action, name);
                } finally {
                    INGRESS.release(reservation);
                }
            });
        });
    }
    private static void request(ServerPlayer player, int id, int action, String name) {
        if (!(player.containerMenu instanceof AssemblyMenu menu) || menu.containerId != id
                || !menu.stillValid(player)) return;
        if (!(player.level().getBlockEntity(menu.pos()) instanceof AssemblyCoreEntity core)) return;
        var proposed = AssemblyProposal.rescan(core.summary(), name);
        if (!proposed.reason().isEmpty()) { send(player, menu, proposed.reason()); return; }
        if (action == 0) {
            long now = player.server.getTickCount();
            Long last = LAST_SCAN.get(player.getUUID());
            if (last != null && now - last < 20) { send(player, menu, "Please wait before rescanning."); return; }
            LAST_SCAN.put(player.getUUID(), now);
            core.summary(proposed.summary());
            var state = player.level().getBlockState(menu.pos());
            player.level().setBlock(menu.pos(), state.setValue(AssemblyCoreBlock.STATUS, 1), 3);
            player.level().scheduleTick(menu.pos(), AssemblyRegistrations.SHIP_ASSEMBLY_CORE_BLOCK, 10);
            for (ServerPlayer viewer : player.server.getPlayerList().getPlayers()) {
                if (viewer.containerMenu instanceof AssemblyMenu attended && attended.stillValid(viewer)
                        && viewer.level() == player.level() && attended.pos().equals(menu.pos())) {
                    attended.update(core.summary(), "Scanning is not available yet.");
                    send(viewer, attended, attended.feedback());
                }
            }
        } else {
            send(player, menu, action == 1 ? "Preview is not available yet." : "Assembly is not available yet.");
        }
    }
    private static void send(ServerPlayer player, AssemblyMenu menu, String feedback) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(menu.containerId);
        buf.writeByteArray(AssemblySummaryCodec.encode(menu.summary()));
        buf.writeUtf(feedback, 256);
        ServerPlayNetworking.send(player, SUMMARY, buf);
    }
}

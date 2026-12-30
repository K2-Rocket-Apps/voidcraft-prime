package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.targeting.AimSpec;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;

/** One atomic part mask or versioned network. No raw coordinates, ship keys or component keys. */
public final class TargetSetPacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "target_set");
    private static final Set<UUID> QUEUED = ConcurrentHashMap.newKeySet();

    private TargetSetPacket() {
    }

    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (server, player, handler, buffer, sender) -> {
            if (buffer.readableBytes() != 16 && buffer.readableBytes() != 24 && buffer.readableBytes() != 34) {
                return;
            }
            int menu = buffer.readInt();
            long token = buffer.readLong();
            int bits = buffer.readInt();
            AimSpec.Salvo order;
            try {
                long picks = buffer.isReadable() ? buffer.readLong() : 0;
                long upper = buffer.isReadable() ? buffer.readLong() : 0;
                long tail = buffer.isReadable() ? buffer.readUnsignedShort() : 0;
                boolean any = (picks | upper | tail) != 0;
                order = bits == 0 ? null : new AimSpec.Salvo(bits, picks, upper, tail);
                if (order == null ? any : order.mixed() != any) {
                    return;
                }
            } catch (IllegalArgumentException invalid) {
                return;
            }
            if (token <= 0 || (order != null && order.whole()) || !QUEUED.add(player.getUUID())) {
                return;
            }
            server.execute(() -> {
                try {
                    if (player.containerMenu instanceof TacticalConsoleMenu held && held.containerId == menu) {
                        held.console().ifPresent(console -> console.submitSet(player, token, order));
                    }
                } finally {
                    QUEUED.remove(player.getUUID());
                }
            });
        });
    }
}

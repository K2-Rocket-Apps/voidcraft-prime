package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.firecontrol.BankFamily;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;

/** A GUNS family key always fires at the displayed designation. Never fall back to boresight. */
public final class TacticalGunPacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tactical_gun");
    private static final Set<UUID> QUEUED = ConcurrentHashMap.newKeySet();

    private TacticalGunPacket() {
    }

    public static int key(BankFamily family) {
        return switch (family) {
            case BEAM -> 1;
            case PHASER -> 2;
            case SPINAL -> 3;
            case LAUNCHER -> 4;
        };
    }

    static BankFamily family(int key) {
        return switch (key) {
            case 1 -> BankFamily.BEAM;
            case 2 -> BankFamily.PHASER;
            case 3 -> BankFamily.SPINAL;
            case 4 -> BankFamily.LAUNCHER;
            default -> null;
        };
    }

    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (server, player, handler, buffer, sender) -> {
            if (buffer.readableBytes() != 13) {
                return;
            }
            int menu = buffer.readInt();
            long token = buffer.readLong();
            BankFamily family = family(buffer.readUnsignedByte());
            if (family == null || token <= 0 || !QUEUED.add(player.getUUID())) {
                return;
            }
            server.execute(() -> {
                try {
                    if (player.containerMenu instanceof TacticalConsoleMenu held
                            && held.containerId == menu && held.stillValid(player)) {
                        held.console().ifPresent(console -> console.fireFamily(player, token, family));
                    }
                } finally {
                    QUEUED.remove(player.getUUID());
                }
            });
        });
    }
}

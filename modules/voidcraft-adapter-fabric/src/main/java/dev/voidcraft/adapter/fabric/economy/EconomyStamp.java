package dev.voidcraft.adapter.fabric.economy;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * The sequence number of the last economy transaction that changed this player's inventory, kept in the player's own
 * saved data (a persistent attachment, copied across death) so that whatever their save file says about their
 * inventory, it says about their transactions too (ADR-0196).
 */
public final class EconomyStamp {

    /** The attachment's id. */
    public static final ResourceLocation ID = new ResourceLocation("voidcraft", "economy_stamp");

    private static volatile AttachmentType<Long> type;

    private EconomyStamp() {
    }

    /** Registers the attachment. Call once from the mod initializer. */
    public static synchronized void register() {
        if (type == null) {
            type = AttachmentRegistry.<Long>builder().persistent(Codec.LONG).copyOnDeath().buildAndRegister(ID);
        }
    }

    /** @return the stamp the player's data carries, 0 when none */
    public static long of(ServerPlayer player) {
        Long value = player.getAttached(type());
        return value == null ? 0 : value;
    }

    /** Sets the player's stamp; written with their data at the next save. */
    public static void set(ServerPlayer player, long seq) {
        player.setAttached(type(), seq);
    }

    private static AttachmentType<Long> type() {
        AttachmentType<Long> registered = type;
        if (registered == null) {
            throw new IllegalStateException("the economy stamp attachment is not registered");
        }
        return registered;
    }
}

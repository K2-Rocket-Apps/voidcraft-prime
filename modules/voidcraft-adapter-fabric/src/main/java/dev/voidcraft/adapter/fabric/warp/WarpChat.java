package dev.voidcraft.adapter.fabric.warp;

import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * The warp drive's chat lines (Issue #43, ADR-0171 D7): what the drive did, told to one player, prefixed so a crew can
 * tell it from other chat. The text alternative to the HUD's warp strip.
 */
public final class WarpChat {

    private WarpChat() {
    }

    /**
     * @param player who is told
     * @param text the line
     */
    public static void tell(ServerPlayer player, String text) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(text, "text");
        player.sendSystemMessage(Component.literal("[WARP] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE)));
    }
}

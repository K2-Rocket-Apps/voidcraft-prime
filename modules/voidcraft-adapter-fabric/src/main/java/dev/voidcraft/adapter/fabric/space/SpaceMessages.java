package dev.voidcraft.adapter.fabric.space;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * What a player is told when the server records a discovery (Issue #38 slice 3, ADR-0109 D9).
 *
 * <p>It is one modest line on the action bar, not chat: the player has just entered something they could not see, and
 * what they feel is the push; the line only says what it is. The sky draws the discovered field as a glow from then
 * on. Whether there is a message at all is the runtime's decision; this class only knows how to show it, and lives
 * here because {@code voidcraft-bootstrap} may not touch {@code net.minecraft.network}.
 */
public final class SpaceMessages {

    private SpaceMessages() {
    }

    /**
     * @param player who has just entered an ion current's field for the first time
     */
    public static void ionCurrentEntered(ServerPlayer player) {
        player.displayClientMessage(Component.translatable("voidcraft.space.ion_current"), true);
    }
}

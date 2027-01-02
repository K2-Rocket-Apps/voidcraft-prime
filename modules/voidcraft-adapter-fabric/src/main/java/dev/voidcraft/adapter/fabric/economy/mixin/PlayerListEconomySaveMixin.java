package dev.voidcraft.adapter.fabric.economy.mixin;

import dev.voidcraft.adapter.fabric.economy.EconomySaves;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** ADR-0196: lets the economy save one player's data right after a trade, without saving everyone. */
@Mixin(PlayerList.class)
public abstract class PlayerListEconomySaveMixin implements EconomySaves.PlayerSaver {

    @Shadow
    protected abstract void save(ServerPlayer player);

    @Override
    public void voidcraft$saveOne(ServerPlayer player) {
        save(player);
    }
}

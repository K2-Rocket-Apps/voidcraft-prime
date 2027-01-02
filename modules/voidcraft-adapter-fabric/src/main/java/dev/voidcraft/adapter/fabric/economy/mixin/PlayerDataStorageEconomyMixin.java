package dev.voidcraft.adapter.fabric.economy.mixin;

import dev.voidcraft.adapter.fabric.economy.EconomySaves;
import java.io.File;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0196: every time a player's file is written (autosave, logout, shutdown, or the economy's own save right after
 * a trade), the economy reads back which stamp the file on disk now carries and settles the trade it covers. Vanilla
 * catches and logs a failed save, and its file replace gives up quietly, so this runs only once the replace has been
 * called and then trusts nothing but the file it reads back.
 */
@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageEconomyMixin {

    @Shadow
    @Final
    private File playerDir;

    @Inject(method = "save", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/Util;safeReplaceFile(Ljava/io/File;Ljava/io/File;Ljava/io/File;)V",
            shift = At.Shift.AFTER))
    private void voidcraft$economyWritten(Player player, CallbackInfo ci) {
        EconomySaves.afterWrite(player.getUUID(), new File(playerDir, player.getStringUUID() + ".dat").toPath());
    }
}

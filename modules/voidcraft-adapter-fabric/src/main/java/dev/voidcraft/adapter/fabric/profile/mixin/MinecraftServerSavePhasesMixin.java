package dev.voidcraft.adapter.fabric.profile.mixin;

import dev.voidcraft.adapter.fabric.profile.SavePhases;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Marks the start of a save, the end of its players' part and of {@code level.dat} ({@link SavePhases}). */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerSavePhasesMixin {

    @Inject(method = "saveEverything", at = @At("HEAD"))
    private void voidcraft$saveStarts(boolean suppressLog, boolean flush, boolean forced,
            CallbackInfoReturnable<Boolean> answer) {
        SavePhases.reached("after-levels");
    }

    @Inject(method = "saveEverything", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;saveAll()V", shift = At.Shift.AFTER))
    private void voidcraft$playersSaved(boolean suppressLog, boolean flush, boolean forced,
            CallbackInfoReturnable<Boolean> answer) {
        SavePhases.reached("save-players");
    }

    @Inject(method = "saveAllChunks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/"
            + "LevelStorageSource$LevelStorageAccess;saveDataTag(Lnet/minecraft/core/RegistryAccess;"
            + "Lnet/minecraft/world/level/storage/WorldData;Lnet/minecraft/nbt/CompoundTag;)V",
            shift = At.Shift.AFTER))
    private void voidcraft$levelDatSaved(boolean suppressLog, boolean flush, boolean forced,
            CallbackInfoReturnable<Boolean> answer) {
        SavePhases.reached("save-level-dat");
    }
}

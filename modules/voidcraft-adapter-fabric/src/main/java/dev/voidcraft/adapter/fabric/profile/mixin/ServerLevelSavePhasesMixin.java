package dev.voidcraft.adapter.fabric.profile.mixin;

import dev.voidcraft.adapter.fabric.profile.SavePhases;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProgressListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Marks the end of each part of one level's save ({@link SavePhases}): its saved data (every {@code SavedData} of the
 * level, Valkyrien Skies' ship data among them), its chunks, and its entities.
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelSavePhasesMixin {

    @Inject(method = "save", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;saveLevelData()V", shift = At.Shift.AFTER))
    private void voidcraft$dataSaved(ProgressListener progress, boolean flush, boolean skip, CallbackInfo info) {
        voidcraft$reached("save-data ");
    }

    @Inject(method = "save", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerChunkCache;save(Z)V", shift = At.Shift.AFTER))
    private void voidcraft$chunksSaved(ProgressListener progress, boolean flush, boolean skip, CallbackInfo info) {
        voidcraft$reached("save-chunks ");
    }

    @Inject(method = "save", at = {
        @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;autoSave()V",
                shift = At.Shift.AFTER),
        @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;saveAll()V",
                shift = At.Shift.AFTER)})
    private void voidcraft$entitiesSaved(ProgressListener progress, boolean flush, boolean skip, CallbackInfo info) {
        voidcraft$reached("save-entities ");
    }

    private void voidcraft$reached(String part) {
        if (SavePhases.listening()) {
            SavePhases.reached(part + ((ServerLevel) (Object) this).dimension().location());
        }
    }
}

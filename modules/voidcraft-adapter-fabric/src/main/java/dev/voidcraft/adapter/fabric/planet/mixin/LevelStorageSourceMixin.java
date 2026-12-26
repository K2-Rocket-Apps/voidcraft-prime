package dev.voidcraft.adapter.fabric.planet.mixin;

import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Both access factories directly construct an access/lock. Inspect before either factory can write to the save. */
@Mixin(LevelStorageSource.class)
abstract class LevelStorageSourceMixin {
    @Shadow public abstract Path getBaseDir();

    @Inject(method = {"validateAndCreateAccess", "createAccess"}, at = @At("HEAD"), require = 2)
    private void voidcraft$inspectPlanetRecovery(String levelId,
            CallbackInfoReturnable<LevelStorageSource.LevelStorageAccess> callback) throws IOException {
        // This is the pinned LevelStorageSource.getLevelPath calculation, without acquiring an access.
        PlanetWorldAccess.GLOBAL.beforeAccess(getBaseDir().resolve(levelId));
    }
}

package dev.voidcraft.adapter.fabric.planet.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import net.minecraft.server.Main;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The resolved name includes --world as well as the fallback from server.properties. */
@Mixin(Main.class)
abstract class ServerWorldChoiceMixin {
    @Inject(method = "main", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/LevelStorageSource;validateAndCreateAccess("
                    + "Ljava/lang/String;)Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;"))
    private static void voidcraft$checkWorld(String[] arguments, CallbackInfo callback,
            @Local LevelStorageSource source, @Local String levelId) {
        var refusal = PlanetWorldAccess.GLOBAL.refusal(source.getBaseDir().resolve(levelId));
        if (refusal.isPresent()) {
            LoggerFactory.getLogger("Voidcraft").error("Cannot open this world. {}", refusal.orElseThrow());
            callback.cancel();
        }
    }
}

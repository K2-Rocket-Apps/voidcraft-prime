package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Both new and existing world flows return to the menu if the selected save has no access. */
@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
    @Shadow @Final private Minecraft minecraft;

    @WrapOperation(method = "createWorldAccess", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/LevelStorageSource;validateAndCreateAccess("
                    + "Ljava/lang/String;)Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;"))
    private LevelStorageSource.LevelStorageAccess voidcraft$worldChoice(LevelStorageSource source, String name,
            Operation<LevelStorageSource.LevelStorageAccess> open) {
        try {
            return open.call(source, name);
        } catch (PlanetWorldAccess.Refused refusal) {
            Screen previous = minecraft.screen;
            minecraft.setScreen(new AlertScreen(() -> minecraft.setScreen(previous),
                    Component.literal("Cannot open this world"), Component.literal(refusal.getMessage())));
            return null;
        }
    }
}

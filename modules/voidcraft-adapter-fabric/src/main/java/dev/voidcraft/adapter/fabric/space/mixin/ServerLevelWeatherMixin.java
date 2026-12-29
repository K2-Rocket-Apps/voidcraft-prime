package dev.voidcraft.adapter.fabric.space.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.model.planet.WorldWeather;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps weather in the worlds that have it ({@link WorldWeather}). Minecraft keeps one weather for the whole server:
 *
 * <ul>
 *   <li>Every world starts with it, and a world with no sky light never lets go of it, so a server started in rain left
 *       {@code voidcraft:space} raining for good. Space, Luna and Mars now start dry.</li>
 *   <li>Every world with sky light follows it, so Luna and Mars stormed with Earth and gathered snow blocks. Their
 *       weather cycle no longer runs. It only read the shared weather there, so Earth's own is not touched.</li>
 *   <li>Rain starting or stopping in one world was sent to every player on the server. It now goes to the players in
 *       that world; a player who arrives later is sent the weather on arrival, as before.</li>
 * </ul>
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelWeatherMixin {

    private boolean voidcraft$hasWeather() {
        ResourceLocation id = ((ServerLevel) (Object) this).dimension().location();
        return WorldWeather.hasWeather(new DimensionKey(id.getNamespace(), id.getPath()));
    }

    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;prepareWeather()V"))
    private void voidcraft$startDry(ServerLevel level, Operation<Void> original) {
        if (voidcraft$hasWeather()) {
            original.call(level);
        }
    }

    @Inject(method = "advanceWeatherCycle", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noWeatherHere(CallbackInfo callback) {
        if (!voidcraft$hasWeather()) {
            callback.cancel();
        }
    }

    @WrapOperation(method = "advanceWeatherCycle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastAll(Lnet/minecraft/network/protocol/Packet;)V"))
    private void voidcraft$tellThisWorldOnly(PlayerList players, Packet<?> packet, Operation<Void> original) {
        players.broadcastAll(packet, ((ServerLevel) (Object) this).dimension());
    }
}

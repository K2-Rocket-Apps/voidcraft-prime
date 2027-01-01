package dev.voidcraft.adapter.fabric.gravity.mixin;

import dev.voidcraft.adapter.fabric.gravity.HeldCrewTravel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla's movement off the server's copy of a player a ship's field holds ({@link HeldCrewTravel}). */
@Mixin(Player.class)
public abstract class PlayerHeldCrewTravelMixin {

    @Unique
    private final HeldCrewTravel voidcraft$heldTravel = new HeldCrewTravel();

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void voidcraft$heldCrewStandOnTheirDeck(Vec3 input, CallbackInfo callback) {
        if ((Object) this instanceof ServerPlayer player && voidcraft$heldTravel.travel(player)) {
            callback.cancel();
        }
    }
}

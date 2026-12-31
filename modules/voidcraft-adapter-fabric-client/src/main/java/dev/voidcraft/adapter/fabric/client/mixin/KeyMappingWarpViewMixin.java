package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the Warp camera is open, a key the view holds is neither pressed nor held: the keyboard's and the mouse's
 * presses ({@code click}, {@code set}) and the resynchronisation a closing screen makes ({@code setAll}) all stop here.
 * A key let go is always let go, so nothing is left held when the view closes, and since no press was counted while it
 * was open, none fires then. Every player, seat and ship control reads these bindings, so they all stand down at once.
 */
@Mixin(KeyMapping.class)
public abstract class KeyMappingWarpViewMixin {
    @Shadow @Final private static Map<InputConstants.Key, KeyMapping> MAP;

    @Inject(method = "click", at = @At("HEAD"), cancellable = true)
    private static void voidcraft$noPressFromTheWarpView(InputConstants.Key key, CallbackInfo callback) {
        KeyMapping mapping = MAP.get(key);
        if (mapping != null && WarpInputGate.blocks(mapping)) {
            callback.cancel();
        }
    }

    @Inject(method = "set", at = @At("HEAD"), cancellable = true)
    private static void voidcraft$noHoldFromTheWarpView(InputConstants.Key key, boolean held,
            CallbackInfo callback) {
        KeyMapping mapping = MAP.get(key);
        // Entering here rather than at setDown keeps a toggled sneak or sprint from being flipped from the view too.
        if (held && mapping != null && WarpInputGate.blocks(mapping)) {
            callback.cancel();
        }
    }

    @Inject(method = "setAll", at = @At("HEAD"), cancellable = true)
    private static void voidcraft$noResyncUnderTheWarpView(CallbackInfo callback) {
        // Chat or the pause menu closing over the view would otherwise press every key still physically down.
        if (WarpInputGate.holds()) {
            callback.cancel();
        }
    }
}

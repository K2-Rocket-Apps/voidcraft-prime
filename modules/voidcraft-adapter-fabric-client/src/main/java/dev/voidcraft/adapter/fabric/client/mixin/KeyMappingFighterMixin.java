package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import java.util.Map;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flight mappings poll keys while seated, leaving vanilla's event mapping intact even after rebinding. */
@Mixin(KeyMapping.class)
public abstract class KeyMappingFighterMixin {
    @Shadow @Final private static Map<String, KeyMapping> ALL;
    @Shadow @Final private static Map<InputConstants.Key, KeyMapping> MAP;

    @Inject(method = "resetMapping", at = @At("TAIL"))
    private static void voidcraft$preserveOrdinaryKeys(CallbackInfo callback) {
        for (KeyMapping mapping : ALL.values()) {
            if (!mapping.getName().startsWith(FighterFlightInput.PREFIX)) {
                MAP.put(KeyBindingHelper.getBoundKeyOf(mapping), mapping);
            }
        }
    }
}

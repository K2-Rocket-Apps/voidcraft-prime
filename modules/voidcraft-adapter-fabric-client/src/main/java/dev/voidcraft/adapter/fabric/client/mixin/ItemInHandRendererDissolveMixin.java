package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.transporter.DissolveBufferSource;
import dev.voidcraft.adapter.fabric.client.transporter.TransportEffects;
import java.util.Optional;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Plan section 14.4: in first person, a passenger's own hands and held item dissolve with them, through the same
 * buffer source as the body. Hands are drawn from the eye, so the body they dissolve along is placed under it. It runs
 * before the handheld phaser's own draw (priority 900), which then draws into the wrapped source and dissolves too.
 */
@Mixin(value = ItemInHandRenderer.class, priority = 900)
public abstract class ItemInHandRendererDissolveMixin {

    @Unique
    private static final ThreadLocal<Boolean> VOIDCRAFT$WRAPPING = ThreadLocal.withInitial(() -> false);

    @Shadow
    private void renderArmWithItem(AbstractClientPlayer player, float partialTick, float pitch, InteractionHand hand,
            float swingProgress, ItemStack stack, float equipProgress, PoseStack poses, MultiBufferSource buffers,
            int light) {
    }

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void voidcraft$dissolveHands(AbstractClientPlayer player, float partialTick, float pitch,
            InteractionHand hand, float swingProgress, ItemStack stack, float equipProgress, PoseStack poses,
            MultiBufferSource buffers, int light, CallbackInfo callback) {
        if (player == null || VOIDCRAFT$WRAPPING.get()
                || !dev.voidcraft.adapter.fabric.client.transporter.TransporterSettingsHolder.get().firstPerson()) {
            return;
        }
        Optional<TransportEffects.Dissolve> dissolve = TransportEffects.dissolveOf(player.getUUID(), partialTick);
        if (dissolve.isEmpty() || !DissolveBufferSource.needed(dissolve.get())) {
            return;
        }
        callback.cancel();
        DissolveBufferSource wrapped = DissolveBufferSource.begin(dissolve.get(), poses.last().pose(),
                new Vector3d(0.0, -player.getEyeHeight(), 0.0), player.getBbHeight(), null);
        VOIDCRAFT$WRAPPING.set(true);
        try {
            renderArmWithItem(player, partialTick, pitch, hand, swingProgress, stack, equipProgress, poses, wrapped,
                    light);
        } finally {
            VOIDCRAFT$WRAPPING.set(false);
            wrapped.finish();
        }
    }
}

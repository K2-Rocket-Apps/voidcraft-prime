package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.client.scenario.ScenarioCaptionClient;
import dev.voidcraft.adapter.fabric.client.warp.WarpCamera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #505 (ADR-0135 Amendment 3, B6): the chat log is not drawn over the holographic Tactical console's View page,
 * where it would lie across the view and the console's own read-outs. It is only hidden: every line is still there
 * when the console closes or another page is shown.
 */
@Mixin(ChatComponent.class)
public abstract class ChatComponentTacticalViewMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noChatOverTheView(GuiGraphics graphics, int tickCount, int mouseX, int mouseY,
            CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        // The Movie has a scenario's words on its own picture. Without one, and when the chat is opened, it is shown.
        if (TacticalHoloScreen.showsView(client.screen) || WarpCamera.on() && client.screen == null
                && ScenarioCaptionClient.captions().speaks(System.nanoTime())) {
            callback.cancel();
        }
    }
}

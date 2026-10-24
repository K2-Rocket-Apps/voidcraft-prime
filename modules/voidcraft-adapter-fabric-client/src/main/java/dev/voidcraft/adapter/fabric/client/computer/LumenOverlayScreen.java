package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Lumen's conversation over whatever the player was doing (ADR-0136 D8): from the deck, or over any console or chair
 * without closing it. Over a console it replaces the console's screen on the client only, as the Helm's chat line does
 * (Issue #283): no close packet is sent, so the server keeps the console's menu, seat and lease, and the console comes
 * back when the overlay closes.
 */
public final class LumenOverlayScreen extends Screen {

    private final @Nullable Screen returnTo;
    private LumenChatPanel chat;

    /**
     * @param returnTo the console screen to go back to, or null for the game
     */
    public LumenOverlayScreen(@Nullable Screen returnTo) {
        super(Component.translatable("screen.voidcraft.lumen.title"));
        this.returnTo = returnTo;
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(width - 24, 420);
        int panelHeight = Math.min(height - 24, 260);
        int left = (width - panelWidth) / 2;
        int top = (height - panelHeight) / 2;
        chat = new LumenChatPanel(font);
        chat.layout(left, top, panelWidth, panelHeight - 24);
        addRenderableWidget(chat.input());
        setInitialFocus(chat.input());
        int third = (panelWidth - 8) / 3;
        int keyY = top + panelHeight - 20;
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen.settings"),
                button -> LumenScreens.openSettings(this)).bounds(left, keyY, third, 18).build());
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen.clear"),
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.clearHistory()))
                .bounds(left + third + 4, keyY, third, 18).build());
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen.cancel"),
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.cancel()))
                .accent(0xFF8A65).bounds(left + 2 * (third + 4), keyY, third, 18).build());
        LumenClient.get().touch();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        chat.render(graphics, LumenScreens.statusLine());
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            chat.submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        return chat.mouseScrolled(mouseX, mouseY, delta) || super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(returnTo);
        }
    }

    @Override
    public boolean isPauseScreen() {
        // A ship in a fight keeps flying while its crew talks to the computer, single-player included.
        return false;
    }
}

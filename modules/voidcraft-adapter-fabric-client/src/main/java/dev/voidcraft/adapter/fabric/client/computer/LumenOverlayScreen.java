package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.lumen.ui.StationLayout;
import dev.voidcraft.client.menu.Box;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Lumen's conversation over whatever the player was doing (ADR-0136 D8, Issue #526): from the deck, or over any console
 * or chair without closing it. The same conversation as the Computer Station's, in a smaller panel with the same
 * header. Over a console it replaces the console's screen on the client only, as the Helm's chat line does (Issue
 * #283): no close packet is sent, so the server keeps the console's menu, seat and lease, and the console comes back
 * when the overlay closes.
 */
public final class LumenOverlayScreen extends Screen implements AuditedScreen {

    private final @Nullable Screen returnTo;
    private StationLayout layout;
    private LumenChatPanel chat;
    private StationHeader header;
    private UiText text;

    /**
     * @param returnTo the console screen to go back to, or null for the game
     */
    public LumenOverlayScreen(@Nullable Screen returnTo) {
        super(Component.translatable("screen.voidcraft.lumen.title"));
        this.returnTo = returnTo;
    }

    @Override
    protected void init() {
        layout = StationLayout.overlay(width, height);
        text = new UiText(font);
        header = new StationHeader(font, layout);
        if (chat == null) {
            chat = new LumenChatPanel(font);
        }
        chat.layout(layout.conversation(), layout.input());
        addRenderableWidget(chat.input());
        setInitialFocus(chat.input());
        Box cancel = layout.cancel();
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen.cancel"),
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.cancel()))
                .accent(0xFF8A65).bounds(cancel.x(), cancel.y(), cancel.width(), cancel.height())
                .tooltip(Tooltip.create(Component.translatable("screen.voidcraft.lumen.cancel.tooltip"))).build());
        Box clear = layout.clear();
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen.clear"),
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.clearHistory()))
                .bounds(clear.x(), clear.y(), clear.width(), clear.height())
                .tooltip(Tooltip.create(Component.translatable("screen.voidcraft.lumen.clear.tooltip"))).build());
        LumenClient.get().touch();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        text.clear();
        Box panel = layout.panel();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, HoloChrome.CYAN), true);
        chat.render(graphics, text);
        header.render(graphics, text, LumenScreens.activity(chat.items()));
        super.render(graphics, mouseX, mouseY, partialTick);
        header.tooltip(this, mouseX, mouseY, text);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && chat.input().isFocused()) {
            chat.submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && chat.mouseClicked(mouseX, mouseY)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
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

    @Override
    public List<UiText.Run> drawnText() {
        return text == null ? List.of() : text.runs();
    }

    @Override
    public Box auditBounds() {
        return layout.panel();
    }
}

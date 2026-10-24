package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.bridge.ComputerStationMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Computer Station's screen (ADR-0136 D3, ADR-0137 D3): Lumen's conversation on the left, the ship's consoles and
 * who has each on the right, and keys for Lumen's settings, clearing and cancelling. Everything on it works with no
 * model configured: the input takes typed tool commands, and the console panel takes and hands back consoles.
 *
 * <p>Open as long as the menu is: closing it closes the station's session, and with it every console the station took,
 * as standing up from any console does.
 */
public final class ComputerStationScreen extends AbstractContainerScreen<ComputerStationMenu> {

    private static final int MARGIN = 12;

    private LumenChatPanel chat;
    private ComputerControlPanel consoles;

    /**
     * @param menu the station's menu
     * @param inventory the player's inventory
     * @param title the screen's title
     */
    public ComputerStationScreen(ComputerStationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        this.imageWidth = Math.max(320, width - 2 * MARGIN);
        this.imageHeight = Math.max(200, height - 2 * MARGIN);
        super.init();
        this.leftPos = (width - imageWidth) / 2;
        this.topPos = (height - imageHeight) / 2;
        int keysHeight = 22;
        int consolesWidth = Math.max(150, Math.min(220, imageWidth / 3));
        int chatWidth = imageWidth - consolesWidth - 6;
        chat = new LumenChatPanel(font);
        chat.layout(leftPos, topPos, chatWidth, imageHeight);
        consoles = new ComputerControlPanel(font);
        consoles.layout(leftPos + chatWidth + 6, topPos, consolesWidth, imageHeight - keysHeight - 4);
        addRenderableWidget(chat.input());
        setInitialFocus(chat.input());
        int keyY = topPos + imageHeight - keysHeight;
        int keyX = leftPos + chatWidth + 6;
        int third = (consolesWidth - 8) / 3;
        addRenderableWidget(key("screen.voidcraft.lumen.settings", button -> LumenScreens.openSettings(this))
                .bounds(keyX, keyY, third, 18).build());
        addRenderableWidget(key("screen.voidcraft.lumen.clear",
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.clearHistory()))
                .bounds(keyX + third + 4, keyY, third, 18).build());
        addRenderableWidget(key("screen.voidcraft.lumen.cancel",
                button -> LumenClient.get().controller().ifPresent(lumen -> lumen.cancel()))
                .accent(0xFF8A65).bounds(keyX + 2 * (third + 4), keyY, third, 18).build());
        LumenClient.get().touch();
    }

    private static HoloButton.Builder key(String label, Button.OnPress onPress) {
        return HoloButton.holo(Component.translatable(label), onPress);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        consoles.tick();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Each panel draws its own glass.
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The panels carry their own headings.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        chat.render(graphics, LumenScreens.statusLine());
        consoles.render(graphics, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
        HoloChrome.rule(graphics, leftPos + 8, topPos + 17, Math.max(10, imageWidth / 3), HoloChrome.CYAN);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && consoles.mouseClicked(mouseX, mouseY)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        return chat.mouseScrolled(mouseX, mouseY, delta) || super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            chat.submit();
            return true;
        }
        if (keyCode != GLFW.GLFW_KEY_ESCAPE && chat.input().isFocused()) {
            // Typing must not trigger the inventory key or any other screen key.
            chat.input().keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}

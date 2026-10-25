package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.bridge.ComputerStationMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.lumen.ui.StationLayout;
import dev.voidcraft.client.menu.Box;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Computer Station's screen (ADR-0136 D3, ADR-0137 D3, Issue #526): the ship's computer terminal. A header with the
 * computer's identity and status and what it is doing now, the conversation as the main area, the input line, and the
 * ship's consoles in a panel the header's key folds away.
 *
 * <p>It is for using Lumen, not for setting it up: there is no settings form here. Where answers come from, keys,
 * downloads and voices are chosen in the Voidcraft menu, from the title screen or the pause menu, and the station says
 * so while Lumen's AI is off. Everything on it works with no model configured: the input takes typed tool commands, and
 * the console panel takes and hands back consoles.
 *
 * <p>Open as long as the menu is: closing it closes the station's session, and with it every console the station took,
 * as standing up from any console does.
 */
public final class ComputerStationScreen extends AbstractContainerScreen<ComputerStationMenu> implements AuditedScreen {

    /** Whether the player opened or folded the consoles panel this session; null until they choose. */
    private static Boolean consolesChoice;

    private StationLayout layout;
    private LumenChatPanel chat;
    private ComputerControlPanel consoles;
    private UiText text;
    private StationHeader header;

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

    private boolean consolesOpen() {
        return consolesChoice != null ? consolesChoice : StationLayout.consolesOpenByDefault(width);
    }

    @Override
    protected void init() {
        layout = StationLayout.station(width, height, consolesOpen());
        this.imageWidth = layout.panel().width();
        this.imageHeight = layout.panel().height();
        super.init();
        this.leftPos = layout.panel().x();
        this.topPos = layout.panel().y();
        text = new UiText(font);
        header = new StationHeader(font, layout);
        if (chat == null) {
            chat = new LumenChatPanel(font);
        }
        chat.layout(layout.conversation(), layout.input());
        if (consoles == null) {
            consoles = new ComputerControlPanel(font);
        }
        layout.consoles().ifPresent(consoles::layout);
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
        layout.consolesKey().ifPresent(key -> addRenderableWidget(HoloButton.holo(Component.translatable(
                consolesOpen() ? "screen.voidcraft.computer.consoles_fold" : "screen.voidcraft.computer.consoles_open"),
                button -> {
                    consolesChoice = !consolesOpen();
                    rebuildWidgets();
                }).bounds(key.x(), key.y(), key.width(), key.height())
                .tooltip(Tooltip.create(Component.translatable("screen.voidcraft.computer.consoles.tooltip")))
                .build().selected(consolesOpen())));
        LumenClient.get().touch();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        consoles.tick();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // The panel and its parts are drawn in render, under the widgets.
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The header carries the station's identity.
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
        if (layout.consoles().isPresent()) {
            consoles.render(graphics, mouseX, mouseY, text);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        header.tooltip(this, mouseX, mouseY, text);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && layout.consoles().isPresent() && consoles.mouseClicked(mouseX, mouseY)) {
            return true;
        }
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
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && chat.input().isFocused()) {
            chat.submit();
            return true;
        }
        if (keyCode != GLFW.GLFW_KEY_ESCAPE && keyCode != GLFW.GLFW_KEY_TAB && chat.input().isFocused()) {
            // Typing must not trigger the inventory key or any other screen key.
            chat.input().keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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

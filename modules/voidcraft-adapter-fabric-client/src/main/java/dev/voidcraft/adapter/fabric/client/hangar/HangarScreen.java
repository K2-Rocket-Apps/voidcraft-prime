package dev.voidcraft.adapter.fabric.client.hangar;

import dev.voidcraft.adapter.fabric.hangar.HangarMenu;
import dev.voidcraft.client.hangar.HangarPanelLayout;
import dev.voidcraft.model.hangar.HangarAction;
import dev.voidcraft.model.hangar.HangarBayState;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A hangar console's panel (ADR-0076): the bay's name, its live state, the server's status lines as
 * of opening, and one button per action the bay offers.
 *
 * <p>A press only tells the server which listed action was chosen. Whether it goes is the server's;
 * a refusal or an acceptance comes back as the message above the hotbar, and the launch or recovery
 * itself reports in chat as it runs. A button is enabled only while the bay's live state could take
 * it, which is a courtesy: the server refuses a press the state cannot take either way.
 */
public final class HangarScreen extends AbstractContainerScreen<HangarMenu> {

    private static final int BORDER = 0xFFFFB02E;
    private static final int FILL = 0xE0141414;
    private static final int TEXT = 0xFFF1EDE4;
    private static final int DIM = 0xFFB8B2A6;
    private static final int STATE = 0xFF60D678;

    private final List<Button> actionButtons = new ArrayList<>();
    private HangarPanelLayout layout;

    public HangarScreen(HangarMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        List<Integer> lineWidths = menu.panel().lines().stream().map(font::width).toList();
        List<Integer> labelWidths = menu.panel().actions().stream()
                .map(action -> font.width(Component.translatable(action.translationKey()))).toList();
        layout = HangarPanelLayout.of(font.width(menu.panel().bay()), lineWidths, labelWidths);
        imageWidth = layout.width();
        imageHeight = layout.height();
        super.init();
        actionButtons.clear();
        List<HangarAction> actions = menu.panel().actions();
        for (int i = 0; i < actions.size(); i++) {
            int index = i;
            HangarPanelLayout.Rect rect = layout.buttons().get(i);
            actionButtons.add(addRenderableWidget(Button.builder(
                            Component.translatable(actions.get(i).translationKey()), pressed -> choose(index))
                    .bounds(leftPos + rect.x(), topPos + rect.y(), rect.width(), rect.height())
                    .build()));
        }
        updateButtons();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateButtons();
    }

    private void updateButtons() {
        HangarBayState state = menu.liveState();
        List<HangarAction> actions = menu.panel().actions();
        for (int i = 0; i < actionButtons.size(); i++) {
            HangarAction action = actions.get(i);
            actionButtons.get(i).active = action.launches() ? state == HangarBayState.DOCKED
                    : state == HangarBayState.OUT;
        }
    }

    private void choose(int index) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, index);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, FILL);
        graphics.renderOutline(leftPos, topPos, imageWidth, imageHeight, BORDER);
        int x = leftPos + HangarPanelLayout.PADDING;
        graphics.drawString(font, menu.panel().bay(), x, topPos + layout.titleY(), TEXT, false);
        graphics.drawString(font, Component.translatable("voidcraft.hangar.state_line",
                        Component.translatable(menu.liveState().translationKey())), x, topPos + layout.stateY(), STATE,
                false);
        List<String> lines = menu.panel().lines();
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i), x, topPos + layout.lineYs().get(i), DIM, false);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // Drawn in renderBg, from the layout.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}

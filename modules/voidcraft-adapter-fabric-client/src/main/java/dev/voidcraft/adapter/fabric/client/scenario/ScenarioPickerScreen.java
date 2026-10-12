package dev.voidcraft.adapter.fabric.client.scenario;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioPickerMenu;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioPickerSession;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;

/**
 * The ship picker (ADR-0074): one card per ship the scenario offers, the default selected, and
 * Launch and Cancel. Selecting is local; Launch sends the one choice the server asked for.
 */
public final class ScenarioPickerScreen extends AbstractContainerScreen<ScenarioPickerMenu> {

    static final int WIDTH = 320;
    static final int CARD_HEIGHT = 46;
    static final int HEADER = 30;
    static final int FOOTER = 30;
    private static final int BORDER = 0xFF5FA8D3;
    private static final int CARD_SELECTED = 0x30FFB02E;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    private static final int ACCENT = 0xFFFFB02E;

    private final List<Button> cards = new ArrayList<>();
    private int selected;

    public ScenarioPickerScreen(ScenarioPickerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = WIDTH;
        this.imageHeight = HEADER + menu.options().size() * (CARD_HEIGHT + 4) + FOOTER;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        cards.clear();
        List<ScenarioPickerMenu.Option> options = menu.options();
        for (int i = 0; i < options.size(); i++) {
            int index = i;
            // The card itself is the selection target; its text is drawn in renderBg over it.
            Button card = Button.builder(Component.empty(), pressed -> selected = index)
                    .bounds(leftPos + 8, topPos + HEADER + i * (CARD_HEIGHT + 4), WIDTH - 16, CARD_HEIGHT)
                    .build();
            card.setAlpha(0.0f);
            cards.add(addRenderableWidget(card));
        }
        int footer = topPos + imageHeight - 24;
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.scenario_picker.launch"),
                pressed -> press(selected)).bounds(leftPos + WIDTH - 8 - 100, footer, 100, 18).build());
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.cancel"),
                pressed -> press(ScenarioPickerSession.CANCEL_BUTTON)).bounds(leftPos + 8, footer, 80, 18).build());
    }

    private void press(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        HoloChrome.panel(graphics, leftPos, topPos, WIDTH, imageHeight, BORDER);
        graphics.drawString(font, Component.translatable("screen.voidcraft.scenario_picker.heading", menu.title()),
                leftPos + 8, topPos + 8, TEXT, false);
        graphics.drawString(font, Component.translatable("screen.voidcraft.scenario_picker.hint"),
                leftPos + 8, topPos + 18, DIM, false);
        List<ScenarioPickerMenu.Option> options = menu.options();
        for (int i = 0; i < options.size(); i++) {
            int x = leftPos + 8;
            int y = topPos + HEADER + i * (CARD_HEIGHT + 4);
            boolean chosen = i == selected;
            HoloChrome.card(graphics, font, x, y, WIDTH - 16, CARD_HEIGHT, null, (chosen ? ACCENT : BORDER) & 0xFFFFFF);
            if (chosen) {
                graphics.fill(x + 1, y + 1, x + WIDTH - 17, y + CARD_HEIGHT - 1, CARD_SELECTED);
            }
            ScenarioPickerMenu.Option option = options.get(i);
            Component name = i == 0
                    ? Component.translatable("screen.voidcraft.scenario_picker.default", option.name())
                    : Component.literal(option.name());
            graphics.drawString(font, name, x + 6, y + 5, chosen ? ACCENT : TEXT, false);
            List<FormattedCharSequence> lines = font.split(Component.literal(option.description()), WIDTH - 30);
            for (int line = 0; line < Math.min(3, lines.size()); line++) {
                graphics.drawString(font, lines.get(line), x + 6, y + 16 + line * 9, DIM, false);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // Drawn in renderBg.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}

package dev.voidcraft.adapter.fabric.client.transit;

import dev.voidcraft.adapter.fabric.transit.TurboliftMenu;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A turbolift car's panel (Issue #281): which deck the car is on, and one button per stop, grouped
 * by deck in the order a crew member reads a lift panel — deck 1 at the top.
 *
 * <p>A press only tells the server which listed stop was chosen. Whether the car goes, and where the
 * rider ends up, is the server's; a refusal comes back as the message above the hotbar, and the
 * panel stays open to choose again.
 */
public final class TurboliftScreen extends AbstractContainerScreen<TurboliftMenu> {

    static final int WIDTH = 260;
    static final int ROWS = 12;
    static final int COLUMNS = 2;
    static final int PER_PAGE = ROWS * COLUMNS;
    static final int BUTTON_WIDTH = 118;
    static final int BUTTON_HEIGHT = 16;
    static final int HEADER = 34;
    static final int HEIGHT = HEADER + ROWS * (BUTTON_HEIGHT + 2) + 30;
    private static final int BORDER = 0xFF5FA8D3;
    private static final int FILL = 0xE0101820;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    private static final int HERE = 0xFFFFB02E;

    private final List<Button> stopButtons = new ArrayList<>();
    private int page;
    private Button previous;
    private Button next;

    public TurboliftScreen(TurboliftMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = WIDTH;
        this.imageHeight = HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        this.page = menu.stops().indexOf(menu.here()) / PER_PAGE;
    }

    /** @return how many pages the stops fill */
    int pages() {
        return Math.max(1, (menu.stops().size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Override
    protected void init() {
        super.init();
        stopButtons.clear();
        List<TurboliftStop> stops = menu.stops();
        int first = page * PER_PAGE;
        for (int slot = 0; slot < PER_PAGE && first + slot < stops.size(); slot++) {
            int index = first + slot;
            TurboliftStop stop = stops.get(index);
            int x = leftPos + 8 + (slot / ROWS) * (BUTTON_WIDTH + 8);
            int y = topPos + HEADER + (slot % ROWS) * (BUTTON_HEIGHT + 2);
            Button button = Button.builder(Component.literal(stop.label()), pressed -> choose(index))
                    .bounds(x, y, BUTTON_WIDTH, BUTTON_HEIGHT)
                    .build();
            button.active = !stop.equals(menu.here());
            stopButtons.add(addRenderableWidget(button));
        }
        int footer = topPos + HEIGHT - 22;
        previous = addRenderableWidget(Button.builder(Component.literal("◀"), pressed -> turn(-1))
                .bounds(leftPos + 8, footer, 20, BUTTON_HEIGHT).build());
        next = addRenderableWidget(Button.builder(Component.literal("▶"), pressed -> turn(1))
                .bounds(leftPos + WIDTH - 28, footer, 20, BUTTON_HEIGHT).build());
        previous.visible = pages() > 1;
        next.visible = pages() > 1;
        previous.active = page > 0;
        next.active = page < pages() - 1;
    }

    private void turn(int by) {
        page = Math.max(0, Math.min(pages() - 1, page + by));
        rebuildWidgets();
    }

    private void choose(int index) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, index);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + WIDTH, topPos + HEIGHT, FILL);
        graphics.renderOutline(leftPos, topPos, WIDTH, HEIGHT, BORDER);
        graphics.drawString(font, Component.translatable("screen.voidcraft.turbolift.title"), leftPos + 8,
                topPos + 8, TEXT, false);
        graphics.drawString(font, Component.translatable("voidcraft.turbolift.here", menu.here().label()),
                leftPos + 8, topPos + 20, HERE, false);
        if (pages() > 1) {
            Component pageLine = Component.translatable("voidcraft.turbolift.page", page + 1, pages());
            graphics.drawString(font, pageLine, leftPos + (WIDTH - font.width(pageLine)) / 2,
                    topPos + HEIGHT - 18, DIM, false);
        } else {
            Component hint = Component.translatable("voidcraft.turbolift.hint");
            graphics.drawString(font, hint, leftPos + (WIDTH - font.width(hint)) / 2, topPos + HEIGHT - 18, DIM,
                    false);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // Drawn in renderBg, with the car's own stop under the title.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}

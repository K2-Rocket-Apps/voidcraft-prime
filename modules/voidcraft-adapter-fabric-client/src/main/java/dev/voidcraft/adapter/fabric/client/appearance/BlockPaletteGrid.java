package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/**
 * The panel's block palette: a scrolling grid of block icons, like an inventory's, one click to choose.
 */
final class BlockPaletteGrid extends AbstractWidget {

    static final int SLOT = 18;
    private static final int SCROLLBAR = 4;

    private final Consumer<Block> onChoose;
    private List<Block> blocks = List.of();
    private Block chosen;
    private int scrollRow;
    private boolean dragging;

    BlockPaletteGrid(int x, int y, int width, int height, Consumer<Block> onChoose) {
        super(x, y, width, height, Component.translatable("voidcraft.appearance.palette"));
        this.onChoose = onChoose;
    }

    void setBlocks(List<Block> shown) {
        this.blocks = List.copyOf(shown);
        scrollRow = Math.max(0, Math.min(scrollRow, maxScroll()));
    }

    void setChosen(Block block) {
        this.chosen = block;
    }

    private int columns() {
        return Math.max(1, (getWidth() - SCROLLBAR - 2) / SLOT);
    }

    private int visibleRows() {
        return Math.max(1, getHeight() / SLOT);
    }

    private int rows() {
        return (blocks.size() + columns() - 1) / columns();
    }

    private int maxScroll() {
        return Math.max(0, rows() - visibleRows());
    }

    /**
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @return the block under the pointer, or null
     */
    Block blockAt(double mouseX, double mouseY) {
        if (!isMouseOver(mouseX, mouseY) || mouseX >= getX() + columns() * SLOT) {
            return null;
        }
        int column = (int) (mouseX - getX()) / SLOT;
        int row = (int) (mouseY - getY()) / SLOT + scrollRow;
        int index = row * columns() + column;
        return index >= 0 && index < blocks.size() ? blocks.get(index) : null;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (mouseX >= getX() + getWidth() - SCROLLBAR - 1) {
            dragging = true;
            scrollTo(mouseY);
            return;
        }
        Block block = blockAt(mouseX, mouseY);
        if (block != null) {
            chosen = block;
            onChoose.accept(block);
        }
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dragX, double dragY) {
        if (dragging) {
            scrollTo(mouseY);
        }
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        dragging = false;
    }

    private void scrollTo(double mouseY) {
        double fraction = (mouseY - getY()) / Math.max(1, getHeight());
        scrollRow = Math.max(0, Math.min(maxScroll(), (int) Math.round(fraction * maxScroll())));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isMouseOver(mouseX, mouseY)) {
            return false;
        }
        scrollRow = Math.max(0, Math.min(maxScroll(), scrollRow - (int) Math.signum(delta)));
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int columns = columns();
        int first = scrollRow * columns;
        int last = Math.min(blocks.size(), first + visibleRows() * columns);
        graphics.enableScissor(getX(), getY(), getX() + getWidth(), getY() + getHeight());
        for (int index = first; index < last; index++) {
            Block block = blocks.get(index);
            int slot = index - first;
            int x = getX() + (slot % columns) * SLOT;
            int y = getY() + (slot / columns) * SLOT;
            boolean hovered = mouseX >= x && mouseX < x + SLOT && mouseY >= y && mouseY < y + SLOT && isHovered();
            boolean isChosen = block == chosen;
            graphics.fill(x, y, x + SLOT - 1, y + SLOT - 1, HoloChrome.argb(isChosen ? 0x60 : hovered ? 0x40 : 0x18,
                    HoloChrome.CYAN));
            if (isChosen) {
                HoloChrome.outline(graphics, x, y, SLOT - 1, SLOT - 1, 2, 0xFFFFE08A);
            }
            graphics.renderItem(new ItemStack(block.asItem()), x + 1, y + 1);
        }
        graphics.disableScissor();
        int track = getX() + getWidth() - SCROLLBAR;
        graphics.fill(track, getY(), track + SCROLLBAR, getY() + getHeight(), HoloChrome.argb(0x30, HoloChrome.CYAN));
        if (maxScroll() > 0) {
            int thumb = Math.max(10, getHeight() * visibleRows() / Math.max(1, rows()));
            int top = getY() + (getHeight() - thumb) * scrollRow / maxScroll();
            graphics.fill(track, top, track + SCROLLBAR, top + thumb, HoloChrome.argb(0xC0, HoloChrome.CYAN));
        }
        if (blocks.isEmpty()) {
            Component none = Component.translatable("voidcraft.appearance.palette.empty");
            var font = net.minecraft.client.Minecraft.getInstance().font;
            graphics.drawString(font, none, getX() + 4, getY() + 4, 0xFF7F8C96, false);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("voidcraft.appearance.palette"));
    }
}

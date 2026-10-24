package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.HoloDropdownLayout;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * A choice of one of several, drawn as a console key ({@link HoloChrome#key}) with a chevron: pressed, it opens a
 * list of keys, one a choice, over everything else on the screen; a click on one chooses it, a click anywhere else
 * closes the list (ADR-0138's cast picker).
 *
 * <p>The list is drawn and clicked through its screen, which calls {@link #renderList} after everything else and
 * offers it a click with {@link #listClicked} before anything else, so it lies on top of the rows below it. From the
 * keyboard, Up and Down step the choice and Enter or Space open and close the list. A dropdown with one choice is
 * shown, unlit, and does not open.
 */
public final class HoloDropdown extends AbstractWidget {

    /** How far in front of the screen's other widgets the open list is drawn. */
    private static final float LIST_Z = 400.0f;

    private final List<Component> options;
    private final IntConsumer onChange;
    private int accentRgb = HoloChrome.CYAN;
    private int selected;
    private boolean open;

    /**
     * @param x left
     * @param y top
     * @param width width
     * @param height height, and each row's of the open list
     * @param options the choices, as each is labelled
     * @param selected the one chosen at first
     * @param onChange told the index of a choice the player makes
     */
    public HoloDropdown(int x, int y, int width, int height, List<Component> options, int selected,
            IntConsumer onChange) {
        super(x, y, width, height, Component.empty());
        this.options = List.copyOf(options);
        this.onChange = Objects.requireNonNull(onChange, "onChange");
        if (this.options.isEmpty()) {
            throw new IllegalArgumentException("a dropdown needs a choice");
        }
        this.selected = clamp(selected);
        this.active = this.options.size() > 1;
        setMessage(this.options.get(this.selected));
    }

    /**
     * @param rgb the key's hue, {@code 0xRRGGBB}
     * @return this dropdown
     */
    public HoloDropdown accent(int rgb) {
        this.accentRgb = rgb & 0xFFFFFF;
        return this;
    }

    /** @return the chosen index */
    public int selected() {
        return selected;
    }

    /**
     * Shows a choice without telling anybody: what the server says the choice is.
     *
     * @param index the choice
     */
    public void select(int index) {
        selected = clamp(index);
        setMessage(options.get(selected));
    }

    /** @return whether the list is open */
    public boolean isOpen() {
        return open;
    }

    /** Closes the list. */
    public void close() {
        open = false;
    }

    private int clamp(int index) {
        return Math.max(0, Math.min(options.size() - 1, index));
    }

    private void choose(int index) {
        int chosen = clamp(index);
        boolean changed = chosen != selected;
        select(chosen);
        if (changed) {
            onChange.accept(chosen);
        }
    }

    private HoloDropdownLayout layout(int screenHeight) {
        return HoloDropdownLayout.of(getX(), getY(), getWidth(), getHeight(), options.size(), screenHeight);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        open = !open;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!active || !isFocused()) {
            return false;
        }
        switch (keyCode) {
            case GLFW.GLFW_KEY_UP -> choose(selected - 1);
            case GLFW.GLFW_KEY_DOWN -> choose(selected + 1);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_SPACE -> open = !open;
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (!open) {
                    return false;
                }
                open = false;
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Offers the open list a click before the screen's other widgets: a click on a row chooses it, and any click
     * closes the list and goes no further.
     *
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @param screenHeight the screen's height
     * @return true when the list was open and took the click
     */
    public boolean listClicked(double mouseX, double mouseY, int screenHeight) {
        if (!open) {
            return false;
        }
        OptionalInt row = layout(screenHeight).rowAt(mouseX, mouseY);
        open = false;
        row.ifPresent(this::choose);
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int chevron = 10;
        HoloChrome.key(graphics, font, getX(), getY(), getWidth() - chevron, getHeight(), getMessage(), active,
                isHoveredOrFocused() || open, accentRgb);
        HoloChrome.key(graphics, font, getX() + getWidth() - chevron + 1, getY(), chevron - 1, getHeight(),
                Component.empty(), active, isHoveredOrFocused() || open, accentRgb);
        int colour = HoloChrome.argb(active ? 0xFF : 0x80, HoloChrome.hot(accentRgb, 0.6));
        int cx = getX() + getWidth() - chevron / 2;
        int cy = getY() + getHeight() / 2 - 1;
        for (int row = 0; row < 3; row++) {
            int half = open ? row : 2 - row;
            graphics.fill(cx - half - 1, cy + row, cx + half, cy + row + 1, colour);
        }
    }

    /**
     * Draws the open list over everything else; the screen calls it last.
     *
     * @param graphics the surface
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @param screenHeight the screen's height
     */
    public void renderList(GuiGraphics graphics, int mouseX, int mouseY, int screenHeight) {
        if (!open) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        HoloDropdownLayout list = layout(screenHeight);
        OptionalInt hovered = list.rowAt(mouseX, mouseY);
        // Text is batched and drawn when the frame flushes: flushed now, what the screen wrote under the list is
        // drawn before the list's backing covers it, rather than over the list.
        graphics.flush();
        graphics.pose().pushPose();
        graphics.pose().translate(0.0f, 0.0f, LIST_Z);
        graphics.fill(list.x() - 1, list.top() - 1, list.x() + list.width() + 1, list.bottom() + 1,
                HoloChrome.argb(0xFF, 0x08111A));
        for (int index = 0; index < options.size(); index++) {
            boolean lit = hovered.orElse(-1) == index || index == selected;
            HoloChrome.key(graphics, font, list.x(), list.rowTop(index), list.width(), list.rowHeight(),
                    options.get(index), true, lit, index == selected ? HoloChrome.hot(accentRgb, 0.2) : accentRgb);
        }
        graphics.pose().popPose();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("narration.voidcraft.dropdown", getMessage(),
                selected + 1, options.size()));
    }
}

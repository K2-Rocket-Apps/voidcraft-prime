package dev.voidcraft.adapter.fabric.client.scenario;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioCastMenu;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioCastSession;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The cast picker (ADR-0136): one row for each part the scenario casts a ship in, its name and a dropdown of the
 * ships that can play it, the one it was written for first; a card describing the ship last chosen; and Launch and
 * Cancel. A choice is sent to the server as it is made, and the server's own record of the cast is what the dropdowns
 * show and what Launch starts.
 */
public final class ScenarioCastScreen extends AbstractContainerScreen<ScenarioCastMenu> {

    static final int WIDTH = 340;
    static final int HEADER = 32;
    static final int ROW = 24;
    static final int CARD = 50;
    static final int FOOTER = 30;
    static final int LABEL_WIDTH = 116;
    private static final int BORDER = 0xFF5FA8D3;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    private static final int ACCENT = 0xFFB02E;

    private final List<HoloDropdown> dropdowns = new ArrayList<>();
    /** What the server last said each role is set to, so a choice made here is not undone before it arrives. */
    private final int[] lastSynced;
    private int focusedRole;

    public ScenarioCastScreen(ScenarioCastMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = WIDTH;
        this.imageHeight = HEADER + menu.roles().size() * ROW + 6 + CARD + FOOTER;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        this.lastSynced = new int[menu.roles().size()];
    }

    @Override
    protected void init() {
        super.init();
        dropdowns.clear();
        List<ScenarioCastMenu.Role> roles = menu.roles();
        for (int i = 0; i < roles.size(); i++) {
            int role = i;
            ScenarioCastMenu.Role each = roles.get(i);
            List<Component> names = new ArrayList<>();
            for (int option = 0; option < each.options().size(); option++) {
                String name = each.options().get(option).name();
                names.add(option == 0
                        ? Component.translatable("screen.voidcraft.scenario_cast.default", name)
                        : Component.literal(name));
            }
            lastSynced[i] = menu.selected(i);
            HoloDropdown dropdown = new HoloDropdown(leftPos + 8 + LABEL_WIDTH, topPos + HEADER + i * ROW + 3,
                    WIDTH - 16 - LABEL_WIDTH, 18, names, lastSynced[i], option -> choose(role, option));
            dropdowns.add(addRenderableWidget(dropdown));
        }
        int footer = topPos + imageHeight - 24;
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.scenario_cast.launch"),
                pressed -> press(ScenarioCastSession.LAUNCH_BUTTON)).bounds(leftPos + WIDTH - 8 - 100, footer, 100, 18)
                .build());
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.cancel"),
                pressed -> press(ScenarioCastSession.CANCEL_BUTTON)).bounds(leftPos + 8, footer, 80, 18).build());
    }

    private void choose(int role, int option) {
        focusedRole = role;
        press(ScenarioCastSession.selectButton(role, option));
    }

    private void press(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        for (int i = 0; i < dropdowns.size(); i++) {
            int synced = menu.selected(i);
            if (synced != lastSynced[i]) {
                lastSynced[i] = synced;
                if (!dropdowns.get(i).isOpen()) {
                    dropdowns.get(i).select(synced);
                }
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // An open list lies over the rows below it, so it is offered the click first.
        for (HoloDropdown dropdown : dropdowns) {
            if (dropdown.listClicked(mouseX, mouseY, height)) {
                return true;
            }
        }
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        // One list open at a time: the one just opened.
        for (int i = 0; i < dropdowns.size(); i++) {
            if (dropdowns.get(i).isOpen()) {
                focusedRole = i;
                for (HoloDropdown other : dropdowns) {
                    if (other != dropdowns.get(i)) {
                        other.close();
                    }
                }
                break;
            }
        }
        return handled;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            for (HoloDropdown dropdown : dropdowns) {
                if (dropdown.isOpen()) {
                    dropdown.close();
                    return true;
                }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        HoloChrome.panel(graphics, leftPos, topPos, WIDTH, imageHeight, BORDER);
        graphics.drawString(font, Component.translatable("screen.voidcraft.scenario_cast.heading", menu.title()),
                leftPos + 8, topPos + 8, TEXT, false);
        graphics.drawString(font, Component.translatable("screen.voidcraft.scenario_cast.hint"),
                leftPos + 8, topPos + 19, DIM, false);
        List<ScenarioCastMenu.Role> roles = menu.roles();
        for (int i = 0; i < roles.size(); i++) {
            int y = topPos + HEADER + i * ROW;
            boolean focused = i == focusedRole;
            graphics.fill(leftPos + 8, y, leftPos + WIDTH - 8, y + ROW - 2, focused ? 0x30FFB02E : 0x70121A24);
            graphics.renderOutline(leftPos + 8, y, WIDTH - 16, ROW - 2, focused ? 0xFFFFB02E : 0xFF2C4E66);
            graphics.drawString(font, font.plainSubstrByWidth(roles.get(i).label().toUpperCase(java.util.Locale.ROOT),
                    LABEL_WIDTH - 12), leftPos + 14, y + 8, focused ? HoloChrome.argb(0xFF, ACCENT) : TEXT, false);
        }
        if (roles.isEmpty()) {
            return;
        }
        int role = Math.min(focusedRole, roles.size() - 1);
        ScenarioCastMenu.Role shown = roles.get(role);
        int chosen = Math.max(0, Math.min(shown.options().size() - 1, dropdowns.isEmpty() ? 0
                : dropdowns.get(role).selected()));
        ScenarioCastMenu.Option ship = shown.options().get(chosen);
        int x = leftPos + 8;
        int y = topPos + HEADER + roles.size() * ROW + 4;
        HoloChrome.card(graphics, font, x, y, WIDTH - 16, CARD, null, ACCENT);
        graphics.drawString(font, shown.label() + ": " + ship.name(), x + 6, y + 5, HoloChrome.argb(0xFF, ACCENT),
                false);
        List<FormattedCharSequence> lines = font.split(Component.literal(ship.description()), WIDTH - 30);
        for (int line = 0; line < Math.min(3, lines.size()); line++) {
            graphics.drawString(font, lines.get(line), x + 6, y + 16 + line * 10, DIM, false);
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
        for (HoloDropdown dropdown : dropdowns) {
            dropdown.renderList(graphics, mouseX, mouseY, height);
        }
        renderTooltip(graphics, mouseX, mouseY);
    }
}

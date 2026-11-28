package dev.voidcraft.adapter.fabric.client.assembly;

import dev.voidcraft.adapter.fabric.assembly.AssemblyMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.assembly.AssemblyScreenModel;
import java.util.ArrayList;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;

/** Displays only the server's summary; actions are requests. */
public final class AssemblyScreen extends AbstractContainerScreen<AssemblyMenu> {
    private EditBox name;
    private int warningOffset;
    private String displayedName;
    public AssemblyScreen(AssemblyMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 300; imageHeight = 230;
    }
    @Override protected void init() {
        super.init();
        name = new EditBox(font, leftPos + 58, topPos + 27, 225, 18, Component.literal("Ship name"));
        name.setMaxLength(64); displayedName = menu.summary().name(); name.setValue(displayedName);
        addRenderableWidget(name);
        addRenderableWidget(Button.builder(Component.literal("Preview"), b -> send(1))
                .bounds(leftPos + 12, topPos + 178, 82, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Rescan"), b -> send(0))
                .bounds(leftPos + 105, topPos + 178, 82, 20).build());
        Button confirm = Button.builder(Component.literal("Confirm"), b -> send(2))
                .bounds(leftPos + 198, topPos + 178, 90, 20).build();
        confirm.active = false; addRenderableWidget(confirm);
    }
    private void send(int action) { AssemblyClient.request(menu.containerId, action, name.getValue()); }
    @Override protected void containerTick() {
        super.containerTick();
        if (!name.isFocused() && !menu.summary().name().equals(displayedName)) {
            displayedName = menu.summary().name();
            name.setValue(displayedName);
        }
    }
    @Override public boolean mouseScrolled(double x, double y, double amount) {
        warningOffset = Math.max(0, warningOffset - (int) Math.signum(amount));
        return true;
    }
    @Override protected void renderBg(GuiGraphics g, float partialTick, int x, int y) {
        HoloChrome.panel(g, leftPos, topPos, imageWidth, imageHeight, 0xFFFFB02E);
        line(g, "SHIP ASSEMBLY", 10, 0xFFFFFFFF);
        line(g, "Name:", 32, 0xFFFFFFFF);
        var lines = AssemblyScreenModel.lines(menu.summary());
        for (int i = 1; i <= 6; i++) line(g, lines.get(i), 52 + (i - 1) * 13, 0xFFFFFFFF);
        var warnings = new ArrayList<FormattedCharSequence>();
        if (!menu.feedback().isEmpty()) warnings.addAll(font.split(Component.literal(menu.feedback()), 275));
        for (String warning : menu.summary().warnings()) warnings.addAll(font.split(Component.literal(warning), 275));
        int maxOffset = Math.max(0, warnings.size() - 3);
        warningOffset = Math.min(warningOffset, maxOffset);
        for (int i = warningOffset; i < Math.min(warnings.size(), warningOffset + 3); i++) {
            g.drawString(font, warnings.get(i), leftPos + 12, topPos + 132 + (i - warningOffset) * 10,
                    0xFFFFCC66, false);
        }
        if (maxOffset > 0) line(g, "Scroll for warnings", 164, 0xFFFFCC66);
        line(g, "Confirm unavailable: assembly not ready.", 202, 0xFFFFCC66);
    }
    private void line(GuiGraphics g, String text, int y, int color) {
        g.drawString(font, text, leftPos + 12, topPos + y, color, false);
    }
    @Override protected void renderLabels(GuiGraphics g, int x, int y) {}
    @Override public void render(GuiGraphics g, int x, int y, float partialTick) {
        renderBackground(g); super.render(g, x, y, partialTick); renderTooltip(g, x, y);
    }
}

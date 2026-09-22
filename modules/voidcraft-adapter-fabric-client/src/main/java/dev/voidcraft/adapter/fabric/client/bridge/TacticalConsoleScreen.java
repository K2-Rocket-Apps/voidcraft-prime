package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Tactical console: this seat's target locks, drawn by the one lock indicator.
 *
 * <p><b>This is Issue #163's second consumer, and it is deliberately the smallest one that can
 * exist.</b> {@link LockIndicator} is the shared component: the corner HUD ({@code ScienceHud})
 * calls it with the screen's own origin, and this console calls the same method with the panel's —
 * same rings, same words, same colours, same easing, from one implementation. What is not here is
 * Tactical's full information design (Issue #162): the contact list, the firing solution, the
 * weapon and point-defense surface, the designation command. This panel is the frame those arrive
 * in, not a preview of them.
 *
 * <p>The locks never travel through this screen's menu. They arrive on
 * {@code voidcraft:science_report}, per observer, and are read from {@link ScienceClientState} —
 * the same store the HUD reads, so two surfaces can never disagree about a lock. Sitting at this
 * console is what makes the player a sensor observer in the first place, so what it shows is
 * exactly what this seat is entitled to know.
 *
 * <p>The drawing itself is {@link TacticalConsolePanel}, which needs no menu, no player and no
 * {@code GuiGraphics}: it draws onto a {@link TacticalConsolePanel.Surface}, of which
 * {@link TacticalConsoleSurface} is the real one. So the screenshots in
 * {@code verification/issue-163-lock-ui/} are of this console's own code rather than of a copy of
 * it, and {@code TacticalConsolePanelTest} drives that same code with a recorder in place of a
 * screen.
 */
public final class TacticalConsoleScreen extends AbstractContainerScreen<TacticalConsoleMenu> {

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public TacticalConsoleScreen(TacticalConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.tactical_console.title"));
        this.imageWidth = TacticalConsolePanel.WIDTH;
        this.imageHeight = TacticalConsolePanel.HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        Optional<InterferenceBand> interference =
                ScienceClientState.current().flatMap(ScienceHudPresentation::interferenceRowOf);
        TacticalConsolePanel.render(
                new TacticalConsoleSurface(graphics, font),
                leftPos,
                topPos,
                title,
                menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0,
                menu.status(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT),
                ScienceClientState.locks(),
                ScienceClientState.tick(),
                interference,
                AccessibilityHolder.get());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}

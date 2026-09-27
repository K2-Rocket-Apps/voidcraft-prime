package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeViewportBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeViewportMenu;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Issue #19's bounded external-view prototype, rendered as a procedural motion/attitude
 * instrument rather than a rendered exterior camera pass.
 *
 * <p><b>Documented constraint:</b> this is not a window. It shows the same real, authoritative
 * kinematics and alert state {@link HelmConsoleScreen} does — nothing about a target, a planet, or
 * another ship, matching the issue's non-goals — drawn as a velocity-vector instrument face. A
 * true rendered exterior view (a second camera pass, a portal-style render target) is future work;
 * building one blind, in an environment with no display to verify it against, is exactly the kind
 * of unproven claim {@code AGENTS.md} and this issue's non-goals rule out.
 */
public final class BridgeViewportScreen extends AbstractContainerScreen<BridgeViewportMenu> {

    private static final int PANEL_BG = 0xF00A0C10;
    private static final int RING_TRACK = 0xFF20242C;
    private static final int RING_TOP = 24;
    private static final int RING_RADIUS = 48;
    private static final int SPEED_ROW = RING_TOP + 2 * RING_RADIUS + 8;
    private static final int SHIELD_ROW = SPEED_ROW + 14;
    private static final int CONDITION_ROW = SHIELD_ROW + 14;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public BridgeViewportScreen(BridgeViewportMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.viewport.title"));
        this.imageWidth = 200;
        this.imageHeight = 184;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Stacked, not overlapping: the title, the instrument ring, then its speed, the shield line and
        // the ship's condition, each on a row of its own.
        int centerX = leftPos + imageWidth / 2;
        int centerY = topPos + RING_TOP + RING_RADIUS;
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL_BG);
        graphics.drawCenteredString(font, title, centerX, topPos + 8, 0xFF80FFC0);

        boolean present = menu.status(BridgeViewportBlockEntity.IDX_PRESENT) != 0;
        if (!present) {
            graphics.drawCenteredString(font, Component.translatable("voidcraft.viewport.no_signal"),
                    centerX, centerY, 0xFF707070);
            return;
        }

        int radius = RING_RADIUS;
        drawRing(graphics, centerX, centerY, radius);

        double velX = menu.status(BridgeViewportBlockEntity.IDX_VEL_X) / 100.0;
        double velZ = menu.status(BridgeViewportBlockEntity.IDX_VEL_Z) / 100.0;
        double speed = Math.sqrt(velX * velX + velZ * velZ);
        double maxShown = 50.0;
        double scale = speed <= 0.0 ? 0.0 : Math.min(1.0, speed / maxShown) * radius / Math.max(speed, 0.001);
        int vecX = (int) Math.round(velX * scale);
        int vecZ = (int) Math.round(velZ * scale);
        drawVector(graphics, centerX, centerY, vecX, vecZ, 0xFF60FFB0);

        int shipAlert = menu.status(BridgeViewportBlockEntity.IDX_SHIP_ALERT);
        graphics.drawCenteredString(font,
                Component.translatable("voidcraft.viewport.speed", Math.round(speed * 10.0) / 10.0),
                centerX, topPos + SPEED_ROW, 0xFFC0F0E0);
        graphics.drawCenteredString(font,
                Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]),
                centerX, topPos + CONDITION_ROW, AlertPalette.levelArgb(shipAlert, AccessibilityHolder.get()));
        drawShieldImpact(graphics, centerX);
    }

    /**
     * The viewscreen half of Issue #22's interior feedback: the same committed impact the exterior
     * ripple is drawn from, named in text and in the viewer's own accessible colour.
     *
     * <p>Read from the client's live effect store rather than from a second synced status word:
     * the store is already the one place a committed impact lives on this client, and an impact is
     * an event with a lifetime rather than a value a {@code ContainerData} slot could hold.
     */
    private void drawShieldImpact(GuiGraphics graphics, int centerX) {
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        Optional<ShieldImpactEffects.BridgeFeedback> feedback =
                ShieldImpactClientState.aboard(minecraft.player)
                        .flatMap(shipId -> ShieldImpactClientState.effects()
                                .bridgeFeedback(shipId, ShieldImpactClientState.tick()));
        if (feedback.isEmpty()) {
            graphics.drawCenteredString(font,
                    Component.translatable("voidcraft.viewport.shields")
                            .append(": ")
                            .append(Component.translatable("voidcraft.viewport.shields.quiet")),
                    centerX, topPos + SHIELD_ROW, 0xFF6E8FA6);
            return;
        }
        ShieldImpactEffects.BridgeFeedback live = feedback.get();
        graphics.drawCenteredString(font,
                Component.translatable(live.statusKey())
                        .append(" ")
                        .append(Component.translatable(regionKey(live.region()))),
                centerX, topPos + SHIELD_ROW, live.colorArgb() | 0xFF000000);
    }

    private static String regionKey(ShieldRegion region) {
        return SystemsDisplayPresentation.keyOf("voidcraft.shields.region", region);
    }

    private void drawRing(GuiGraphics graphics, int centerX, int centerY, int radius) {
        for (int angleDeg = 0; angleDeg < 360; angleDeg += 4) {
            double radians = Math.toRadians(angleDeg);
            int x = centerX + (int) Math.round(Math.cos(radians) * radius);
            int y = centerY + (int) Math.round(Math.sin(radians) * radius);
            graphics.fill(x, y, x + 1, y + 1, RING_TRACK);
        }
        graphics.fill(centerX - 1, centerY - 1, centerX + 1, centerY + 1, 0xFF80FFC0);
    }

    private void drawVector(GuiGraphics graphics, int x0, int y0, int dx, int dz, int color) {
        int steps = Math.max(1, Math.max(Math.abs(dx), Math.abs(dz)));
        for (int i = 0; i <= steps; i++) {
            int x = x0 + dx * i / steps;
            int y = y0 + dz * i / steps;
            graphics.fill(x, y, x + 2, y + 2, color);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };
}

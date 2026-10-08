package dev.voidcraft.adapter.fabric.client.orientation;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.orientation.OrientationChoices;
import dev.voidcraft.adapter.fabric.orientation.OrientationMenu;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.orientation.OrientationLayout;
import dev.voidcraft.client.orientation.Rose;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The orientation dialog, for a block about to be placed and for one already down.
 *
 * <p>The block sits in a well, looked at from above so the rose around it reads the way the ship
 * does: bow up, port to the left. An arrow in that well points at the side under the cursor, or at
 * the side the server last named when the cursor is elsewhere. The amber bar stays on the server's
 * side. While placing, that side can be clicked, which is what places the block the way it would
 * have faced; on a block already down it does nothing. Hovering another side previews it. Nothing
 * here decides the facing: a click is a button id, and the server re-reads the block.
 */
public final class OrientationScreen extends AbstractContainerScreen<OrientationMenu> {

    private static final int PANEL_ACCENT = 0xFF5FA8D3;
    private static final int MARK = 0xFFFFB02E;
    private static final int WELL = 0xFF070D14;
    private static final int WELL_EDGE = 0xFF2C4E66;
    private static final int CARD = 0xD0121A24;
    private static final int CARD_HOVER = 0xE01A3044;
    private static final int CARD_MARKED = 0xF0243A2C;
    private static final int CARD_EDGE = 0xFF3E6C86;
    private static final int CARD_HOVER_EDGE = 0xFF9FD8F0;
    private static final int RULE = 0xFF1E3C50;

    /**
     * In front of the preview. A GUI fill defaults to z 0, and under the screen's orthographic
     * projection that is farther than the block, which is posed at z 120. {@code RenderType.gui()}
     * keeps a less-or-equal depth test, so an arrow at z 0 is hidden by the cube and only the tip
     * past the model survives. 400 clears any block model and stays inside the GUI near plane.
     */
    private static final int ARROW_Z = 400;

    private final List<SideKey> sides = new ArrayList<>();
    private OrientationLayout layout = OrientationLayout.of(EnumSet.noneOf(Rose.class));
    private ConsoleButton close;

    public OrientationScreen(OrientationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = OrientationLayout.WIDTH;
        this.imageHeight = layout.height();
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        EnumSet<Rose> offered = EnumSet.noneOf(Rose.class);
        for (Direction direction : menu.choices()) {
            offered.add(rose(direction));
        }
        layout = OrientationLayout.of(offered);
        this.imageWidth = OrientationLayout.WIDTH;
        this.imageHeight = layout.height();
        this.leftPos = (this.width - this.imageWidth) / 2;
        this.topPos = (this.height - this.imageHeight) / 2;
        sides.clear();
        for (Direction direction : menu.choices()) {
            Rect rect = layout.key(rose(direction)).orElseThrow();
            ConsoleButton button = ConsoleButton.command(sideLabel(direction), pressed -> choose(direction))
                    .bounds(leftPos + rect.x(), topPos + rect.y(), rect.width(), rect.height())
                    .tooltip(Tooltip.create(meaning(direction)))
                    .build();
            button.setAlpha(0.0f);
            boolean current = menu.currentFacing().map(facing -> facing == direction).orElse(false);
            button.active = menu.currentFacing().isPresent()
                    && OrientationLayout.accepts(menu.placing(), current);
            sides.add(new SideKey(direction, addRenderableWidget(button)));
        }
        Rect dismiss = layout.close();
        String closeKey = menu.placing() ? "voidcraft.orientation.cancel" : "voidcraft.orientation.close";
        close = ConsoleButton.command(Component.translatable(closeKey), pressed -> dismiss())
                .bounds(leftPos + dismiss.x(), topPos + dismiss.y(), dismiss.width(), dismiss.height())
                .build();
        close.setAlpha(0.0f);
        addRenderableWidget(close);
    }

    private void choose(Direction direction) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, direction.ordinal());
        }
    }

    private void dismiss() {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.closeContainer();
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        ConsoleChrome.panel(graphics, leftPos, topPos, OrientationLayout.WIDTH, layout.height(), PANEL_ACCENT, 0);
        String titleKey = menu.placing() ? "screen.voidcraft.orientation.place.title"
                : "screen.voidcraft.orientation.title";
        Rect title = layout.title();
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, Component.translatable(titleKey),
                leftPos + title.x(), topPos + title.y(), ConsolePalette.TEXT_PRIMARY);
        Rect name = layout.blockName();
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                ConsoleChrome.fit(font, menu.block().getName(), name.width()),
                leftPos + name.x(), topPos + name.y());
        Rect subtitle = layout.subtitle();
        String hintKey = menu.placing() ? "voidcraft.orientation.place.hint" : "voidcraft.orientation.turn.hint";
        ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT, Component.translatable(hintKey),
                leftPos + subtitle.x(), topPos + subtitle.y());
        graphics.fill(leftPos + OrientationLayout.PAD, topPos + subtitle.bottom() + 2,
                leftPos + OrientationLayout.WIDTH - OrientationLayout.PAD, topPos + subtitle.bottom() + 3, RULE);
        Optional<Direction> committed = menu.currentFacing();
        Direction shown = shown(mouseX, mouseY, committed);
        for (SideKey side : sides) {
            boolean current = committed.isPresent() && committed.orElseThrow() == side.direction;
            side.button.active = committed.isPresent()
                    && OrientationLayout.accepts(menu.placing(), current);
            drawCard(graphics, layout.key(rose(side.direction)).orElseThrow(), sideLabel(side.direction).getString(),
                    current, side.button.active && over(side.button, mouseX, mouseY), side.button.active || current);
        }
        drawCard(graphics, layout.close(), close.getMessage().getString(), false, over(close, mouseX, mouseY), true);
        Rect well = layout.preview();
        int wellX = leftPos + well.x();
        int wellY = topPos + well.y();
        graphics.fill(wellX, wellY, wellX + well.width(), wellY + well.height(), WELL);
        graphics.renderOutline(wellX, wellY, well.width(), well.height(), WELL_EDGE);
        if (committed.isEmpty()) {
            Component gone = Component.translatable("voidcraft.orientation.gone");
            graphics.drawWordWrap(font, gone, wellX + 6, wellY + 8, well.width() - 12, ConsolePalette.TEXT_UNIT);
        } else {
            renderBlock(graphics, previewState(shown), wellX, wellY, well.width(), well.height());
            drawArrow(graphics, layout.arrowToward(rose(shown)));
        }
        Rect meaning = layout.meaning();
        Component sentence = shown == null
                ? Component.translatable("voidcraft.orientation.gone")
                : meaning(shown);
        graphics.drawWordWrap(font, sentence, leftPos + meaning.x(), topPos + meaning.y(), meaning.width(), MARK);
        Rect footer = layout.footer();
        String axes = menu.onShip() ? "voidcraft.orientation.ship_axes" : "voidcraft.orientation.world_axes";
        ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT,
                ConsoleChrome.fit(font, Component.translatable(axes), footer.width()),
                leftPos + footer.x(), topPos + footer.y());
    }

    private Direction shown(int mouseX, int mouseY, Optional<Direction> committed) {
        for (SideKey side : sides) {
            if (side.button.active && over(side.button, mouseX, mouseY)) {
                return side.direction;
            }
        }
        return committed.orElse(null);
    }

    private static boolean over(ConsoleButton button, int mouseX, int mouseY) {
        return mouseX >= button.getX() && mouseX < button.getX() + button.getWidth()
                && mouseY >= button.getY() && mouseY < button.getY() + button.getHeight();
    }

    private void drawCard(GuiGraphics graphics, Rect rect, String label, boolean marked, boolean hovered,
            boolean readable) {
        int x = leftPos + rect.x();
        int y = topPos + rect.y();
        int fill = marked ? CARD_MARKED : hovered ? CARD_HOVER : CARD;
        int border = marked ? MARK : hovered ? CARD_HOVER_EDGE : CARD_EDGE;
        graphics.fill(x, y, x + rect.width(), y + rect.height(), fill);
        graphics.renderOutline(x, y, rect.width(), rect.height(), border);
        if (marked) {
            graphics.fill(x, y, x + 2, y + rect.height(), MARK);
        }
        String[] lines = OrientationLayout.cardLines(label);
        int primary = marked ? 0xFFFFE2A8 : readable ? ConsolePalette.TEXT_PRIMARY : ConsolePalette.TEXT_UNIT;
        if (lines[1].isEmpty()) {
            int tx = x + Math.max(OrientationLayout.LABEL_PAD, (rect.width() - font.width(lines[0])) / 2);
            graphics.drawString(font, lines[0], tx, y + (rect.height() - 8) / 2, primary, false);
            return;
        }
        int tx = x + Math.max(OrientationLayout.LABEL_PAD, (rect.width() - font.width(lines[0])) / 2);
        int sx = x + Math.max(OrientationLayout.LABEL_PAD, (rect.width() - font.width(lines[1])) / 2);
        graphics.drawString(font, lines[0], tx, y + 4, primary, false);
        graphics.drawString(font, lines[1], sx, y + 15, ConsolePalette.TEXT_UNIT, false);
    }

    /**
     * The block, held still and looked at from above: {@code +Z} (bow) toward the top of the well
     * and {@code +X} (port) toward its left, which is where those keys sit. The arrow is drawn in
     * front of this pose, at {@link #ARROW_Z}, so the cube's depth does not hide it.
     */
    private void renderBlock(GuiGraphics graphics, BlockState state, int wellX, int wellY, int wellW, int wellH) {
        int centreX = wellX + wellW / 2;
        int centreY = wellY + wellH / 2;
        PoseStack pose = graphics.pose();
        graphics.enableScissor(wellX + 1, wellY + 1, wellX + wellW - 1, wellY + wellH - 1);
        pose.pushPose();
        try {
            pose.translate(centreX, centreY, 120);
            pose.scale(36.0f, -36.0f, 36.0f);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.mulPose(Axis.YP.rotationDegrees(180));
            pose.translate(-0.5f, -0.5f, -0.5f);
            MultiBufferSource.BufferSource buffers = graphics.bufferSource();
            Lighting.setupFor3DItems();
            minecraft.getBlockRenderer().renderSingleBlock(state, pose, buffers, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY);
            buffers.endBatch();
        } finally {
            pose.popPose();
            graphics.disableScissor();
            Lighting.setupForFlatItems();
        }
    }

    private BlockState previewState(Direction facing) {
        BlockState state = menu.liveState();
        if (facing == null) {
            return state;
        }
        return OrientationChoices.withFacing(state, facing).orElse(state);
    }

    private void drawArrow(GuiGraphics graphics, OrientationLayout.Arrow arrow) {
        int x0 = leftPos + arrow.x0();
        int y0 = topPos + arrow.y0();
        int x1 = leftPos + arrow.x1();
        int y1 = topPos + arrow.y1();
        int dx = x1 - x0;
        int dy = y1 - y0;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        if (steps == 0) {
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int x = x0 + dx * i / steps;
            int y = y0 + dy * i / steps;
            graphics.fill(x - 1, y - 1, x + 2, y + 2, ARROW_Z, MARK);
        }
        double len = Math.hypot(dx, dy);
        double ux = dx / len;
        double uy = dy / len;
        int bx = x1 - (int) Math.round(ux * 7);
        int by = y1 - (int) Math.round(uy * 7);
        wing(graphics, x1, y1, bx + (int) Math.round(-uy * 4), by + (int) Math.round(ux * 4));
        wing(graphics, x1, y1, bx - (int) Math.round(-uy * 4), by - (int) Math.round(ux * 4));
    }

    private void wing(GuiGraphics graphics, int x1, int y1, int x2, int y2) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        for (int i = 0; i <= steps; i++) {
            int x = x1 + dx * i / steps;
            int y = y1 + dy * i / steps;
            graphics.fill(x, y, x + 2, y + 2, ARROW_Z, MARK);
        }
    }

    private Component sideLabel(Direction direction) {
        return Component.translatable("voidcraft.orientation.side."
                + OrientationChoices.sideKey(direction, menu.onShip()));
    }

    private Component meaning(Direction facing) {
        OrientationChoices.Meaning kind = OrientationChoices.meaningOf(menu.block());
        return Component.translatable("voidcraft.orientation.meaning." + kind.key(),
                sideLabel(facing), sideLabel(facing.getOpposite()));
    }

    private static Rose rose(Direction direction) {
        return switch (direction) {
            case SOUTH -> Rose.SOUTH;
            case NORTH -> Rose.NORTH;
            case EAST -> Rose.EAST;
            case WEST -> Rose.WEST;
            case UP -> Rose.UP;
            case DOWN -> Rose.DOWN;
        };
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The title, the block's name and the sentence are drawn with the rose in renderBg.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private record SideKey(Direction direction, ConsoleButton button) {
    }
}

package dev.voidcraft.adapter.fabric.client.orientation;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.orientation.OrientationChoices;
import dev.voidcraft.adapter.fabric.orientation.OrientationMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * The orientation dialog: the block turning slowly in the middle, an arrow out of it along the way
 * it acts, a line saying what that means, and one button per side it may face.
 *
 * <p>Everything shown is read from the client's own copy of the block, which the server updates when
 * a press is accepted; the screen never shows a facing the server has not committed.
 */
public final class OrientationScreen extends AbstractContainerScreen<OrientationMenu> {

    private static final int WIDTH = 248;
    private static final int HEIGHT = 212;
    private static final int PREVIEW_SIZE = 96;
    private static final int BORDER = 0xFF5FA8D3;
    private static final int FILL = 0xE0101820;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    private static final int ARROW = 0xFFFFB02E;

    private final List<Button> sides = new ArrayList<>();
    private final List<Direction> sideDirections = new ArrayList<>();

    public OrientationScreen(OrientationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = WIDTH;
        this.imageHeight = HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        sides.clear();
        sideDirections.clear();
        List<Direction> choices = menu.choices();
        int buttonWidth = 110;
        for (int i = 0; i < choices.size(); i++) {
            Direction direction = choices.get(i);
            int x = leftPos + 12 + (i % 2) * (buttonWidth + 4);
            int y = topPos + 36 + PREVIEW_SIZE + 6 + (i / 2) * 18;
            Button button = Button.builder(sideLabel(direction), pressed -> choose(direction))
                    .bounds(x, y, buttonWidth, 16).build();
            sides.add(addRenderableWidget(button));
            sideDirections.add(direction);
        }
    }

    private Component sideLabel(Direction direction) {
        return Component.translatable("voidcraft.orientation.side."
                + OrientationChoices.sideKey(direction, menu.onShip()));
    }

    private void choose(Direction direction) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, direction.ordinal());
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + WIDTH, topPos + HEIGHT, FILL);
        graphics.renderOutline(leftPos, topPos, WIDTH, HEIGHT, BORDER);
        Optional<Direction> facing = menu.currentFacing();
        for (int i = 0; i < sides.size(); i++) {
            sides.get(i).active = facing.isPresent() && facing.orElseThrow() != sideDirections.get(i);
        }
        String titleKey = menu.placing() ? "screen.voidcraft.orientation.place.title"
            : "screen.voidcraft.orientation.title";
        graphics.drawString(font, Component.translatable(titleKey)
                .append(" - ").append(menu.block().getName()), leftPos + 8, topPos + 8, TEXT, false);
        Component meaning = facing.map(this::meaning)
                .orElse(Component.translatable("voidcraft.orientation.gone"));
        graphics.drawWordWrap(font, meaning, leftPos + 8, topPos + 20, WIDTH - 16, ARROW);
        facing.ifPresent(direction -> renderPreview(graphics, menu.liveState(), direction));
        graphics.drawString(font, Component.translatable(menu.onShip() ? "voidcraft.orientation.ship_axes"
                : "voidcraft.orientation.world_axes"), leftPos + 8, topPos + HEIGHT - 12, DIM, false);
    }

    private Component meaning(Direction facing) {
        OrientationChoices.Meaning meaning = OrientationChoices.meaningOf(menu.block());
        Component side = sideLabel(facing);
        Component opposite = sideLabel(facing.getOpposite());
        return Component.translatable("voidcraft.orientation.meaning." + meaning.key(), side, opposite);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The title is drawn with the block's name in renderBg.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    /**
     * The block itself, turning about the vertical, drawn in the same frame the side names use (a
     * block's model is authored with north as its front), and an arrow out along its facing.
     */
    private void renderPreview(GuiGraphics graphics, BlockState state, Direction facing) {
        int centreX = leftPos + WIDTH / 2;
        int centreY = topPos + 36 + PREVIEW_SIZE / 2;
        float spin = (Util.getMillis() % 12_000L) / 12_000.0f * 360.0f;
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(centreX, centreY, 150);
        pose.scale(PREVIEW_SIZE * 0.42f, -PREVIEW_SIZE * 0.42f, PREVIEW_SIZE * 0.42f);
        pose.mulPose(Axis.XP.rotationDegrees(25));
        pose.mulPose(Axis.YP.rotationDegrees(spin));
        MultiBufferSource.BufferSource buffers = graphics.bufferSource();
        Lighting.setupFor3DItems();
        pose.pushPose();
        pose.translate(-0.5, -0.5, -0.5);
        minecraft.getBlockRenderer().renderSingleBlock(state, pose, buffers, LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY);
        pose.popPose();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        Matrix4f matrix = pose.last().pose();
        Matrix3f normal = pose.last().normal();
        float dx = facing.getStepX();
        float dy = facing.getStepY();
        float dz = facing.getStepZ();
        line(lines, matrix, normal, 0, 0, 0, dx * 1.6f, dy * 1.6f, dz * 1.6f);
        // Arrowhead: two short strokes back from the tip, across whichever axis is not the facing's.
        float ax = dy != 0 ? 0.25f : 0.0f;
        float az = dy != 0 ? 0.0f : 0.25f;
        if (dx != 0) {
            az = 0.25f;
        }
        float bx = dx * 1.25f;
        float by = dy * 1.25f;
        float bz = dz * 1.25f;
        line(lines, matrix, normal, dx * 1.6f, dy * 1.6f, dz * 1.6f, bx + ax, by + (dy == 0 ? 0.25f : 0), bz + az);
        line(lines, matrix, normal, dx * 1.6f, dy * 1.6f, dz * 1.6f, bx - ax, by - (dy == 0 ? 0.25f : 0), bz - az);
        buffers.endBatch();
        Lighting.setupForFlatItems();
        pose.popPose();
    }

    private static void line(VertexConsumer lines, Matrix4f matrix, Matrix3f normal, float x0, float y0, float z0,
            float x1, float y1, float z1) {
        float nx = x1 - x0;
        float ny = y1 - y0;
        float nz = z1 - z0;
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length == 0) {
            return;
        }
        nx /= length;
        ny /= length;
        nz /= length;
        int r = (ARROW >> 16) & 0xFF;
        int g = (ARROW >> 8) & 0xFF;
        int b = ARROW & 0xFF;
        lines.vertex(matrix, x0, y0, z0).color(r, g, b, 255).normal(normal, nx, ny, nz).endVertex();
        lines.vertex(matrix, x1, y1, z1).color(r, g, b, 255).normal(normal, nx, ny, nz).endVertex();
    }
}

package dev.voidcraft.adapter.fabric.client.appearance;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.appearance.AppearanceToolItem;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;

/**
 * Draws, in the world, the corners the player marked and the selection the open panel would change: line boxes
 * only, a handful of them, and only while the tool is held or its panel is open.
 *
 * <p>A selection aboard a Valkyrien Skies ship is drawn through her frame-interpolated transform, so it rides with
 * her. The box is built relative to its own corner and the camera in double precision, because a shipyard position
 * is tens of millions of blocks out and would lose whole blocks in a float.
 */
public final class AppearanceOutline {

    private static final int CORNER_A = 0x38E1FF;
    private static final int CORNER_B = 0xFFB640;
    private static final int AREA = 0xBFF4FF;

    private static Level panelLevel;
    private static AppearanceSelection panelSelection;

    private AppearanceOutline() {
    }

    /** Registers the draw. */
    public static void registerAll() {
        WorldRenderEvents.LAST.register(AppearanceOutline::render);
    }

    /**
     * @param level the panel's storage level
     * @param selection what the open panel would change, or null when it is closed
     */
    static void showPanelSelection(Level level, AppearanceSelection selection) {
        panelLevel = level;
        panelSelection = selection;
    }

    private static void render(WorldRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || context.world() == null || context.matrixStack() == null
                || context.consumers() == null) {
            return;
        }
        AppearanceSelection panel = panelSelection;
        boolean holding = client.player.getMainHandItem().getItem() instanceof AppearanceToolItem;
        if (panel == null && !holding) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        PoseStack poses = context.matrixStack();
        MultiBufferSource buffers = context.consumers();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        BlockCell first = AppearanceCorners.first();
        BlockCell second = AppearanceCorners.second();
        Level level = panel != null ? panelLevel : AppearanceCorners.level();
        if (level == null) {
            return;
        }
        if (level != AppearanceCorners.level()) {
            first = null;
            second = null;
        }
        if (panel != null) {
            box(level, poses, lines, camera, panel.minX(), panel.minY(), panel.minZ(), panel.maxX(), panel.maxY(),
                    panel.maxZ(), AREA, 1.0f);
            BlockCell anchor = panel.anchor();
            box(level, poses, lines, camera, anchor.x(), anchor.y(), anchor.z(), anchor.x(), anchor.y(), anchor.z(),
                    CORNER_A, 0.9f);
        } else if (first != null && second != null && AppearanceSelection.cornersFit(first, second)) {
            box(level, poses, lines, camera, Math.min(first.x(), second.x()), Math.min(first.y(), second.y()),
                    Math.min(first.z(), second.z()), Math.max(first.x(), second.x()),
                    Math.max(first.y(), second.y()), Math.max(first.z(), second.z()), AREA, 0.6f);
        }
        if (first != null) {
            box(level, poses, lines, camera, first.x(), first.y(), first.z(), first.x(), first.y(), first.z(),
                    CORNER_A, 1.0f);
        }
        if (second != null) {
            box(level, poses, lines, camera, second.x(), second.y(), second.z(), second.x(), second.y(), second.z(),
                    CORNER_B, 1.0f);
        }
    }

    private static void box(Level level, PoseStack poses, VertexConsumer lines, Vec3 camera, int minX, int minY,
            int minZ, int maxX, int maxY, int maxZ, int rgb, float alpha) {
        Optional<Long> ship = new ClientBlock(level, new BlockPos(minX, minY, minZ)).owner();
        Matrix4d toCamera = new Matrix4d().translation(-camera.x, -camera.y, -camera.z);
        if (ship.isPresent()) {
            Optional<Matrix4dc> shipToWorld = ClientShips.engine().renderShipToWorld(level, ship.get());
            if (shipToWorld.isEmpty()) {
                return;
            }
            toCamera.mul(shipToWorld.get());
        }
        toCamera.translate(minX, minY, minZ);
        poses.pushPose();
        poses.last().pose().mul(new Matrix4f(toCamera));
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        double pad = 0.004;
        LevelRenderer.renderLineBox(poses, lines, -pad, -pad, -pad, maxX - minX + 1 + pad, maxY - minY + 1 + pad,
                maxZ - minZ + 1 + pad, r, g, b, alpha);
        poses.popPose();
    }
}

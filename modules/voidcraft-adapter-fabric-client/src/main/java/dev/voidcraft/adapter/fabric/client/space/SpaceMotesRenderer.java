package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.HullBox;
import dev.voidcraft.client.space.SpaceMotes;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.primitives.AABBd;

/**
 * Draws {@link SpaceMotes}: faint dust fixed in space, streaked along the camera's own motion, so speed and
 * turning show against stars that never move (ADR-0126 D7).
 *
 * <p>Additive, depth-tested and never depth-writing, so a hull hides the motes behind it and the motes hide
 * nothing. The camera's velocity is its own frame-to-frame motion, smoothed; a jump (a teleport, a respawn)
 * is not motion and is ignored. None is drawn inside a ship's box or under a roof of the world's own blocks, where
 * drifting dust reads as snow. Main render only, and off with {@code -Dvoidcraft.space.motes=off}.
 */
public final class SpaceMotesRenderer {

    /** A camera that moved further than this in a frame was put somewhere, not flown. */
    private static final double JUMP_METRES = 64.0;

    /** The width of a mote, in metres. */
    private static final float WIDTH = 0.035f;

    private static Vec3 lastPosition;
    private static long lastNanos;
    private static double velocityX;
    private static double velocityY;
    private static double velocityZ;

    private SpaceMotesRenderer() {
    }

    /** Registers the renderer. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(SpaceMotesRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || !context.world().dimension().equals(SpaceDimension.LEVEL)
                || RenderPass.secondary() || !SpaceVisualSettings.motes() || context.matrixStack() == null) {
            lastPosition = null;
            return;
        }
        Camera camera = context.camera();
        Vec3 position = camera.getPosition();
        long nanos = System.nanoTime();
        if (lastPosition != null) {
            double seconds = Math.max(1.0e-3, (nanos - lastNanos) / 1.0e9);
            double dx = position.x - lastPosition.x;
            double dy = position.y - lastPosition.y;
            double dz = position.z - lastPosition.z;
            if (dx * dx + dy * dy + dz * dz < JUMP_METRES * JUMP_METRES) {
                double blend = Math.min(1.0, seconds * 8.0);
                velocityX += (dx / seconds - velocityX) * blend;
                velocityY += (dy / seconds - velocityY) * blend;
                velocityZ += (dz / seconds - velocityZ) * blend;
            }
        }
        lastPosition = position;
        lastNanos = nanos;

        List<SpaceMotes.Mote> motes = outdoors(context.world(), position, velocityX, velocityY, velocityZ,
                AccessibilityHolder.get().motionReduced());
        if (motes.isEmpty()) {
            return;
        }
        Matrix4f pose = context.matrixStack().last().pose();
        Vector3f left = camera.getLeftVector();
        Vector3f up = camera.getUpVector();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (SpaceMotes.Mote mote : motes) {
                emit(buffer, pose, mote, left, up);
            }
        } finally {
            tesselator.end();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * @param level the client's world
     * @param position the camera in it
     * @param velocityX the camera's velocity in metres a second
     * @param velocityY the camera's velocity
     * @param velocityZ the camera's velocity
     * @param motionReduced whether to draw dots rather than streaks
     * @return the motes to draw: none inside a ship's box, none under a roof
     */
    public static List<SpaceMotes.Mote> outdoors(ClientLevel level, Vec3 position, double velocityX, double velocityY,
            double velocityZ, boolean motionReduced) {
        List<HullBox> hulls = new ArrayList<>();
        ClientShips.engine().visitDrawnShips(level, (shipToWorld, blocks, shapes) -> {
            HullBox hull = HullBox.drawn(shipToWorld, new AABBd(blocks.minX, blocks.minY, blocks.minZ, blocks.maxX,
                    blocks.maxY, blocks.maxZ));
            if (hull.near(position.x, position.y, position.z, SpaceMotes.FAR_FADE_METRES + SpaceMotes.MAX_STREAK)) {
                hulls.add(hull);
            }
            return true;
        });
        SpaceMotes.Indoors roofs = SpaceMotes.underRoofs(
                (x, z) -> level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
        return SpaceMotes.outdoors(
                SpaceMotes.around(position.x, position.y, position.z, velocityX, velocityY, velocityZ, motionReduced),
                position.x, position.y, position.z, (ax, ay, az, bx, by, bz) -> roofs.covers(ax, ay, az, bx, by, bz)
                        || hulls.stream().anyMatch(hull -> hull.crosses(ax, ay, az, bx, by, bz)));
    }

    /** One mote: a thin quad from the mote back along the streak, widened across it toward the camera. */
    private static void emit(BufferBuilder buffer, Matrix4f pose, SpaceMotes.Mote mote, Vector3f left, Vector3f up) {
        float ax = mote.x();
        float ay = mote.y();
        float az = mote.z();
        float bx = ax - mote.sx();
        float by = ay - mote.sy();
        float bz = az - mote.sz();
        // Across the streak and facing the camera; a dot (no motion) uses the camera's own axes.
        float wx = mote.sy() * az - mote.sz() * ay;
        float wy = mote.sz() * ax - mote.sx() * az;
        float wz = mote.sx() * ay - mote.sy() * ax;
        float length = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
        int alpha = Math.max(0, Math.min(255, Math.round(mote.alpha() * 120.0f)));
        if (length < 1.0e-4f) {
            float l = WIDTH * 1.5f;
            vertex(buffer, pose, ax + (left.x() + up.x()) * l, ay + (left.y() + up.y()) * l,
                    az + (left.z() + up.z()) * l, alpha);
            vertex(buffer, pose, ax + (-left.x() + up.x()) * l, ay + (-left.y() + up.y()) * l,
                    az + (-left.z() + up.z()) * l, alpha);
            vertex(buffer, pose, ax + (-left.x() - up.x()) * l, ay + (-left.y() - up.y()) * l,
                    az + (-left.z() - up.z()) * l, alpha);
            vertex(buffer, pose, ax + (left.x() - up.x()) * l, ay + (left.y() - up.y()) * l,
                    az + (left.z() - up.z()) * l, alpha);
            return;
        }
        float scale = WIDTH / length;
        wx *= scale;
        wy *= scale;
        wz *= scale;
        vertex(buffer, pose, ax + wx, ay + wy, az + wz, alpha);
        vertex(buffer, pose, ax - wx, ay - wy, az - wz, alpha);
        vertex(buffer, pose, bx - wx, by - wy, bz - wz, 0);
        vertex(buffer, pose, bx + wx, by + wy, bz + wz, 0);
    }

    private static void vertex(BufferBuilder buffer, Matrix4f pose, float x, float y, float z, int alpha) {
        buffer.vertex(pose, x, y, z).color(205, 215, 230, alpha).endVertex();
    }
}

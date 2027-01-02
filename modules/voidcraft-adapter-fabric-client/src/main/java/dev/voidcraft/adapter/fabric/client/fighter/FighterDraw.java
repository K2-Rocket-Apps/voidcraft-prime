package dev.voidcraft.adapter.fabric.client.fighter;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * Coloured quads in the world, drawn from the camera. What is further away than the game's far plane allows is drawn
 * nearer and smaller, which looks the same: the arena is 1,240 m across whatever the render distance is.
 */
final class FighterDraw {

    private final Matrix4f matrix;
    private final WorldPoint eye;
    private final double limit;
    private BufferBuilder buffer;

    FighterDraw(Matrix4f matrix, WorldPoint eye, double limit) {
        this.matrix = matrix;
        this.eye = eye;
        this.limit = limit;
    }

    /** @param glow adds light and hides nothing; otherwise solid */
    void begin(boolean glow) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        if (glow) {
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        } else {
            RenderSystem.defaultBlendFunc();
        }
        RenderSystem.depthMask(!glow);
        buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
    }

    void end() {
        BufferUploader.drawWithShader(buffer.end());
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
    }

    /** @return how much nearer something at this distance is drawn, 1 when it is not */
    private double nearer(double distance) {
        return distance <= limit ? 1 : limit * (1.5 - 0.5 * limit / distance) / distance;
    }

    void vertex(WorldPoint at, int rgb, double alpha) {
        WorldVector v = at.minus(eye);
        double s = nearer(v.length());
        buffer.vertex(matrix, (float) (v.x() * s), (float) (v.y() * s), (float) (v.z() * s))
                .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (255 * FighterMath.clamp(alpha, 0, 1)))
                .endVertex();
    }

    void quad(WorldPoint a, WorldPoint b, WorldPoint c, WorldPoint d, int rgb, double alpha) {
        vertex(a, rgb, alpha);
        vertex(b, rgb, alpha);
        vertex(c, rgb, alpha);
        vertex(d, rgb, alpha);
    }

    /** A line of light between two points that faces the camera. */
    void streak(WorldPoint from, WorldPoint to, double width, int rgb, double alphaFrom, double alphaTo) {
        WorldVector side = FighterMath.unit(to.minus(from).cross(from.minus(eye)));
        // Close to the eye it is thinner, so that what passes the camera does not fill the picture.
        WorldVector w = side.scaled(width / 2 * Math.min(1, from.distanceTo(eye) / 30));
        WorldVector x = side.scaled(width / 2 * Math.min(1, to.distanceTo(eye) / 30));
        vertex(from.plus(w), rgb, alphaFrom);
        vertex(from.plus(w.scaled(-1)), rgb, alphaFrom);
        vertex(to.plus(x.scaled(-1)), rgb, alphaTo);
        vertex(to.plus(x), rgb, alphaTo);
    }

    /** A soft round light that faces the camera. */
    void glow(WorldPoint at, double radius, int rgb, double alpha) {
        Rotation view = FighterView.turn();
        WorldVector x = view.rotate(FighterMath.LEFT).scaled(radius);
        WorldVector y = view.rotate(FighterMath.UP).scaled(radius);
        int sides = 10;
        for (int i = 0; i < sides; i += 2) {
            vertex(at, rgb, alpha);
            for (int k = 0; k < 3; k++) {
                double a = 2 * Math.PI * (i + k) / sides;
                vertex(at.plus(x.scaled(Math.cos(a))).plus(y.scaled(Math.sin(a))), rgb, 0);
            }
        }
    }
}

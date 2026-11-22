package dev.voidcraft.adapter.fabric.client.navigation;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.space.CelestialTextures;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A body's real look as a turning cube on the star map (Issue #43, the owner's star map extra): its six surface faces
 * painted by {@link CelestialTextures}, the same painting the sky draws on the body's cube (ADR-0126 D4), lit from one
 * side, turning slowly and turned further by a drag. The atlas's alpha is emitted light, not opacity, so the map keeps
 * its own opaque copy, painted off the render thread; until it is ready the cube is drawn in the body's tint.
 *
 * <p>Render thread only. At most {@link #MAX_TEXTURES} bodies are kept, more than a map page holds (a page draws every
 * surveyed body at once, so a smaller cache would close and repaint textures every frame); the oldest is let go. A
 * body whose painting failed is drawn in its tint and not painted again.
 */
final class PlanetModel {

    static final int MAX_TEXTURES = 48;
    private static final Map<CelestialKey, DynamicTexture> TEXTURES = new LinkedHashMap<>();
    private static final Map<CelestialKey, CompletableFuture<int[]>> PAINTING = new HashMap<>();
    private static final java.util.Set<CelestialKey> FAILED = new java.util.HashSet<>();
    /** The light's direction, toward the light: upper left and in front. */
    private static final Vector3f LIGHT = new Vector3f(-0.55f, 0.6f, 0.58f).normalize();

    private PlanetModel() {
    }

    /**
     * Draws one body's cube.
     *
     * @param graphics where
     * @param key the body
     * @param category its surface, which picks its painting; empty draws its tint only
     * @param tint its tint, {@code 0xRRGGBB}
     * @param cx the centre's x
     * @param cy the centre's y
     * @param half half the cube's edge, pixels
     * @param spin its turn about its axis, radians
     * @param tilt its tilt toward the viewer, radians
     */
    static void draw(GuiGraphics graphics, CelestialKey key, Optional<SurfaceCategory> category, int tint, float cx,
            float cy, float half, float spin, float tilt) {
        Optional<DynamicTexture> texture = category.flatMap(surface -> texture(key, surface));
        Quaternionf turn = new Quaternionf().rotateX(tilt).rotateY(spin);
        Matrix4f pose = graphics.pose().last().pose();
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        if (texture.isPresent()) {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, texture.get().getId());
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        } else {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        }
        float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int face = 0; face < 6; face++) {
            Vector3f normal = turn.transform(point(face, 0, 0));
            float light = 0.32f + 0.68f * Math.max(0f, normal.dot(LIGHT));
            int r = texture.isPresent() ? 255 : (tint >> 16) & 0xFF;
            int g = texture.isPresent() ? 255 : (tint >> 8) & 0xFF;
            int b = texture.isPresent() ? 255 : tint & 0xFF;
            for (float[] corner : corners) {
                Vector3f p = turn.transform(point(face, corner[0], corner[1]));
                float x = cx + p.x * half;
                float y = cy - p.y * half;
                float z = 400f + p.z * half;
                if (texture.isPresent()) {
                    float u = ((face % 3) + (corner[0] + 1f) / 2f) / 3f;
                    float v = ((face / 3) + (1f - (corner[1] + 1f) / 2f)) / 2f;
                    buffer.vertex(pose, x, y, z).uv(u, v).color(shade(r, light), shade(g, light), shade(b, light),
                            255).endVertex();
                } else {
                    buffer.vertex(pose, x, y, z).color(shade(r, light), shade(g, light), shade(b, light), 255)
                            .endVertex();
                }
            }
        }
        BufferUploader.drawWithShader(buffer.end());
        RenderSystem.enableCull();
        // The cube's own faces needed depth; what is drawn after it (labels, cards, a nearer body, painted far to
        // near) must not be hidden by it.
        RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, net.minecraft.client.Minecraft.ON_OSX);
        RenderSystem.disableDepthTest();
    }

    private static int shade(int channel, float light) {
        return Math.min(255, Math.round(channel * light));
    }

    /** A point on the unit cube's face, laid out as {@link CelestialTextures} lays its atlas. */
    private static Vector3f point(int face, float a, float b) {
        return switch (face) {
            case 0 -> new Vector3f(1f, b, a);
            case 1 -> new Vector3f(-1f, b, a);
            case 2 -> new Vector3f(a, 1f, b);
            case 3 -> new Vector3f(a, -1f, b);
            case 4 -> new Vector3f(a, b, 1f);
            default -> new Vector3f(a, b, -1f);
        };
    }

    private static Optional<DynamicTexture> texture(CelestialKey key, SurfaceCategory category) {
        DynamicTexture done = TEXTURES.get(key);
        if (done != null) {
            return Optional.of(done);
        }
        if (FAILED.contains(key)) {
            return Optional.empty();
        }
        CompletableFuture<int[]> painting = PAINTING.computeIfAbsent(key, ignored -> CompletableFuture
                .supplyAsync(() -> CelestialTextures.paint(key, category), Util.backgroundExecutor()));
        if (!painting.isDone()) {
            return Optional.empty();
        }
        PAINTING.remove(key);
        if (painting.isCompletedExceptionally() || painting.isCancelled()) {
            FAILED.add(key);
            return Optional.empty();
        }
        int[] argb = painting.join();
        NativeImage image = new NativeImage(CelestialTextures.WIDTH, CelestialTextures.HEIGHT, false);
        for (int y = 0; y < CelestialTextures.HEIGHT; y++) {
            for (int x = 0; x < CelestialTextures.WIDTH; x++) {
                int c = argb[y * CelestialTextures.WIDTH + x];
                // Opaque, with emitted light brightening the texel rather than making it see-through.
                int glow = (c >>> 24) & 0xFF;
                int r = Math.min(255, ((c >> 16) & 0xFF) + glow / 3);
                int g = Math.min(255, ((c >> 8) & 0xFF) + glow / 3);
                int b = Math.min(255, (c & 0xFF) + glow / 3);
                image.setPixelRGBA(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
            }
        }
        DynamicTexture texture = new DynamicTexture(image);
        if (TEXTURES.size() >= MAX_TEXTURES) {
            CelestialKey oldest = TEXTURES.keySet().iterator().next();
            TEXTURES.remove(oldest).close();
        }
        TEXTURES.put(key, texture);
        return Optional.of(texture);
    }
}

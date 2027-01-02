package dev.voidcraft.adapter.fabric.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

/**
 * What light of our own is drawn into before it is laid over the picture, for the shield and for the engines: a copy of
 * the world so far with its depth, a layer that can hold more than white, and four small pictures for its glow.
 *
 * <p>The layer has no depth of its own. Every shader that draws into it drops what the copied depth says is hidden.
 *
 * <p>One set of pictures for the player's own view and one for each size of viewscreen, which is drawn in the same
 * frame. A viewscreen's picture may fill only the lower left of what it is drawn on, so everything here is of the
 * picture's size.
 *
 * <p>The shield and the engines draw into the same light, and it is laid over the world once, after both. Laid one
 * after the other, a ship's exhaust would cover the near side of the shield it burns behind, since neither leaves a
 * depth.
 *
 * <p>Every view begins with nothing in its light, whatever the last one left: a view that failed before its light was
 * laid over leaves nothing for the next. A renderer that fails after it began to draw into the light drops it, so that
 * what it half drew is not laid over; a failure while laying it over is told to everyone who drew, and each falls back.
 *
 * <p>Whoever draws with this ends with {@link #done}, however it went. Render thread only.
 */
public final class LightLayer {

    private static final LightLayer MAIN = new LightLayer();
    /** The viewscreens', the last used last. */
    private static final List<LightLayer> NESTED = new ArrayList<>();
    private static final int MOST_NESTED = 4;
    /** What every shader of the game's own declares. */
    private static final BlendMode VANILLA = new BlendMode(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL14.GL_FUNC_ADD);
    private static final BlendMode OPAQUE = new BlendMode();
    private static BufferBuilder corners;
    private static VertexBuffer whole;

    private static final ResourceLocation AFTER_SUNLIGHT = new ResourceLocation("voidcraft", "light_after_sunlight");
    private static final ResourceLocation LAID_OVER = new ResourceLocation("voidcraft", "light_laid_over");
    private static final ResourceLocation FINISHED = new ResourceLocation("voidcraft", "light_finished");
    private static boolean laysOver;

    /** How many times smaller than the view each glow picture is: a near glow, then a wide one. */
    private static final int[] SMALLER = {4, 4, 16, 16};

    private TextureTarget scene;
    private boolean depthCopies;
    private int world;
    private RenderTarget main;
    /** Who drew into the light in this view, and what lays it over the world. */
    private final Book<ShaderInstance> book = new Book<>();
    private final Picture light = new Picture();
    private final Picture[] glow = {new Picture(), new Picture(), new Picture(), new Picture()};

    /** A picture whose light can go past white. */
    private static final class Picture {
        private int texture;
        private int frame;
        private int width;
        private int height;

        private void bind() {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, frame);
            GlStateManager._viewport(0, 0, width, height);
        }

        private void size(int wide, int high) {
            if (texture != 0 && width == wide && height == high) {
                return;
            }
            if (texture == 0) {
                texture = GlStateManager._genTexture();
                frame = GlStateManager.glGenFramebuffers();
            }
            width = wide;
            height = high;
            GlStateManager._bindTexture(texture);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GlStateManager._texImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, wide, high, 0, GL11.GL_RGBA,
                    GL11.GL_FLOAT, (IntBuffer) null);
            GlStateManager._bindTexture(0);
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, frame);
            GlStateManager._glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture, 0);
            if (GlStateManager.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("no " + wide + " by " + high + " picture for our light");
            }
        }
    }

    private LightLayer() {
    }

    /**
     * What one view's light holds, kept apart from the pictures so that it can be checked without OpenGL.
     *
     * @param <S> a shader
     */
    static final class Book<S> {
        private boolean lit;
        private S blur;
        private S over;
        private final List<Consumer<Throwable>> drawers = new ArrayList<>();

        /** A view begins, or what is in the light is dropped: nothing of it is laid over. */
        void begin() {
            lit = false;
            blur = null;
            over = null;
            drawers.clear();
        }

        /** What a renderer that fails half way calls: what it drew into the light is not laid over. */
        void drop() {
            begin();
        }

        /**
         * Someone draws into the light.
         *
         * @return whether the light must be cleared first: nobody drew into it before in this view
         */
        boolean draw(S blur, S over, Consumer<Throwable> failed) {
            boolean first = !lit;
            lit = true;
            this.blur = blur;
            this.over = over;
            if (!drawers.contains(failed)) {
                drawers.add(failed);
            }
            return first;
        }

        /** @return how to lay the light over the world, once a view; null when there is nothing to lay */
        Laying<S> lay() {
            Laying<S> laying = lit && blur != null && over != null ? new Laying<>(blur, over, List.copyOf(drawers))
                    : null;
            begin();
            return laying;
        }
    }

    /**
     * How a view's light is laid over the world.
     *
     * @param blur one pass of the glow's blur
     * @param over the composite
     * @param drawers whom to tell if it fails
     * @param <S> a shader
     */
    record Laying<S>(S blur, S over, List<Consumer<Throwable>> drawers) {

        void failed(Throwable failure) {
            for (Consumer<Throwable> drawer : drawers) {
                drawer.accept(failure);
            }
        }
    }

    /**
     * Has something that shines drawn after everything else in the world, the sunlight in space last of all: that dims
     * whatever stands before a hull by how the hull is lit, and turned a white glow over a dark one into grey paint.
     */
    public static void drawsLast(WorldRenderEvents.Last drawn) {
        WorldRenderEvents.LAST.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER_SUNLIGHT);
        WorldRenderEvents.LAST.register(AFTER_SUNLIGHT, drawn);
        laidOver();
    }

    /**
     * Has the light of every view laid over the world at its end, for something that draws into it earlier than last.
     * Called once more it does nothing.
     */
    public static void laidOver() {
        if (!laysOver) {
            laysOver = true;
            WorldRenderEvents.START.register(context -> now().book.begin());
            WorldRenderEvents.LAST.addPhaseOrdering(AFTER_SUNLIGHT, LAID_OVER);
            WorldRenderEvents.LAST.register(LAID_OVER, context -> now().layOver());
        }
    }

    /**
     * Has something that reads the finished picture of the world, a recorder, called once every light is laid over it.
     */
    public static void finished(WorldRenderEvents.Last reader) {
        WorldRenderEvents.LAST.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER_SUNLIGHT);
        WorldRenderEvents.LAST.addPhaseOrdering(AFTER_SUNLIGHT, LAID_OVER);
        WorldRenderEvents.LAST.addPhaseOrdering(LAID_OVER, FINISHED);
        WorldRenderEvents.LAST.register(FINISHED, reader);
    }

    /** Lays the light of this view over the world, when anything was drawn into it. */
    private void layOver() {
        Laying<ShaderInstance> laying = book.lay();
        if (laying == null) {
            return;
        }
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            glow(laying.blur(), laying.over());
        } catch (RuntimeException | LinkageError failure) {
            laying.failed(failure);
        } finally {
            VertexBuffer.unbind();
            done();
            world();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** The pictures of the view being drawn now. */
    public static LightLayer now() {
        if (!RenderPass.secondary()) {
            return MAIN;
        }
        RenderTarget view = Minecraft.getInstance().getMainRenderTarget();
        LightLayer found = null;
        for (LightLayer each : NESTED) {
            if (each.scene == null || each.scene.width == view.viewWidth && each.scene.height == view.viewHeight) {
                found = each;
            }
        }
        if (found == null) {
            // Past the most there may be, the one longest unused changes its size.
            found = NESTED.size() < MOST_NESTED ? new LightLayer() : NESTED.get(0);
        }
        NESTED.remove(found);
        NESTED.add(found);
        return found;
    }

    /**
     * Gives the game its blending back, after shaders of ours that declare another.
     *
     * <p>The game keeps the blend the last shader declared, and sets a shader's own only when that differs. All of its
     * shaders declare the same, so it never does, and what is set by hand holds. It takes a new one in only on the way
     * from or to no blending, though: left with one of ours it finds every shader of its own to differ and overrules
     * what was set by hand for it, and the vignette, which is drawn so, came out as a black screen.
     */
    public static void done() {
        OPAQUE.apply();
        VANILLA.apply();
    }

    /**
     * Makes every picture fit the view and copies the world so far, and leaves the world bound to draw on.
     *
     * @return whether the depth was copied; without it nothing here can be drawn. A shader pack may keep it in a form
     *     that does not copy
     */
    public boolean take() {
        main = Minecraft.getInstance().getMainRenderTarget();
        int bound = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        world = bound == 0 ? main.frameBufferId : bound;
        try {
            return copy();
        } finally {
            world();
        }
    }

    private boolean copy() {
        int width = main.viewWidth;
        int height = main.viewHeight;
        boolean fresh = scene == null || scene.width != width || scene.height != height;
        if (scene == null) {
            scene = new TextureTarget(width, height, true, Minecraft.ON_OSX);
        } else if (fresh) {
            scene.resize(width, height, Minecraft.ON_OSX);
        }
        if (fresh) {
            scene.setFilterMode(GL11.GL_LINEAR);
            light.size(width, height);
            for (int i = 0; i < glow.length; i++) {
                glow[i].size(Math.max(1, width / SMALLER[i]), Math.max(1, height / SMALLER[i]));
            }
            // Whatever was wrong before this is not this copy's doing.
            for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
                continue;
            }
        }
        if (!fresh && !depthCopies) {
            return false;
        }
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, world);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, scene.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, width, height, 0, 0, width, height,
                GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        if (fresh) {
            depthCopies = GL11.glGetError() == GL11.GL_NO_ERROR;
        }
        return depthCopies;
    }

    /** The world as it was copied. */
    public int scene() {
        return scene.getColorTextureId();
    }

    public int depth() {
        return scene.getDepthTextureId();
    }

    public int width() {
        return scene.width;
    }

    public int height() {
        return scene.height;
    }

    /** Draws on the world again. */
    public void world() {
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, world);
        GlStateManager._viewport(0, 0, main.viewWidth, main.viewHeight);
    }

    /**
     * Draws on the light from here, each thing adding to what is there: none, for the first to draw in a view.
     *
     * @param blur the shader of one pass of the glow's blur
     * @param over the shader that lays the light and its glow over the world, after everyone has drawn
     * @param failed what to tell should laying it over fail, so the caller falls back from the next frame
     */
    public void light(ShaderInstance blur, ShaderInstance over, Consumer<Throwable> failed) {
        boolean first = book.draw(blur, over, failed);
        light.bind();
        if (first) {
            GlStateManager._clearColor(0, 0, 0, 0);
            GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        }
        blend(GlStateManager.DestFactor.ONE);
    }

    /** What a renderer that fails after {@link #light} calls: what is in the light is not laid over. */
    public void drop() {
        book.drop();
    }

    /**
     * Blurs the light, near and wide, and lays all three over the world, by day as something that also stands before
     * it. Leaves the world bound.
     */
    private void glow(ShaderInstance blur, ShaderInstance over) {
        blend(GlStateManager.DestFactor.ZERO);
        int from = light.texture;
        for (int i = 0; i < glow.length; i++) {
            Picture to = glow[i];
            to.bind();
            blur.safeGetUniform("Mode").set(0.0f);
            blur.setSampler("Light", from);
            blur.setSampler("Near", from);
            blur.setSampler("Wide", from);
            boolean across = i % 2 == 0;
            blur.safeGetUniform("Step").set(across ? 1.3f / to.width : 0.0f, across ? 0.0f : 1.3f / to.height);
            screen(blur);
            from = to.texture;
        }
        world();
        blend(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        over.safeGetUniform("Mode").set(1.0f);
        over.safeGetUniform("Day").set(day());
        over.setSampler("Scene", scene());
        over.setSampler("Light", light.texture);
        over.setSampler("Near", glow[1].texture);
        over.setSampler("Wide", glow[3].texture);
        screen(over);
    }

    /** @return how light the day is where the player is: the light is laid over the world by it */
    public static float day() {
        ClientLevel level = Minecraft.getInstance().level;
        return level == null ? 0.0f : day(level.dimensionType().hasSkyLight(), level.getSkyDarken(1.0f));
    }

    /**
     * How light the day is, 0 at night and wherever there is no sky to light it, 1 at noon.
     *
     * @param skyLight whether the level has sky light at all
     * @param darkening the level's sky brightness, {@code ClientLevel.getSkyDarken}: 0.2 at night to 1 at noon
     */
    static float day(boolean skyLight, float darkening) {
        if (!skyLight || !(darkening > 0.2f)) {
            return 0.0f;
        }
        // The sky's own light never falls below a fifth.
        return Math.min(1.0f, (darkening - 0.2f) / 0.6f);
    }

    /** The same blend the shader's JSON declares, so it does not matter whether the shader sets it again. */
    public static void blend(GlStateManager.DestFactor behind) {
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, behind);
    }

    /** Draws one shader over the whole picture. */
    public static void screen(ShaderInstance shader) {
        if (whole == null) {
            whole = triangles(new float[] {-1, -1, 0, 3, -1, 0, -1, 3, 0});
        }
        whole.bind();
        whole.drawWithShader(new Matrix4f(), new Matrix4f(), shader);
    }

    /** A mesh that stays on the card, three numbers a corner, three corners a triangle. */
    public static VertexBuffer triangles(float[] corners) {
        BufferBuilder buffer = corners(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
        for (int i = 0; i < corners.length; i += 3) {
            buffer.vertex(corners[i], corners[i + 1], corners[i + 2]).endVertex();
        }
        return upload(buffer);
    }

    /**
     * Where a mesh's corners are written on their way to the card, begun afresh. The game's builder never gives back
     * the memory it takes, so there is one for all of them; it grows by itself.
     */
    public static BufferBuilder corners(VertexFormat.Mode mode, VertexFormat format) {
        if (corners == null) {
            corners = new BufferBuilder(1 << 16);
        }
        if (corners.building()) {
            // What wrote the last one failed half way.
            corners.discard();
        }
        corners.begin(mode, format);
        return corners;
    }

    /** Puts a finished mesh on the card. */
    public static VertexBuffer upload(BufferBuilder buffer) {
        VertexBuffer mesh = new VertexBuffer(VertexBuffer.Usage.STATIC);
        mesh.bind();
        mesh.upload(buffer.end());
        VertexBuffer.unbind();
        return mesh;
    }
}

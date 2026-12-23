package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientState;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.space.SunVisibility;
import dev.voidcraft.client.warp.BorePlain;
import dev.voidcraft.client.warp.BoreUniforms;
import dev.voidcraft.client.warp.FarFirst;
import dev.voidcraft.client.warp.OutsideCubes;
import dev.voidcraft.client.warp.OutsidePlain;
import dev.voidcraft.client.warp.OutsideUniforms;
import dev.voidcraft.client.warp.OutsideView;
import dev.voidcraft.client.warp.ShotAwayHulls;
import dev.voidcraft.client.warp.WarpOutsideConductor;
import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What someone outside a ship sees as she goes to warp or comes out of it (Boreshot, ADR-0171 Amendment 9): the cage
 * of blocks, the door, the shot and what is left of it, from the server's {@code voidcraft:warp_event}s alone.
 * {@link WarpOutsideConductor} turns them into frames; this draws them in the world, once its solid blocks and entities
 * are there and before glass.
 *
 * <p>The cage is one buffer that never changes: {@code warp_cubes} places every block from its number and the clock.
 * The light is a few boxes and squares ({@code warp_cards}), and {@code warp_shine} lays it on the hulls near by. For
 * each ship that is one draw of blocks, coarse when she is far off or graphics are Fast, at most
 * {@link WarpOutsideConductor#MAX_CARDS} shapes of light, and one screen-filling draw while the shot is bright. Under a
 * shader pack, without the shaders or with {@code -Dvoidcraft.warp.sky=plain}, {@link OutsidePlain} is drawn instead.
 *
 * <p>Buffers are made when a ship is first seen, and freed on a resource reload and a disconnect. Render thread only.
 */
public final class WarpOutsideRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    private static final boolean SHOWN = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.visuals"));
    private static final boolean PLAIN = "plain".equalsIgnoreCase(System.getProperty("voidcraft.warp.sky"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    /** The most ships whose light is laid on what is near them in one view, the brightest things seen first. */
    private static final int MAX_SHINING = 2;
    /** The least of the shot's light worth a draw over the whole picture. */
    private static final float DIMMEST = .02f;

    private static final WarpOutsideConductor OUTSIDE = new WarpOutsideConductor();
    private static final ShotAwayHulls STANDING = new ShotAwayHulls();
    private static final OutsidePlain FACES = new OutsidePlain();
    private static final FarFirst FAR_FIRST = new FarFirst(OutsidePlain.MAX_FACES);
    private static final OutsideView[] VIEWS = new OutsideView[WarpOutsideConductor.MAX_SEEN];
    private static final Frame[] FRAMES = new Frame[WarpOutsideConductor.MAX_SEEN];
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Matrix4f POSE = new Matrix4f();
    private static final float[] COLUMNS = new float[16];
    private static final float[] SUNLIGHT = new float[3];
    private static final float[] SHAKE = new float[2];
    private static final ToShader UNIFORMS = new ToShader();

    private static ShaderInstance cubes;
    private static ShaderInstance cards;
    private static ShaderInstance shine;
    private static VertexBuffer fineCage;
    private static VertexBuffer coarseCage;
    private static VertexBuffer box;
    private static VertexBuffer square;
    private static RenderTarget copy;
    private static boolean failedOnce;
    private static long counted;

    static {
        for (int i = 0; i < VIEWS.length; i++) {
            VIEWS[i] = new OutsideView();
        }
    }

    private WarpOutsideRenderer() {
    }

    /** Registers the shaders and the draw. Called once at client start. */
    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            // The last reload's shaders are closed by this one, and the buffers are made again when next needed.
            cubes = null;
            cards = null;
            shine = null;
            release();
            load(context, "warp_cubes", DefaultVertexFormat.POSITION_TEX, shader -> cubes = shader);
            load(context, "warp_cards", DefaultVertexFormat.POSITION, shader -> cards = shader);
            load(context, "warp_shine", DefaultVertexFormat.POSITION, shader -> shine = shader);
        });
        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(WarpOutsideRenderer::render);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (STANDING.any() && STANDING.tick(WarpClient.now(), ship -> hull(client.level, ship))) {
                VsShipHide.refresh();
            }
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            VertexFormat format, Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), format, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("The warp's {} shader did not load; ships going to warp are drawn without it", name, failure);
        }
    }

    /**
     * Takes one of the server's events, any but turbulence.
     *
     * @param event the event
     * @param now {@link WarpClient#now}
     * @return whether it tells of something new, and not only that a wait goes on
     */
    static boolean heard(Warp.Event event, long now) {
        boolean news = OUTSIDE.news(event);
        OUTSIDE.add(event, now);
        return news;
    }

    /**
     * A ship was fired away: the hull this client still has standing there is not drawn any more.
     *
     * @param event the event of it, any but turbulence
     * @param now {@link WarpClient#now}
     */
    static void fired(Warp.Event event, long now) {
        Level level = Minecraft.getInstance().level;
        if (!SHOWN || level == null || event.kind() != Warp.EventKind.DEPART) {
            return;
        }
        List<ShotAwayHulls.Hull> near = new ArrayList<>();
        for (long ship : VsClientShipTransforms.shipsNear(level, event.x(), event.y(), event.z(), event.radius())) {
            ShotAwayHulls.Hull hull = hull(level, ship);
            if (hull != null) {
                near.add(hull);
            }
        }
        if (STANDING.shot(event, now, near) && DIAGNOSTICS) {
            LOGGER.info("WARP-OUTSIDE her hull is still here: hidden until it is taken away");
        }
    }

    /** Where a hull is on this client, by its box; null when it has none of that number. */
    private static ShotAwayHulls.Hull hull(Level level, long ship) {
        BlockRegion extent = VsClientShipTransforms.blockExtent(level, ship).orElse(null);
        Matrix4dc place = VsClientShipTransforms.tickShipToWorld(level, ship).orElse(null);
        if (extent == null || place == null) {
            return null;
        }
        double halfX = (extent.max().x() - extent.min().x() + 1) / 2.0;
        double halfY = (extent.max().y() - extent.min().y() + 1) / 2.0;
        double halfZ = (extent.max().z() - extent.min().z() + 1) / 2.0;
        Vector3d middle = place.transformPosition(new Vector3d(extent.min().x() + halfX, extent.min().y() + halfY,
                extent.min().z() + halfZ));
        return new ShotAwayHulls.Hull(ship, middle.x, middle.y, middle.z, halfX, halfY, halfZ);
    }

    /**
     * @param ship a ship's engine id
     * @return whether she was fired away a moment ago and only the engine still has her standing here
     */
    public static boolean shotAway(long ship) {
        return STANDING.hides(ship);
    }

    /** @return whether any ship was */
    public static boolean anyShotAway() {
        return STANDING.any();
    }

    /** Forgets every ship and frees the buffers: a join or a disconnect. */
    static void forget() {
        STANDING.clear();
        OUTSIDE.clear();
        release();
    }

    private static void release() {
        for (VertexBuffer buffer : new VertexBuffer[] {fineCage, coarseCage, box, square}) {
            if (buffer != null) {
                buffer.close();
            }
        }
        fineCage = null;
        coarseCage = null;
        box = null;
        square = null;
        if (copy != null) {
            copy.destroyBuffers();
            copy = null;
        }
    }

    /**
     * Shakes the view with a shot fired near it, where the game tilts it for a hit.
     *
     * @param pose the view's pose
     */
    public static void shakeView(PoseStack pose) {
        Minecraft client = Minecraft.getInstance();
        if (!SHOWN || client.level == null || !client.level.dimension().equals(SpaceDimension.LEVEL)) {
            return;
        }
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        OUTSIDE.shake(WarpClient.now(), AccessibilityHolder.get(), eye.x, eye.y, eye.z, SHAKE);
        if (SHAKE[0] != 0 || SHAKE[1] != 0) {
            pose.mulPose(Axis.YP.rotation(SHAKE[0]));
            pose.mulPose(Axis.XP.rotation(SHAKE[1]));
        }
    }

    private static void render(WorldRenderContext context) {
        if (!SHOWN || context.world() == null || context.matrixStack() == null
                || !context.world().dimension().equals(SpaceDimension.LEVEL)) {
            return;
        }
        long now = WarpClient.now();
        int told = OUTSIDE.count(now);
        if (told == 0) {
            return;
        }
        Vec3 eye = context.camera().getPosition();
        POSE.set(context.matrixStack().last().pose());
        CLIP.set(context.projectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(POSE).get(COLUMNS);
        int height = Math.max(1, RenderPass.viewportHeightPixels());
        int seen = 0;
        for (int i = 0; i < told; i++) {
            Frame frame = OUTSIDE.frame(i, now, AccessibilityHolder.get());
            if (VIEWS[seen].look(frame, COLUMNS, eye.x, eye.y, eye.z, height)) {
                FRAMES[seen++] = frame;
            }
        }
        starlight(seen);
        boolean fancy = Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST
                && !RenderPass.secondary();
        try {
            if (cubes == null || cards == null || PLAIN || SpaceVisualSettings.shaderPackActive()) {
                plain(seen);
            } else {
                if (fancy && shine != null) {
                    shine(seen);
                }
                blocks(seen, fancy);
                light(seen, fancy);
            }
        } catch (RuntimeException failure) {
            if (!failedOnce) {
                failedOnce = true;
                LOGGER.warn("Drawing a ship going to warp failed; this is said once", failure);
            }
        } finally {
            VertexBuffer.unbind();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** Where the star is from each ship, and its light: the same as falls on her hull. */
    private static void starlight(int seen) {
        SunVisibility.Sunlight star = SunVisibility.of(SkyProjectionClientState.current(),
                AccessibilityHolder.get().colorSafePalette()).orElse(null);
        for (int c = 0; c < 3; c++) {
            SUNLIGHT[c] = star == null ? 0
                    : (float) star.visible() * (.55f + .45f * (star.rgb() >> 16 - 8 * c & 0xFF) / 255f);
        }
        WorldVector toward = star == null ? null : star.direction();
        for (int i = 0; i < seen; i++) {
            VIEWS[i].light(toward == null ? 0 : toward.x(), toward == null ? 1 : toward.y(),
                    toward == null ? 0 : toward.z());
        }
    }

    /** One draw a ship. What they write in alpha tells the sunlight pass that they are lit already. */
    private static void blocks(int seen, boolean fancy) {
        for (int i = 0; i < seen; i++) {
            Frame frame = FRAMES[i];
            if (frame.fade <= 0 || frame.built <= 0 || !VIEWS[i].cageInView(frame)) {
                continue;
            }
            boolean fine = fancy && VIEWS[i].fine(frame);
            OutsideUniforms.cubes(frame, VIEWS[i], SUNLIGHT, UNIFORMS.of(cubes));
            VertexBuffer cage = fine ? fineCage() : coarseCage();
            cage.bind();
            cubes.apply();
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            cage.draw();
            cubes.clear();
            if (DIAGNOSTICS && System.nanoTime() - counted > 1_000_000_000L) {
                counted = System.nanoTime();
                LOGGER.info("WARP-OUTSIDE ships={} blocks={} shapes={} seconds={}", seen, OutsideCubes.blocks(fine),
                        frame.cardCount, frame.seconds);
            }
        }
    }

    /** The shapes of light: added to what is there, and hidden by what is in front of them. */
    private static void light(int seen, boolean fancy) {
        for (int i = 0; i < seen; i++) {
            Frame frame = FRAMES[i];
            for (int c = 0; c < frame.cardCount; c++) {
                Card card = frame.cards[c];
                OutsideUniforms.card(card, VIEWS[i], fancy ? OutsideUniforms.STEPS : OutsideUniforms.FAST_STEPS,
                        UNIFORMS.of(cards));
                VertexBuffer shape = card.kind == Card.BEAM ? box() : square();
                shape.bind();
                cards.apply();
                RenderSystem.enableBlend();
                RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                RenderSystem.colorMask(true, true, true, false);
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.depthMask(false);
                if (card.kind == Card.BEAM) {
                    RenderSystem.enableCull();
                } else {
                    RenderSystem.disableCull();
                }
                shape.draw();
                cards.clear();
            }
        }
        RenderSystem.colorMask(true, true, true, true);
    }

    /** The shot's light on hulls near her, over the whole picture, while it is bright enough to be seen. */
    private static void shine(int seen) {
        int left = MAX_SHINING;
        for (int i = 0; i < seen && left > 0; i++) {
            Frame frame = FRAMES[i];
            if (Math.max(frame.light[0], Math.max(frame.light[1], frame.light[2])) < DIMMEST) {
                continue;
            }
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            if (left-- == MAX_SHINING) {
                copy(main);
            }
            OutsideUniforms.shine(frame, VIEWS[i], main.width, main.height, UNIFORMS.of(shine));
            shine.setSampler("Sampler0", copy.getColorTextureId());
            shine.setSampler("Sampler1", copy.getDepthTextureId());
            VertexBuffer shape = square();
            shape.bind();
            shine.apply();
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE,
                    GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            shape.draw();
            shine.clear();
        }
    }

    /** The picture so far, colour and depth, so that one is read while the other is written. */
    private static void copy(RenderTarget main) {
        if (copy == null || copy.width != main.width || copy.height != main.height) {
            if (copy != null) {
                copy.destroyBuffers();
            }
            copy = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
        }
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, copy.width, copy.height,
                GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);
    }

    /** Nothing but coloured faces, with a shader of the game's own. */
    private static void plain(int seen) {
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        // A pack lights plain colours, and gives a face one of its corners' colour; lightning it leaves as it is.
        boolean pack = SpaceVisualSettings.shaderPackActive();
        RenderSystem.setShader(BorePlain.paint(pack) == BorePlain.Paint.LIGHTNING
                ? GameRenderer::getRendertypeLightningShader : GameRenderer::getPositionColorShader);
        boolean depth = OutsidePlain.blockDepth(pack);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.disableCull();
        for (int pass = 0; pass < 2; pass++) {
            RenderSystem.depthMask(pass == 0 && depth);
            if (pass == 0) {
                RenderSystem.disableBlend();
                RenderSystem.setShaderColor(1, 1, 1, OutsidePlain.blockAlpha(pack));
            } else {
                RenderSystem.setShaderColor(1, 1, 1, 1);
                RenderSystem.colorMask(true, true, true, false);
                RenderSystem.enableBlend();
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            }
            int left = OutsidePlain.MAX_FACES;
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (int i = 0; i < seen; i++) {
                    if (pass == 1) {
                        left -= FACES.light(FRAMES[i], VIEWS[i], left, TO_BUFFER);
                    } else if (VIEWS[i].cageInView(FRAMES[i])) {
                        left -= FACES.blocks(FRAMES[i], VIEWS[i], left, depth ? TO_BUFFER : FAR_FIRST);
                    }
                }
                FAR_FIRST.write(TO_BUFFER);
            } finally {
                tesselator.end();
            }
        }
    }

    private static final OutsidePlain.Faces TO_BUFFER = (x, y, z, red, green, blue, alpha) -> Tesselator.getInstance()
            .getBuilder().vertex(POSE, (float) x, (float) y, (float) z).color(red, green, blue, alpha).endVertex();

    private static VertexBuffer fineCage() {
        if (fineCage == null) {
            fineCage = upload(DefaultVertexFormat.POSITION_TEX, corners -> OutsideCubes.cage(true, corners));
        }
        return fineCage;
    }

    private static VertexBuffer coarseCage() {
        if (coarseCage == null) {
            coarseCage = upload(DefaultVertexFormat.POSITION_TEX, corners -> OutsideCubes.cage(false, corners));
        }
        return coarseCage;
    }

    private static VertexBuffer box() {
        if (box == null) {
            box = upload(DefaultVertexFormat.POSITION, OutsideCubes::inside);
        }
        return box;
    }

    private static VertexBuffer square() {
        if (square == null) {
            square = upload(DefaultVertexFormat.POSITION, OutsideCubes::square);
        }
        return square;
    }

    private static VertexBuffer upload(VertexFormat format, Consumer<OutsideCubes.Corners> shape) {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, format);
        shape.accept((x, y, z, number, face) -> {
            buffer.vertex(x, y, z);
            if (format == DefaultVertexFormat.POSITION_TEX) {
                buffer.uv(number, face);
            }
            buffer.endVertex();
        });
        VertexBuffer made = new VertexBuffer(VertexBuffer.Usage.STATIC);
        made.bind();
        made.upload(buffer.end());
        return made;
    }

    /** Sets a loaded shader's uniforms by name; one the driver dropped as unused is passed over. */
    private static final class ToShader implements BoreUniforms.Sink {

        private ShaderInstance shader;

        ToShader of(ShaderInstance next) {
            shader = next;
            return this;
        }

        @Override
        public void whole(String name, int value) {
            shader.safeGetUniform(name).set(value);
        }

        @Override
        public void number(String name, float value) {
            shader.safeGetUniform(name).set(value);
        }

        @Override
        public void numbers(String name, float[] values) {
            shader.safeGetUniform(name).set(values);
        }

        @Override
        public void matrix(String name, float[] columns) {
            shader.safeGetUniform(name).set(columns);
        }
    }
}

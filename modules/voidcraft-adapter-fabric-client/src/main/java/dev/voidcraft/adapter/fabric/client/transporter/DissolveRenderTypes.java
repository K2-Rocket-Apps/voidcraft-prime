package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.mixin.CompositeRenderTypeInvoker;
import dev.voidcraft.adapter.fabric.client.mixin.CompositeStateAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.TextureStateShardInvoker;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;

/**
 * The dissolving variant of an entity render type (plan section 14.4): the same texture, drawn with the
 * {@code transporter_dissolve} shader, translucent, unculled, lit and overlaid as an entity is. A render type with no
 * texture, or not of the entity vertex format, has no variant; the buffer source fades it instead. A subclass of
 * {@link RenderType} only to reach its protected state shards; it is never instantiated.
 */
public final class DissolveRenderTypes extends RenderType {

    /** The noise the shader thresholds, Sampler3. */
    public static final ResourceLocation NOISE =
            new ResourceLocation("voidcraft", "textures/effect/transporter_noise.png");

    private static final Map<ResourceLocation, RenderType> DISSOLVING = new HashMap<>();
    private static final Map<ResourceLocation, RenderType> FADING = new HashMap<>();

    /** What the next draw's uniforms are: one passenger at a time, flushed by {@link DissolveBufferSource}. */
    static final float[] DISSOLVE = new float[4];
    static final float[] BODY = new float[4];

    private DissolveRenderTypes() {
        super("voidcraft_unused", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 0, false, false, () -> {
        }, () -> {
        });
    }

    /**
     * @param original a render type an entity's renderer asked for
     * @return the texture it binds, if it is an entity-format type that binds one
     */
    static Optional<ResourceLocation> textureOf(RenderType original) {
        if (!(original instanceof CompositeRenderTypeInvoker composite)
                || original.format() != DefaultVertexFormat.NEW_ENTITY) {
            return Optional.empty();
        }
        Object shard = ((CompositeStateAccessor) (Object) composite.voidcraft$state()).voidcraft$textureState();
        return ((TextureStateShardInvoker) shard).voidcraft$texture();
    }

    /**
     * @param texture an entity texture
     * @return its dissolving render type
     */
    static RenderType dissolving(ResourceLocation texture) {
        return DISSOLVING.computeIfAbsent(texture, key -> create("voidcraft_transporter_dissolve",
                DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 256, true, true,
                CompositeState.builder()
                        .setShaderState(new ShaderStateShard(DissolveRenderTypes::shaderForDraw))
                        .setTextureState(new TextureStateShard(key, false, false))
                        .setTexturingState(new TexturingStateShard("voidcraft_transporter_noise",
                                () -> RenderSystem.setShaderTexture(3, NOISE), () -> {
                                }))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setLightmapState(LIGHTMAP)
                        .setOverlayState(OVERLAY)
                        .createCompositeState(true)));
    }

    /**
     * @param texture an entity texture
     * @return the vanilla translucent entity type the fallback fades it with
     */
    static RenderType fading(ResourceLocation texture) {
        return FADING.computeIfAbsent(texture, RenderType::entityTranslucent);
    }

    /** The dissolve shader with this draw's uniforms, or vanilla's translucent entity shader when it did not load. */
    private static ShaderInstance shaderForDraw() {
        Optional<ShaderInstance> loaded = DissolveShaders.shader();
        if (loaded.isEmpty()) {
            return GameRenderer.getRendertypeEntityTranslucentShader();
        }
        ShaderInstance shader = loaded.get();
        shader.safeGetUniform("Dissolve").set(DISSOLVE[0], DISSOLVE[1], DISSOLVE[2], DISSOLVE[3]);
        shader.safeGetUniform("Body").set(BODY[0], BODY[1], BODY[2], BODY[3]);
        return shader;
    }

    /** Forgets the cached types: a resource reload. */
    static void clear() {
        DISSOLVING.clear();
        FADING.clear();
    }
}

package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/**
 * The buffer source a dissolving passenger is drawn through (plan section 14.4). Every render type the body, its
 * armour and capes, its held items and its name tag ask for is mapped here: an entity texture onto its
 * {@link DissolveRenderTypes#dissolving dissolving} variant, so the armour and items dissolve with the body in its
 * pose; anything else onto the same type with its alpha scaled. Under a shader pack, or when the shader did not load,
 * every texture is drawn with vanilla's translucent entity type and faded instead (the fallback the plan verifies
 * under Iris), as it is at the Minimal effect intensity. The passenger's draws go to a buffer of their own, flushed
 * when it is done, so its uniforms are its own. Render thread only.
 */
public final class DissolveBufferSource implements MultiBufferSource {

    private static final MultiBufferSource.BufferSource OWN = MultiBufferSource.immediate(new BufferBuilder(1536));

    private final boolean shaded;
    private final float alpha;

    private DissolveBufferSource(boolean shaded, float alpha) {
        this.shaded = shaded;
        this.alpha = alpha;
    }

    /**
     * Starts one passenger's draw.
     *
     * @param dissolve its dissolve this frame
     * @param feetX its feet, relative to the camera
     * @param feetY the same
     * @param feetZ the same
     * @param height its height, blocks
     * @return the buffer source to draw it through; {@link #finish} when done
     */
    public static DissolveBufferSource begin(TransportEffects.Dissolve dissolve, double feetX, double feetY,
            double feetZ, float height) {
        Objects.requireNonNull(dissolve, "dissolve");
        DissolveRenderTypes.DISSOLVE[0] = (float) dissolve.progress();
        DissolveRenderTypes.DISSOLVE[1] = dissolve.seed();
        DissolveRenderTypes.DISSOLVE[2] = dissolve.leaving() ? 1.0f : 0.0f;
        DissolveRenderTypes.DISSOLVE[3] = 0.08f;
        DissolveRenderTypes.BODY[0] = (float) feetX;
        DissolveRenderTypes.BODY[1] = (float) feetY;
        DissolveRenderTypes.BODY[2] = (float) feetZ;
        DissolveRenderTypes.BODY[3] = Math.max(0.1f, height);
        float[] edge = dissolve.edge();
        if (edge != null && edge.length >= 3) {
            DissolveRenderTypes.EDGE[0] = edge[0];
            DissolveRenderTypes.EDGE[1] = edge[1];
            DissolveRenderTypes.EDGE[2] = edge[2];
        }
        // Plan section 14.6: Minimal effects take the fade, as a shader pack or a refused shader does.
        boolean shaded = DissolveShaders.shader().isPresent() && !SpaceVisualSettings.shaderPackActive()
                && TransporterSettingsHolder.get().shaderDissolve();
        return new DissolveBufferSource(shaded, (float) Math.max(0.0, 1.0 - dissolve.progress()));
    }

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        Optional<ResourceLocation> texture = DissolveRenderTypes.textureOf(type);
        if (texture.isPresent() && shaded) {
            return OWN.getBuffer(DissolveRenderTypes.dissolving(texture.get()));
        }
        if (texture.isPresent()) {
            return new Fading(OWN.getBuffer(DissolveRenderTypes.fading(texture.get())), alpha);
        }
        return new Fading(OWN.getBuffer(type), alpha);
    }

    /** Draws what the passenger put in its buffer, with its uniforms. */
    public void finish() {
        OWN.endBatch();
    }

    /** A vertex consumer that scales every vertex's alpha. */
    private record Fading(VertexConsumer delegate, float alpha) implements VertexConsumer {

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            delegate.vertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer color(int red, int green, int blue, int a) {
            delegate.color(red, green, blue, Math.round(a * alpha));
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            delegate.uv(u, v);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            delegate.overlayCoords(u, v);
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            delegate.uv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            delegate.normal(x, y, z);
            return this;
        }

        @Override
        public void endVertex() {
            delegate.endVertex();
        }

        @Override
        public void vertex(float x, float y, float z, float red, float green, float blue, float a, float u, float v,
                int overlay, int light, float normalX, float normalY, float normalZ) {
            delegate.vertex(x, y, z, red, green, blue, a * alpha, u, v, overlay, light, normalX, normalY, normalZ);
        }

        @Override
        public void defaultColor(int red, int green, int blue, int a) {
            delegate.defaultColor(red, green, blue, Math.round(a * alpha));
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }
    }
}

package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.client.transporter.look.TransporterLook;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3d;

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
     * @param pose the pose it is drawn from, before anything of its own. What the body is measured in is this pose
     *     undone: the vertices already hold the camera's turn, and up the screen is not up the body
     * @param feet its feet, in that pose
     * @param height its height, blocks
     * @param deck how it is turned with the deck it stands on, null when it stands as the world does
     * @return the buffer source to draw it through; {@link #finish} when done
     */
    public static DissolveBufferSource begin(TransportEffects.Dissolve dissolve, Matrix4f pose, Vector3d feet,
            float height, @Nullable CrewGravityClient.AvatarPose deck) {
        Objects.requireNonNull(dissolve, "dissolve");
        TransporterLook.Body body = body(dissolve);
        DissolveRenderTypes.DISSOLVE[0] = (float) body.gone();
        DissolveRenderTypes.DISSOLVE[1] = dissolve.seed();
        DissolveRenderTypes.DISSOLVE[2] = dissolve.leaving() ? 1.0f : 0.0f;
        DissolveRenderTypes.DISSOLVE[3] = 0.08f;
        DissolveRenderTypes.BODY[0] = (float) feet.x;
        DissolveRenderTypes.BODY[1] = (float) feet.y;
        DissolveRenderTypes.BODY[2] = (float) feet.z;
        DissolveRenderTypes.BODY[3] = Math.max(0.1f, height);
        DissolveRenderTypes.BACK.set(pose).invert();
        Vector3d up = new Vector3d(0.0, 1.0, 0.0);
        if (deck != null) {
            deck.rotation().transform(up);
        }
        DissolveRenderTypes.UP[0] = (float) up.x;
        DissolveRenderTypes.UP[1] = (float) up.y;
        DissolveRenderTypes.UP[2] = (float) up.z;
        DissolveRenderTypes.GLOW[0] = (float) body.light();
        DissolveRenderTypes.GLOW[1] = (float) body.band();
        DissolveRenderTypes.GLOW[2] = (float) body.ghost();
        float[] edge = dissolve.edge();
        if (edge != null && edge.length >= 3) {
            DissolveRenderTypes.EDGE[0] = edge[0];
            DissolveRenderTypes.EDGE[1] = edge[1];
            DissolveRenderTypes.EDGE[2] = edge[2];
        }
        return new DissolveBufferSource(shaded(), (float) Math.max(0.0, 1.0 - body.gone()));
    }

    /**
     * Whether a passenger looks any different from how they always do: some of them is gone, or the beam's light is on
     * them. Where not, they are drawn as ever.
     *
     * @param dissolve their dissolve this frame
     * @return whether to draw them through {@link #begin}
     */
    public static boolean needed(TransportEffects.Dissolve dissolve) {
        TransporterLook.Body body = body(dissolve);
        return body.gone() > 0.0 || shaded() && (body.light() > 0.0 || body.ghost() > 0.0);
    }

    private static TransporterLook.Body body(TransportEffects.Dissolve dissolve) {
        return TransporterLook.loaded() ? TransporterLook.body(dissolve.scene(), dissolve.others())
                : new TransporterLook.Body(dissolve.progress(), 0.0, 1.0, 0.0);
    }

    /** Plan section 14.6: Minimal effects take the fade, as a shader pack or a refused shader does. */
    private static boolean shaded() {
        return DissolveShaders.shader().isPresent() && !SpaceVisualSettings.shaderPackActive()
                && TransporterSettingsHolder.get().shaderDissolve();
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

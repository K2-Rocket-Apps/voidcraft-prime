package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws the phaser pistol and rifle from the meshes {@code scripts/blender/build_phasers.py} made (ADR-0149), in
 * place of a block model: the item models say {@code builtin/entity} and keep their display transforms, so this is
 * called wherever the item is drawn, already posed for the hand, the inventory, the ground or a frame.
 *
 * <p>Lit triangles take the world's light; emissive ones (the emitter, the lit vents, the charge meter, the setting
 * lights) are drawn at full brightness. Everything but the holder's first-person view uses the reduced level of
 * detail. The meshes are read off the render thread on every resource reload, through the same model-loading hook
 * {@code StaticMeshModels} uses; a mesh that is missing or malformed is logged and the item draws nothing, rather
 * than the game failing to start.
 */
public final class PhaserMeshRenderer implements BuiltinItemRendererRegistry.DynamicItemRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/phaser-mesh");

    private record Spec(Item item, ResourceLocation mesh, RenderType renderType) {
    }

    private static volatile PhaserMeshRenderer instance;

    private final List<Spec> specs;
    private volatile Map<Item, PhaserMesh> meshes = Map.of();

    private PhaserMeshRenderer(List<Spec> specs) {
        this.specs = specs;
    }

    /** Registers the renderer for both weapons and its reload listener, once, from the client entrypoint. */
    public static void registerAll() {
        PhaserMeshRenderer renderer = new PhaserMeshRenderer(List.of(
                spec(PersonalCombatRegistrations.PHASER_PISTOL, "phaser_pistol"),
                spec(PersonalCombatRegistrations.PHASER_RIFLE, "phaser_rifle")));
        instance = renderer;
        for (Spec spec : renderer.specs) {
            BuiltinItemRendererRegistry.INSTANCE.register(spec.item(), renderer);
        }
        PreparableModelLoadingPlugin.register(
                (resources, executor) -> CompletableFuture.supplyAsync(() -> renderer.load(resources), executor),
                (loaded, plugin) -> renderer.meshes = loaded);
    }

    private static Spec spec(Item item, String name) {
        return new Spec(item, PersonalCombatIds.id("models/mesh/" + name + ".vmesh"),
                PhaserRenderTypes.mesh(PersonalCombatIds.id("textures/phaser/" + name + ".png")));
    }

    private Map<Item, PhaserMesh> load(ResourceManager manager) {
        Map<Item, PhaserMesh> loaded = new HashMap<>();
        for (Spec spec : specs) {
            Optional<Resource> resource = manager.getResource(spec.mesh());
            if (resource.isEmpty()) {
                LOGGER.warn("Phaser mesh {} is missing; {} will not be drawn", spec.mesh(), spec.item());
                continue;
            }
            try (InputStream in = resource.get().open()) {
                PhaserMesh mesh = PhaserMesh.read(in.readAllBytes());
                loaded.put(spec.item(), mesh);
                LOGGER.debug("Phaser mesh {}: {} triangles, {} reduced", spec.mesh(), mesh.full().triangles(),
                        mesh.reduced().triangles());
            } catch (IOException malformed) {
                LOGGER.warn("Phaser mesh {} could not be read; {} will not be drawn", spec.mesh(), spec.item(),
                        malformed);
            }
        }
        return Map.copyOf(loaded);
    }

    @Override
    public void render(ItemStack stack, ItemDisplayContext mode, PoseStack poses, MultiBufferSource buffers,
            int light, int overlay) {
        // Full detail only where it fills the screen: the holder's own first-person view.
        draw(stack, poses, buffers, light, overlay, mode.firstPerson());
    }

    /**
     * Draws a phaser's mesh with the pose stack as it stands, in the mesh's own block units: what the hands draw
     * through, with the placement {@code PhaserHold} computed, rather than an item display transform.
     *
     * @param stack the phaser
     * @param poses the pose stack, already placed
     * @param buffers the buffers
     * @param light the packed light for the lit triangles
     * @param overlay the overlay coordinates
     * @param fullDetail the full level of detail (first person) or the reduced one
     */
    public static void drawMesh(ItemStack stack, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            boolean fullDetail) {
        PhaserMeshRenderer renderer = instance;
        if (renderer != null) {
            renderer.draw(stack, poses, buffers, light, overlay, fullDetail);
        }
    }

    private void draw(ItemStack stack, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            boolean fullDetail) {
        PhaserMesh mesh = meshes.get(stack.getItem());
        if (mesh == null) {
            return;
        }
        Spec spec = specOf(stack.getItem());
        if (spec == null) {
            return;
        }
        PhaserMesh.Level level = fullDetail ? mesh.full() : mesh.reduced();
        VertexConsumer buffer = buffers.getBuffer(spec.renderType());
        PoseStack.Pose pose = poses.last();
        emit(buffer, pose.pose(), pose.normal(), level, 0, level.litTriangles(), light, overlay);
        emit(buffer, pose.pose(), pose.normal(), level, level.litTriangles(), level.triangles(),
                LightTexture.FULL_BRIGHT, overlay);
    }

    private Spec specOf(Item item) {
        for (Spec spec : specs) {
            if (spec.item() == item) {
                return spec;
            }
        }
        return null;
    }

    /** Each triangle as a quad whose last vertex repeats its third, since entity buffers are drawn as quads. */
    private static void emit(VertexConsumer buffer, Matrix4f pose, Matrix3f normal, PhaserMesh.Level level,
            int fromTriangle, int toTriangle, int light, int overlay) {
        emit(buffer, pose, normal, level, fromTriangle, toTriangle, light, overlay, 0xffffff, -1, -1);
    }

    /** An emissive range may sample a solid atlas swatch. Negative coordinates retain its authored UVs. */
    static void emit(VertexConsumer buffer, Matrix4f pose, Matrix3f normal, PhaserMesh.Level level,
            int fromTriangle, int toTriangle, int light, int overlay, int rgb, float u, float vCoord) {
        float[] p = level.positions();
        float[] n = level.normals();
        float[] uv = level.uvs();
        int[] indices = level.indices();
        for (int t = fromTriangle; t < toTriangle; t++) {
            for (int corner = 0; corner < 4; corner++) {
                int v = indices[t * 3 + Math.min(corner, 2)];
                buffer.vertex(pose, p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
                        .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, 255)
                        .uv(u < 0 ? uv[v * 2] : u, vCoord < 0 ? uv[v * 2 + 1] : vCoord)
                        .overlayCoords(overlay)
                        .uv2(light)
                        .normal(normal, n[v * 3], n[v * 3 + 1], n[v * 3 + 2])
                        .endVertex();
            }
        }
    }

    /** The phaser mesh's render type: the entity cutout shader with its texture filtered linearly. */
    abstract static class PhaserRenderTypes extends RenderType {

        private PhaserRenderTypes(String name, VertexFormat format, VertexFormat.Mode mode, int bufferSize,
                boolean affectsCrumbling, boolean sortOnUpload, Runnable setup, Runnable clear) {
            super(name, format, mode, bufferSize, affectsCrumbling, sortOnUpload, setup, clear);
        }

        static RenderType mesh(ResourceLocation texture) {
            CompositeState state = CompositeState.builder()
                    .setShaderState(RENDERTYPE_ENTITY_CUTOUT_NO_CULL_SHADER)
                    .setTextureState(new TextureStateShard(texture, true, false))
                    .setTransparencyState(NO_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .createCompositeState(true);
            return create("voidcraft_phaser_mesh", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 256,
                    true, false, state);
        }
    }
}

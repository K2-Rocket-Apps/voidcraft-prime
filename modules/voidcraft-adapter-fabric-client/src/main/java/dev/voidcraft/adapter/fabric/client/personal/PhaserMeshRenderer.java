package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.PersonalBeamStyles;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import net.minecraft.world.entity.LivingEntity;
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
    private record Rig(PhaserMesh base, PhaserMesh housing, PhaserMesh slide, PhaserMesh rotor, PhaserMesh vents) {
    }

    private final RenderType kit = PhaserRenderTypes.mesh(PersonalCombatIds.id("textures/phaser/field_kit.png"));
    private volatile Map<Item, Rig> meshes = Map.of();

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

    private static PhaserMesh part(ResourceManager manager, Spec spec, String part) throws IOException {
        var path = PersonalCombatIds.id(spec.mesh().getPath().replace(".vmesh", "_" + part + ".vmesh"));
        try (var stream = manager.getResourceOrThrow(path).open()) {
            return PhaserMesh.read(stream.readAllBytes());
        }
    }

    private Map<Item, Rig> load(ResourceManager manager) {
        Map<Item, Rig> loaded = new HashMap<>();
        for (Spec spec : specs) {
            Optional<Resource> resource = manager.getResource(spec.mesh());
            if (resource.isEmpty()) {
                LOGGER.warn("Phaser mesh {} is missing; {} will not be drawn", spec.mesh(), spec.item());
                continue;
            }
            try (InputStream in = resource.get().open()) {
                PhaserMesh mesh = PhaserMesh.read(in.readAllBytes());
                loaded.put(spec.item(), new Rig(mesh, part(manager, spec, "housing"), part(manager, spec, "slide"),
                        part(manager, spec, "rotor"), part(manager, spec, "vents")));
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
        draw(stack, poses, buffers, light, overlay, mode.firstPerson(), null, 0);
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
     * @param holder the entity whose last confirmed discharge drives the action
     * @param partialTick interpolation within the current client tick
     */
    public static void drawMesh(ItemStack stack, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            boolean fullDetail, LivingEntity holder, float partialTick) {
        PhaserMeshRenderer renderer = instance;
        if (renderer != null) {
            renderer.draw(stack, poses, buffers, light, overlay, fullDetail, holder, partialTick);
        }
    }

    private void draw(ItemStack stack, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            boolean fullDetail, LivingEntity holder, float partialTick) {
        Rig rig = meshes.get(stack.getItem());
        if (rig == null) {
            return;
        }
        Spec spec = specOf(stack.getItem());
        if (spec == null) {
            return;
        }
        boolean rifle = stack.is(PersonalCombatRegistrations.PHASER_RIFLE);
        var tuning = ((PhaserItem) stack.getItem()).tuning(stack);
        long now = holder == null ? 0 : holder.level().getGameTime();
        var state = PersonalWeaponStacks.read(stack, tuning, now);
        if (holder != null) {
            state = PersonalEnergyMath.advance(state, tuning, now);
        }
        var shot = holder == null ? null : PersonalWeaponClientState.lastShot(holder.getId());
        double age = shot == null ? 100 : PersonalWeaponClientState.now() - shot.at() + partialTick;
        var maximum = tuning.shot(dev.voidcraft.model.personal.PersonalFireSetting.MAXIMUM).orElseThrow();
        double strength = shot == null ? 0 : .5 + .5 * shot.energy() / maximum.energyEu();
        // The stack says so 20 times a second, and a shot heats it all at once. In the hand it glows up and down.
        var handling = holder == null ? null : WeaponHandling.third(holder, partialTick);
        double heat = handling == null ? Math.min(1, (double) state.heat() / tuning.tripHeat())
                : Math.max(0, Math.min(1, handling.heat()));
        double tripped = handling == null ? state.tripped() ? 1 : 0 : Math.max(0, Math.min(1, handling.trip()));
        var motion = PhaserActuation.sample(age, strength, heat, tripped, rifle);
        int color = PersonalBeamStyles.of(tuning.family(), state.setting()).glowColorArgb();
        int active = mix(color, 0xffffff, motion.flash());
        int vent = mix(active, 0xff3614, Math.max(tripped, heat * heat));
        int bounce = (int) ((fullDetail ? 76 : 42) + motion.flash() * 162);
        int spill = Math.max(light & 65535, bounce) | (light & 0xffff0000);
        drawPart(buffers.getBuffer(spec.renderType()), poses, rig.base(), fullDetail, spill, overlay,
                rifle ? 0xa5b4c5 : 0xbecbda, 0xffffff);
        var metal = buffers.getBuffer(kit);
        drawPart(metal, poses, rig.housing(), fullDetail, spill, overlay, 0xffffff, active);
        poses.pushPose();
        poses.translate(0, 0, motion.slide() / 16);
        drawPart(metal, poses, rig.slide(), fullDetail, spill, overlay, 0xffffff, active);
        poses.popPose();
        poses.pushPose();
        double pivot = (rifle ? 8.85 : 8.7) / 16;
        poses.translate(.5, pivot, 0);
        poses.mulPose(Axis.ZP.rotationDegrees((float) motion.turn()));
        poses.translate(-.5, -pivot, 0);
        drawPart(metal, poses, rig.rotor(), fullDetail, spill, overlay, 0xffffff, active);
        poses.popPose();
        poses.pushPose();
        poses.translate(.5, motion.open() * .013, 0);
        poses.scale(1 + (float) motion.open() * .19f, 1, 1);
        poses.translate(-.5, 0, 0);
        drawPart(metal, poses, rig.vents(), fullDetail, spill, overlay, 0xffffff, vent);
        poses.popPose();
    }

    private static int mix(int a, int b, double u) {
        int rgb = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            rgb |= (int) ((a >> shift & 255) * (1 - u) + (b >> shift & 255) * u) << shift;
        }
        return rgb;
    }

    private static void drawPart(VertexConsumer buffer, PoseStack poses, PhaserMesh mesh, boolean full,
            int light, int overlay, int surface, int glow) {
        var level = full ? mesh.full() : mesh.reduced();
        var pose = poses.last();
        emit(buffer, pose.pose(), pose.normal(), level, 0, level.litTriangles(), light, overlay, surface, -1, -1);
        emit(buffer, pose.pose(), pose.normal(), level, level.litTriangles(), level.triangles(),
                LightTexture.FULL_BRIGHT, overlay, glow, -1, -1);
    }

    private Spec specOf(Item item) {
        for (Spec spec : specs) {
            if (spec.item() == item) {
                return spec;
            }
        }
        return null;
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

package dev.voidcraft.adapter.fabric.client.weapon;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlock;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlockEntity;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import dev.voidcraft.client.weapon.FlakBurstPlan;
import dev.voidcraft.client.weapon.FlakShellLook;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.io.IOException;
import java.io.Reader;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws a flak cannon's turret (Issue #716): the housing that traverses about the block's facing, the
 * barrels that elevate inside the class's arc and recoil one by one on the server's shots, the capacitor
 * glow along the housing and the heat at each muzzle. The fixed base and traverse ring are the block
 * model. Everything it draws comes from a pure read of {@link FlakTurretClientState}; it moves nothing, so
 * a viewscreen's nested pass draws the same turret again rather than a second one a tick ahead.
 *
 * <p>The light, standard and capital turrets are boxes. The supercapital and strategic ones are meshes
 * ({@link FlakTurretMesh}) with the same motions and glows, and one more: the strategic's tracking dish elevates with
 * its guns. Their items are drawn here too, by the same meshes on the block's own base, so the gun is in the hand and
 * the inventory as well.
 */
public final class FlakCannonRenderer implements BlockEntityRenderer<FlakCannonBlockEntity> {

    private static final int CHARGE_RGB = 0x4FD8FF;
    private static final int TRACK_RGB = 0xFF9A3C;
    private static final int HEAT_RGB = 0xFF6A1E;

    /** Housing half-width, height, barrel count spacing, barrel width and length, in sixteenths. */
    private record Shape(float halfWidth, float height, float[] barrelOffsets, float barrelWidth, float barrelLength,
            String suffix) {
    }

    private static final Shape LIGHT = new Shape(4f, 5f, new float[] {0f}, 2f, 10f, "_light");
    private static final Shape STANDARD = new Shape(5f, 5f, new float[] {-2.5f, 2.5f}, 2f, 11f, "");
    private static final Shape CAPITAL = new Shape(6f, 6f, new float[] {-3.75f, 0f, 3.75f}, 2.5f, 13f, "_capital");

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/flak-turret");

    /** The share of a full charge a capacitor cell takes from its first light to its full one. */
    private static final double CELL_SHARE = 0.34;

    /** How far up the guns of an item point, and how far round: up and across the slot, out of a hand and ahead. */
    private static final double ITEM_ELEVATION = 52.0;
    private static final double ITEM_YAW = 180.0;

    private static volatile Map<ComponentGrade, FlakTurretMesh> meshes = Map.of();

    /** The big turrets the world pass going on has drawn, by where: see {@link #firstTime}. */
    private static final Set<Drawn> DRAWN = new HashSet<>();

    private record Drawn(long cell, Matrix4f pose) {
    }

    /** What is drawn of a turret, in the order it has to reach the screen. */
    private enum Layer { SOLID, GLOW, SMOKE, FLASH }

    /** Whether Minecraft is drawing block entities for a world pass now, and {@link #closePass} will follow. */
    private static boolean passOpen;

    /**
     * The light, smoke and flashes of the turrets this pass has drawn, by cell. They wait for {@link #closePass}:
     * the guns are in Minecraft's own buffer for the block atlas, which it draws only after every block entity, and
     * light drawn before them would be painted over, or cut a hole in the barrel it lies on.
     */
    private static final Map<Long, Lit> LIT = new LinkedHashMap<>();

    private record Lit(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, Matrix4f at,
            Matrix3f normals, int overlay, FlakTurretLod lod) {
    }

    /** Where {@link #closePass} puts each turret in turn: every frame needs one, and the last place is written over. */
    private static final PoseStack CLOSING = new PoseStack();

    /** How much light hot steel gives off, red, green and blue, by how hot it is: none, dull red, orange, yellow. */
    private static final float[][] HEAT = {{0f, 0f, 0f, 0f}, {0.4f, 0.67f, 0.08f, 0f}, {0.72f, 1f, 0.4f, 0.04f},
        {1f, 1f, 0.8f, 0.35f}};

    @SuppressWarnings("deprecation")
    static void registerAll() {
        BlockEntityRendererRegistry.register(FlakCannonBlockEntity.type(), context -> new FlakCannonRenderer());
        PreparableModelLoadingPlugin.register(
                (resources, executor) -> CompletableFuture.supplyAsync(() -> load(resources), executor),
                (loaded, plugin) -> use(loaded));
        for (Block block : BuiltInRegistries.BLOCK) {
            ComponentGrade grade = gradeOf(block);
            if (grade != null && isMesh(grade)) {
                BuiltinItemRendererRegistry.INSTANCE.register(block, (stack, mode, poses, buffers, light, overlay) -> {
                    Minecraft.getInstance().getBlockRenderer().renderSingleBlock(block.defaultBlockState()
                            .setValue(WeaponMountBlock.FACING, Direction.UP), poses, buffers, light, overlay);
                    drawItemTurret(grade, poses, buffers, light, overlay,
                            Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS));
                });
            }
        }
        WorldRenderEvents.START.register(context -> DRAWN.clear());
        // The last event before the block entities are drawn, and the first after their solid layers are.
        WorldRenderEvents.AFTER_ENTITIES.register(context -> openPass());
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((context, hit) -> {
            closePass(context.consumers());
            return true;
        });
    }

    /** Reads every mesh. One that is missing or malformed is logged, and its turret is not drawn. */
    static Map<ComponentGrade, FlakTurretMesh> load(ResourceManager resources) {
        Map<ComponentGrade, FlakTurretMesh> loaded = new EnumMap<>(ComponentGrade.class);
        for (ComponentGrade grade : ComponentGrade.values()) {
            if (!isMesh(grade)) {
                continue;
            }
            ResourceLocation file = new ResourceLocation("voidcraft",
                    "turret/flak_cannon_" + grade.name().toLowerCase(Locale.ROOT) + ".json");
            Optional<Resource> resource = resources.getResource(file);
            if (resource.isEmpty()) {
                LOGGER.warn("{} is missing; the {} flak cannon has no turret", file, grade);
                continue;
            }
            try (Reader in = resource.get().openAsReader()) {
                loaded.put(grade, FlakTurretMesh.read(in));
            } catch (IOException malformed) {
                LOGGER.warn("{} could not be read; the {} flak cannon has no turret", file, grade, malformed);
            }
        }
        return loaded;
    }

    /** Draws these turrets from now on. */
    static void use(Map<ComponentGrade, FlakTurretMesh> loaded) {
        meshes = Map.copyOf(loaded);
    }

    /** @return whether a class's turret is a mesh rather than boxes; its barrels then reach well past its block */
    static boolean isMesh(ComponentGrade grade) {
        return shapeOf(grade) == null;
    }

    private static Shape shapeOf(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL, STRATEGIC -> null;
        };
    }

    /**
     * @param block a block
     * @return its flak class, or null when it is not a flak cannon
     */
    static ComponentGrade gradeOf(Block block) {
        return block instanceof FlakCannonBlock flak
                ? flak.componentClass().map(ComponentClassTooltip::grade).orElse(null) : null;
    }

    /**
     * @param state a block state
     * @return the flak mount it is, or null
     */
    static FlakTurretClientState.Mount mountOf(BlockState state) {
        ComponentGrade grade = gradeOf(state.getBlock());
        if (grade == null || !state.hasProperty(WeaponMountBlock.FACING)) {
            return null;
        }
        return new FlakTurretClientState.Mount(state.getValue(WeaponMountBlock.FACING).get3DDataValue(), grade);
    }

    @Override
    public void render(FlakCannonBlockEntity entity, float partialTick, PoseStack poses, MultiBufferSource buffers,
            int light, int overlay) {
        render(entity, partialTick, poses, buffers, light, overlay, FlakTurretClient.quality(),
                Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS));
    }

    void render(FlakCannonBlockEntity entity, float partialTick, PoseStack poses, MultiBufferSource buffers, int light,
            int overlay, FlakBurstPlan.Quality quality, Function<ResourceLocation, TextureAtlasSprite> atlas) {
        FlakTurretClientState.Mount mount = mountOf(entity.getBlockState());
        if (mount == null || isMesh(mount.grade()) && !firstTime(entity.getBlockPos().asLong(), poses)) {
            return;
        }
        boolean reduced = AccessibilityHolder.get().motionReduced();
        FlakTurretClientState.Pose pose = FlakTurretClientState.pose(entity.getBlockPos().asLong(), mount,
                partialTick, reduced);
        // The pose stack's translation is the block's offset from the camera, in the ship's frame on a hull.
        double metres = poses.last().pose().getTranslation(new Vector3f()).length();
        drawInPass(entity.getBlockPos().asLong(), mount, pose, poses, buffers, light, overlay,
                FlakTurretLod.of(metres, quality), atlas);
    }

    /** From here until {@link #closePass}, turrets keep their light back. */
    static void openPass() {
        LIT.clear();
        passOpen = true;
    }

    /**
     * Draws one turret for the world pass going on: its gun now, its light when the pass closes. Outside a pass, such
     * as in a shader pack's shadow map, all of it is drawn at once.
     */
    static void drawInPass(long cell, FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose,
            PoseStack poses, MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        if (!passOpen) {
            draw(mount, pose, poses, buffers, light, overlay, lod, atlas);
            return;
        }
        draw(Layer.SOLID, mount, pose, poses, buffers, light, overlay, lod, atlas);
        if (lod.drawsGlow() || flashes(mount.grade(), pose)) {
            LIT.put(cell, new Lit(mount, pose, new Matrix4f(poses.last().pose()), new Matrix3f(poses.last().normal()),
                    overlay, lod));
        }
    }

    /** Draws the light of every turret the pass drew, layer by layer, so each layer is one batch however many fire. */
    static void closePass(MultiBufferSource buffers) {
        passOpen = false;
        if (LIT.isEmpty()) {
            return;
        }
        for (Layer layer : List.of(Layer.GLOW, Layer.SMOKE, Layer.FLASH)) {
            for (Lit lit : LIT.values()) {
                CLOSING.last().pose().set(lit.at());
                CLOSING.last().normal().set(lit.normals());
                draw(layer, lit.mount(), lit.pose(), CLOSING, buffers, 0xF000F0, lit.overlay(), lit.lod(), null);
            }
        }
        LIT.clear();
        if (buffers instanceof MultiBufferSource.BufferSource source) {
            source.endLastBatch();
        }
    }

    private static boolean flashes(ComponentGrade grade, FlakTurretClientState.Pose pose) {
        FlakShellLook look = FlakShellLook.of(grade);
        for (double since : pose.sinceShot()) {
            if (look.flash(since) > 0.0 || look.smoke(since) > 0.0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getViewDistance() {
        return FlakTurretLod.VIEW_BLOCKS;
    }

    /**
     * The barrels of the two big turrets reach a block and a half past their own cell, so they can be in view while
     * the 16-block section that holds the cell is not. Minecraft then has to draw them for the level, not the section.
     */
    @Override
    public boolean shouldRenderOffScreen(FlakCannonBlockEntity entity) {
        ComponentGrade grade = gradeOf(entity.getBlockState().getBlock());
        return grade != null && isMesh(grade);
    }

    /**
     * Whether this is the first time a turret is drawn where it stands in the world pass going on. Minecraft draws a
     * block entity it draws for the level once more while its section is in view too, and a glow drawn twice is twice
     * as bright. A pass from another camera, such as a viewscreen's, has another pose and is drawn.
     */
    static boolean firstTime(long cell, PoseStack poses) {
        return DRAWN.add(new Drawn(cell, new Matrix4f(poses.last().pose())));
    }

    /**
     * Draws one turret in a pose; also used by the preview harness.
     *
     * @param mount the block's facing and class
     * @param pose what to draw
     * @param poses the pose stack, at the block's corner
     * @param buffers the buffers
     * @param light packed light
     * @param overlay packed overlay
     */
    public static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay) {
        draw(mount, pose, poses, buffers, light, overlay, FlakTurretLod.NEAR);
    }

    /**
     * Draws one turret in a pose at a level of detail.
     *
     * @param mount the block's facing and class
     * @param pose what to draw
     * @param poses the pose stack, at the block's corner
     * @param buffers the buffers
     * @param light packed light
     * @param overlay packed overlay
     * @param lod how much of it to draw
     */
    public static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod) {
        draw(mount, pose, poses, buffers, light, overlay, lod,
                Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS));
    }

    static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        for (Layer layer : Layer.values()) {
            draw(layer, mount, pose, poses, buffers, light, overlay, lod, atlas);
        }
    }

    private static void draw(Layer layer, FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose,
            PoseStack poses, MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        poses.pushPose();
        poses.translate(0.5, 0.5, 0.5);
        switch (mount.facing()) {
            case 0 -> poses.mulPose(Axis.XP.rotationDegrees(180f));
            case 2 -> poses.mulPose(Axis.XP.rotationDegrees(-90f));
            case 3 -> poses.mulPose(Axis.XP.rotationDegrees(90f));
            case 4 -> poses.mulPose(Axis.ZP.rotationDegrees(90f));
            case 5 -> poses.mulPose(Axis.ZP.rotationDegrees(-90f));
            default -> {
            }
        }
        poses.scale(1f / 16f, 1f / 16f, 1f / 16f);
        poses.mulPose(Axis.YP.rotationDegrees((float) pose.yaw()));
        poses.translate(0.0, 0.0, -pose.housingKick());
        Shape shape = shapeOf(mount.grade());
        FlakTurretMesh mesh = meshes.get(mount.grade());
        if (shape != null) {
            drawBoxes(layer, shape, FlakShellLook.of(mount.grade()), pose, poses, buffers, light, overlay, lod, atlas);
        } else if (mesh != null) {
            drawMesh(layer, mesh, FlakShellLook.of(mount.grade()), pose, poses, buffers, light, overlay, lod, atlas);
        }
        poses.popPose();
    }

    /** Draws a big class's turret as its item shows it: at rest, over a base that stands on the item's floor. */
    static void drawItemTurret(ComponentGrade grade, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        double[] none = new double[0];
        draw(new FlakTurretClientState.Mount(Direction.UP.get3DDataValue(), grade),
                new FlakTurretClientState.Pose(ITEM_YAW, ITEM_ELEVATION, none, none, 0.0, 0.0, false, none), poses,
                buffers, light, overlay, FlakTurretLod.NEAR, atlas);
    }

    private static void drawMesh(Layer layer, FlakTurretMesh mesh, FlakShellLook look,
            FlakTurretClientState.Pose pose, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
            FlakTurretLod lod, Function<ResourceLocation, TextureAtlasSprite> atlas) {
        switch (layer) {
            case SOLID -> {
                TextureAtlasSprite sprite = atlas.apply(mesh.texture());
                VertexConsumer solid = buffers.getBuffer(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS));
                eachPart(mesh, pose, poses, (part, barrel) -> {
                    for (FlakTurretMesh.Face face : mesh.faces().getOrDefault(part, List.of())) {
                        if (face.drawnAt(lod)) {
                            face(solid, poses.last(), face, sprite, light, overlay);
                        }
                    }
                });
            }
            case GLOW -> {
                if (!lod.drawsGlow()) {
                    return;
                }
                VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
                eachPart(mesh, pose, poses, (part, barrel) -> {
                    for (FlakTurretMesh.Light lit : mesh.lights().getOrDefault(part, List.of())) {
                        if (lit.drawnAt(lod)) {
                            light(glow, poses.last().pose(), lit, pose, barrel);
                        }
                    }
                });
            }
            case SMOKE, FLASH -> eachPart(mesh, pose, poses, (part, barrel) -> {
                if (part == FlakTurretMesh.Part.BARREL) {
                    muzzle(layer, buffers, poses, look, mesh.muzzle(), mesh.ports(), since(pose, barrel), overlay,
                            lod.drawsFlashDetail());
                }
            });
        }
    }

    /** Something to draw for one part of a turret; for a barrel, which one. */
    @FunctionalInterface
    private interface PartDrawer {
        void draw(FlakTurretMesh.Part part, int barrel);
    }

    /** Goes through a turret's parts, each with the pose stack in its own frame, and through every barrel. */
    private static void eachPart(FlakTurretMesh mesh, FlakTurretClientState.Pose pose, PoseStack poses,
            PartDrawer drawer) {
        float raised = (float) -pose.elevation();
        drawer.draw(FlakTurretMesh.Part.HOUSE, 0);
        if (mesh.dish() != null) {
            poses.pushPose();
            poses.translate(mesh.dish().x(), mesh.dish().y(), mesh.dish().z());
            poses.mulPose(Axis.XP.rotationDegrees(raised));
            drawer.draw(FlakTurretMesh.Part.DISH, 0);
            poses.popPose();
        }
        poses.pushPose();
        poses.translate(mesh.trunnion().x(), mesh.trunnion().y(), mesh.trunnion().z());
        poses.mulPose(Axis.XP.rotationDegrees(raised));
        drawer.draw(FlakTurretMesh.Part.CRADLE, 0);
        for (int barrel = 0; barrel < mesh.barrels().size(); barrel++) {
            FlakTurretMesh.Barrel axis = mesh.barrels().get(barrel);
            poses.pushPose();
            poses.translate(axis.x(), axis.y(), -barrelRecoil(pose, barrel));
            drawer.draw(FlakTurretMesh.Part.BARREL, barrel);
            poses.popPose();
        }
        poses.popPose();
    }

    private static void face(VertexConsumer out, PoseStack.Pose at, FlakTurretMesh.Face face, TextureAtlasSprite sprite,
            int light, int overlay) {
        float[] c = face.corners();
        float u0 = sprite.getU0();
        float v0 = sprite.getV0();
        float width = sprite.getU1() - u0;
        float height = sprite.getV1() - v0;
        FlakTurretMesh.Point n = face.normal();
        for (int i = 0; i < c.length; i += 5) {
            out.vertex(at.pose(), c[i], c[i + 1], c[i + 2]).color(1f, 1f, 1f, 1f)
                    .uv(u0 + width * c[i + 3], v0 + height * c[i + 4]).overlayCoords(overlay).uv2(light)
                    .normal(at.normal(), n.x(), n.y(), n.z()).endVertex();
        }
    }

    private static void light(VertexConsumer out, Matrix4f at, FlakTurretMesh.Light lit,
            FlakTurretClientState.Pose pose, int barrel) {
        if (lit.glow() == FlakTurretMesh.Glow.HEAT) {
            hotSteel(out, at, lit.corners(), barrel < pose.heat().length ? pose.heat()[barrel] : 0.0);
            return;
        }
        // A capacitor's cells light one by one as it fills.
        double strength = lit.glow() == FlakTurretMesh.Glow.TRACK ? pose.tracking() ? 0.9 : 0.0
                : 0.75 * Math.max(0.0, Math.min(1.0, (pose.charge() - lit.step()) / CELL_SHARE));
        if (strength <= 0.01) {
            return;
        }
        int rgb = pose.tracking() ? TRACK_RGB : CHARGE_RGB;
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        float[] c = lit.corners();
        for (int i = 0; i < c.length; i += 4) {
            out.vertex(at, c[i], c[i + 1], c[i + 2]).color(r, g, b, (float) (strength * c[i + 3])).endVertex();
        }
    }

    /** Steel that glows by its own heat, added to its paint: yellow, then orange, then red as it cools. */
    private static void hotSteel(VertexConsumer out, Matrix4f at, float[] corners, double heat) {
        if (heat <= 0.01) {
            return;
        }
        for (int i = 0; i < corners.length; i += 4) {
            float hot = (float) Math.min(1.0, heat * corners[i + 3]);
            int step = 1;
            while (step < HEAT.length - 1 && hot > HEAT[step][0]) {
                step++;
            }
            float[] below = HEAT[step - 1];
            float[] above = HEAT[step];
            float share = (hot - below[0]) / (above[0] - below[0]);
            out.vertex(at, corners[i], corners[i + 1], corners[i + 2]).color(below[1] + (above[1] - below[1]) * share,
                    below[2] + (above[2] - below[2]) * share, below[3] + (above[3] - below[3]) * share, 1f).endVertex();
        }
    }

    private static void drawBoxes(Layer layer, Shape shape, FlakShellLook look, FlakTurretClientState.Pose pose,
            PoseStack poses, MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        switch (layer) {
            case SOLID -> boxSolids(shape, pose, poses, buffers, light, overlay, lod, atlas);
            case GLOW -> {
                if (lod.drawsGlow()) {
                    boxGlow(shape, pose, poses, buffers);
                }
            }
            case SMOKE, FLASH -> {
                poses.pushPose();
                toBarrels(shape, pose, poses);
                float[] offsets = shape.barrelOffsets();
                for (int i = 0; i < offsets.length; i++) {
                    poses.pushPose();
                    poses.translate(offsets[i], 0.0, 0.0);
                    muzzle(layer, buffers, poses, look, shape.barrelLength() - barrelRecoil(pose, i), 0f,
                            since(pose, i), overlay, lod.drawsFlashDetail());
                    poses.popPose();
                }
                poses.popPose();
            }
        }
    }

    /** From a turret of boxes' own frame to its barrels': raised, with +Z along the bores. */
    private static void toBarrels(Shape shape, FlakTurretClientState.Pose pose, PoseStack poses) {
        poses.translate(0.0, shape.height() * 0.6, 0.0);
        poses.mulPose(Axis.XP.rotationDegrees((float) -pose.elevation()));
    }

    private static void boxSolids(Shape shape, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        TextureAtlasSprite housing = atlas.apply(texture("flak_cannon_housing" + shape.suffix()));
        TextureAtlasSprite barrel = atlas.apply(texture("flak_cannon_barrel" + shape.suffix()));
        TextureAtlasSprite muzzle = atlas.apply(texture("flak_cannon_muzzle"));
        VertexConsumer solid = buffers.getBuffer(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS));

        float w = shape.halfWidth();
        float h = shape.height();
        box(solid, poses, -w, 0f, -w, w, h, w, housing, light, overlay, 1f);
        // Trunnion cheeks either side of the barrels.
        float cheek = w + 0.01f;
        if (lod.drawsCheeks()) {
            box(solid, poses, -cheek, h * 0.35f, -1.5f, -w + 1f, h * 0.85f, 1.5f, housing, light, overlay, 0.8f);
            box(solid, poses, w - 1f, h * 0.35f, -1.5f, cheek, h * 0.85f, 1.5f, housing, light, overlay, 0.8f);
        }

        poses.pushPose();
        toBarrels(shape, pose, poses);
        float half = shape.barrelWidth() / 2f;
        float length = shape.barrelLength();
        float[] offsets = shape.barrelOffsets();
        // A mantlet the barrels pass through.
        box(solid, poses, offsets[0] - half - 1f, -half - 1f, -2f, offsets[offsets.length - 1] + half + 1f,
                half + 1f, 1.5f, housing, light, overlay, 0.9f);
        for (int i = 0; i < offsets.length; i++) {
            float back = barrelRecoil(pose, i);
            float x = offsets[i];
            float z0 = -3f - back;
            float z1 = length - back;
            box(solid, poses, x - half, -half, z0, x + half, half, z1 - 1f, barrel, light, overlay, 1f);
            box(solid, poses, x - half - 0.25f, -half - 0.25f, z1 - 1f, x + half + 0.25f, half + 0.25f, z1, muzzle,
                    light, overlay, 1f);
        }
        poses.popPose();
    }

    private static void boxGlow(Shape shape, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers) {
        VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
        float w = shape.halfWidth();
        int strip = pose.tracking() ? TRACK_RGB : CHARGE_RGB;
        float alpha = (float) (0.75 * pose.charge());
        Matrix4f housing = poses.last().pose();
        glowBox(glow, housing, -w - 0.05f, 0.8f, -w + 1f, -w + 0.15f, 1.6f, w - 1f, strip, alpha);
        glowBox(glow, housing, w - 0.15f, 0.8f, -w + 1f, w + 0.05f, 1.6f, w - 1f, strip, alpha);
        glowBox(glow, housing, -w + 1f, 0.8f, -w - 0.05f, w - 1f, 1.6f, -w + 0.15f, strip, alpha);
        poses.pushPose();
        toBarrels(shape, pose, poses);
        float half = shape.barrelWidth() / 2f;
        for (int i = 0; i < shape.barrelOffsets().length; i++) {
            double heat = i < pose.heat().length ? pose.heat()[i] : 0.0;
            if (heat > 0.01) {
                float x = shape.barrelOffsets()[i];
                float tip = shape.barrelLength() - barrelRecoil(pose, i);
                glowBox(glow, poses.last().pose(), x - half - 0.3f, -half - 0.3f, tip - 3f, x + half + 0.3f,
                        half + 0.3f, tip + 0.05f, HEAT_RGB, (float) (0.5 * heat));
            }
        }
        poses.popPose();
    }

    private static float barrelRecoil(FlakTurretClientState.Pose pose, int barrel) {
        return (float) (barrel < pose.recoil().length ? pose.recoil()[barrel] : 0.0);
    }

    /** @return ticks since one barrel's last shot, negative for never */
    private static double since(FlakTurretClientState.Pose pose, int barrel) {
        return barrel < pose.sinceShot().length ? pose.sinceShot()[barrel] : -1.0;
    }

    private static final ResourceLocation FX = new ResourceLocation("voidcraft", "textures/effect/flak_fx.png");
    /** The same tiles with the shape in the colour: eyes adds colour and ignores alpha. */
    private static final ResourceLocation FX_ADD = new ResourceLocation("voidcraft",
            "textures/effect/flak_fx_add.png");

    /**
     * The layered muzzle flash at one barrel's tip, in the barrel's frame (+Z out of the muzzle): a forward
     * flame of crossed planes, a star disc across the bore, flame petals thrown off at an angle, side jets
     * from a muzzle brake's ports, and a smoke puff that lingers after the flash. Drawn in the ship's
     * frame with the turret, so it stays on the barrel on a moving hull.
     *
     * @param layer the flash, or the smoke behind it
     * @param tip where the barrel ends
     * @param ports how far behind it the brake throws its jets
     */
    private static void muzzle(Layer layer, MultiBufferSource buffers, PoseStack poses, FlakShellLook look,
            float tip, float ports, double since, int overlay, boolean detail) {
        double flash = layer == Layer.FLASH
                ? look.flash(since) * (AccessibilityHolder.get().flashReduced() ? 0.45 : 1.0) : 0.0;
        double smoke = layer == Layer.SMOKE && detail ? look.smoke(since) : 0.0;
        if (flash <= 0.0 && smoke <= 0.0) {
            return;
        }
        poses.pushPose();
        poses.translate(0.0, 0.0, tip);
        FlakShellLook.FlashColours colours = look.colours();
        int full = 0xF000F0;
        if (flash > 0.0) {
            VertexConsumer add = buffers.getBuffer(RenderType.eyes(FX_ADD));
            float t = (float) (since / look.flashTicks());
            float length = (float) (look.flashLength() * (0.7 + 0.5 * t));
            float width = (float) (look.flashWidth() * (1.0 - 0.3 * t));
            float a = (float) flash;
            for (int plane = 0; plane < 3; plane++) {
                poses.pushPose();
                poses.mulPose(Axis.ZP.rotationDegrees(plane * 60f + (float) since * 25f));
                fxGlow(add, poses, -width / 2, 0f, -length * 0.2f, width / 2, 0f, length, 0, colours.flame(), a,
                        overlay, full);
                fxGlow(add, poses, -width / 4, 0f, -length * 0.15f, width / 4, 0f, length * 0.55f, 0, colours.core(),
                        a, overlay, full);
                poses.popPose();
            }
            // The star across the bore, seen from ahead as the flash itself.
            float disc = width * 1.8f;
            fxDisc(add, poses, disc * 1.6f, 0, colours.halo(), a * 0.7f, overlay, full);
            fxDisc(add, poses, disc, 1, colours.star(), a, overlay, full);
            for (int petal = 0; detail && petal < look.flashPetals(); petal++) {
                poses.pushPose();
                poses.mulPose(Axis.ZP.rotationDegrees(360f * petal / look.flashPetals() + 17f));
                poses.mulPose(Axis.XP.rotationDegrees(-38f));
                fxGlow(add, poses, -width / 5, 0f, 0f, width / 5, 0f, length * 0.45f, 0, colours.petal(), a * 0.8f,
                        overlay, full);
                poses.popPose();
            }
            if (detail && look.sideJets()) {
                for (int side = -1; side <= 1; side += 2) {
                    poses.pushPose();
                    poses.translate(0.0, 0.0, -ports);
                    poses.mulPose(Axis.YP.rotationDegrees(side * 90f));
                    fxGlow(add, poses, -width / 4, 0f, 0f, width / 4, 0f, width * 1.3f, 0, colours.jet(),
                            a * 0.9f, overlay, full);
                    poses.popPose();
                }
            }
        }
        if (smoke > 0.0) {
            // Writes no depth: the barrels' smoke shares planes, and sheets that hide each other tear into stripes.
            VertexConsumer haze = buffers.getBuffer(RenderType.entityTranslucentEmissive(FX));
            float grow = (float) (since / look.smokeTicks());
            float size = (float) (look.flashWidth() * (1.0 + 2.2 * grow));
            poses.pushPose();
            poses.translate(0.0, 0.0, look.flashLength() * (0.2 + 0.6 * grow));
            for (int plane = 0; plane < 3; plane++) {
                poses.pushPose();
                if (plane == 1) {
                    poses.mulPose(Axis.YP.rotationDegrees(90f));
                } else if (plane == 2) {
                    poses.mulPose(Axis.XP.rotationDegrees(90f));
                }
                poses.mulPose(Axis.ZP.rotationDegrees(grow * 40f + plane * 33f));
                fxQuad(haze, poses, -size / 2, -size / 2, 0f, size / 2, size / 2, 0f, 2 + (plane & 1), 0x8A8680,
                        (float) smoke, overlay, 0xF000F0, 4);
                poses.popPose();
            }
            poses.popPose();
        }
        poses.popPose();
    }

    /**
     * A flat quad from one corner to the other in the XY or XZ plane, textured by one atlas tile.
     *
     * @param vertices 4 for a layer that draws both sides of a quad, 8 for one that culls back faces: then the quad
     *                 is wound both ways, since an effect is seen from every side
     */
    private static void fxQuad(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, int tile, int rgb, float alpha, int overlay, int light, int vertices) {
        Matrix4f m = poses.last().pose();
        Matrix3f n = poses.last().normal();
        float u0 = (tile % 2) * 0.5f + 1f / 128f;
        float v0 = (tile / 2) * 0.5f + 1f / 128f;
        float u1 = u0 + 0.5f - 2f / 128f;
        float v1 = v0 + 0.5f - 2f / 128f;
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        // Either a plane along the bore (y fixed, x across, z along) or a plane across it (z fixed).
        float[][] corners = {{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z1}, {x0, y1, z1}};
        float[][] uv = {{u0, v1}, {u1, v1}, {u1, v0}, {u0, v0}};
        for (int k = 0; k < vertices; k++) {
            int i = k < 4 ? k : 7 - k;
            out.vertex(m, corners[i][0], corners[i][1], corners[i][2]).color(r, g, b, alpha).uv(uv[i][0], uv[i][1])
                    .overlayCoords(overlay).uv2(light).normal(n, 0f, 1f, 0f).endVertex();
        }
    }

    /** An additive quad: the fade goes into the colour, since the eyes blend ignores alpha. */
    private static void fxGlow(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, int tile, int rgb, float alpha, int overlay, int light) {
        float a = Math.max(0f, Math.min(1f, alpha));
        int r = Math.round(((rgb >> 16) & 0xFF) * a);
        int g = Math.round(((rgb >> 8) & 0xFF) * a);
        int b = Math.round((rgb & 0xFF) * a);
        fxQuad(out, poses, x0, y0, z0, x1, y1, z1, tile, (r << 16) | (g << 8) | b, 1f, overlay, light, 8);
    }

    /** An additive square across the bore, centred on it. */
    private static void fxDisc(VertexConsumer out, PoseStack poses, float size, int tile, int rgb, float alpha,
            int overlay, int light) {
        fxGlow(out, poses, -size / 2, -size / 2, 0.05f, size / 2, size / 2, 0.05f, tile, rgb, alpha, overlay, light);
    }

    private static ResourceLocation texture(String name) {
        return new ResourceLocation("voidcraft", "block/" + name);
    }

    private static void box(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, TextureAtlasSprite sprite, int light, int overlay, float shade) {
        Matrix4f m = poses.last().pose();
        Matrix3f n = poses.last().normal();
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();
        quad(out, m, n, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, 0, 1, 0, u0, u1, v0, v1, light, overlay, shade);
        quad(out, m, n, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.5f);
        quad(out, m, n, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, u0, u1, v0, v1, light, overlay,
                shade * 0.8f);
        quad(out, m, n, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, 0, 0, -1, u0, u1, v0, v1, light, overlay,
                shade * 0.8f);
        quad(out, m, n, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, 1, 0, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.6f);
        quad(out, m, n, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.6f);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    private static void quad(VertexConsumer out, Matrix4f m, Matrix3f n, float ax, float ay, float az, float bx,
            float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, float nx, float ny,
            float nz, float u0, float u1, float v0, float v1, int light, int overlay, float shade) {
        float c = Math.max(0f, Math.min(1f, shade));
        out.vertex(m, ax, ay, az).color(c, c, c, 1f).uv(u0, v0).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, bx, by, bz).color(c, c, c, 1f).uv(u0, v1).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, cx, cy, cz).color(c, c, c, 1f).uv(u1, v1).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, dx, dy, dz).color(c, c, c, 1f).uv(u1, v0).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
    }

    private static void glowBox(VertexConsumer out, Matrix4f m, float x0, float y0, float z0, float x1,
            float y1, float z1, int rgb, float alpha) {
        if (alpha <= 0.01f) {
            return;
        }
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        float a = Math.min(1f, alpha);
        float[][] faces = {
            {x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0},
            {x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1},
            {x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1},
            {x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0},
            {x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1},
            {x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0},
        };
        for (float[] f : faces) {
            for (int v = 0; v < 12; v += 3) {
                out.vertex(m, f[v], f[v + 1], f[v + 2]).color(r, g, b, a).endVertex();
            }
        }
    }
}

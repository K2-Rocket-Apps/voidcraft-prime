package dev.voidcraft.trial.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.engine.client.draw.HullStepGate;
import dev.voidcraft.adapter.engine.client.draw.HullVisibility;
import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;

/** Disposable client-only drawing probe. Never included in either game jar. */
public final class PlateTrial implements ClientModInitializer {
    private static final RegionId REGION = RegionId.local(new DimensionKey("minecraft", "overworld"));
    private static final ShipId SHIP = new ShipId(1048, 1);
    private static final int P = ShipBand.ORIGIN_XZ;
    private static final int[] FRAMES = {0, 30, 60};
    private final Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
    private MultiBufferSource.BufferSource buffer;
    private int frame;
    private int drawn = -1;
    private int captured;
    private long previousTick = -1;
    private long start = -1;

    @Override
    public void onInitializeClient() {
        if (!Boolean.getBoolean("voidcraft.trial.plate")) {
            return;
        }
        WorldRenderEvents.BEFORE_ENTITIES.register(this::draw);
        WorldRenderEvents.END.register(this::capture);
    }

    private void build() {
        var iron = Blocks.IRON_BLOCK.defaultBlockState();
        var rail = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
        for (int z = -16; z < 16; z++) {
            for (int x = -16; x < 16; x++) {
                cells.put(new BlockPos(x, 0, z), x == -1 || x == 0 ? Blocks.YELLOW_CONCRETE.defaultBlockState() : iron);
                if (z == 15 || x == -16 || x == 15) {
                    for (int y = 1; y <= 3; y++) {
                        cells.put(new BlockPos(x, y, z), rail);
                    }
                }
            }
        }
        for (int z = -4; z < 3; z++) {
            for (int x = 5; x <= 9; x++) {
                cells.put(new BlockPos(x, 2, z), iron);
                if (x == 5 || x == 9) {
                    cells.put(new BlockPos(x, 1, z), rail);
                }
            }
        }
        for (int y = 1; y <= 3; y++) {
            cells.put(new BlockPos(-7, y, 14), Blocks.LADDER.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        }
        var generator = BuiltInRegistries.BLOCK.get(new ResourceLocation("voidcraft", "gravity_generator_capital"));
        if (generator == Blocks.AIR) {
            throw new IllegalStateException("missing gravity generator");
        }
        cells.put(new BlockPos(-7, 1, 1), generator.defaultBlockState());
        cells.put(new BlockPos(-4, 1, 1), Blocks.CHEST.defaultBlockState());
        cells.put(new BlockPos(0, 1, -3), Blocks.STONE_SLAB.defaultBlockState());
        buffer = MultiBufferSource.immediate(new BufferBuilder(2 * 1024 * 1024));
        System.out.println("PLATE cells=" + cells.size());
    }

    private void draw(WorldRenderContext context) {
        var client = Minecraft.getInstance();
        if (captured == FRAMES.length || client.player == null || client.screen != null
                || !client.player.isSpectator() || client.player.getY() < 150 || context.frustum() == null) {
            return;
        }
        if (buffer == null) {
            build();
        }
        long now = context.world().getGameTime();
        if (start < 0) {
            start = now + 40;
        }
        if (now < start) {
            return;
        }
        // The server clock drives the pose. A missed frame must still sample each exact witness pose.
        frame = (int) Math.min(now - start, FRAMES[captured]);
        double angle = Math.toRadians(frame);
        var pose = new HullPose(REGION, frame - 30, 150, 0, 0, 0, Math.sin(angle / 2), Math.cos(angle / 2),
                20, 0, 0, 0, 0, Math.toRadians(20));
        var eye = context.camera().getPosition();
        var pass = new HullVisibility(REGION, new WorldPoint(eye.x, eye.y, eye.z), bounds ->
                context.frustum().isVisible(new AABB(bounds.min().x(), bounds.min().y(), bounds.min().z(),
                        bounds.max().x(), bounds.max().y(), bounds.max().z())));
        for (int i = 0; i < 4; i++) {
            int x = P + (i % 2 - 1) * 16;
            int z = P + (i / 2 - 1) * 16;
            pass.visit(new HullStepGate.Section(SHIP, i), pose, new CellBox(x, 1280, z, x + 15, 1295, z + 15));
        }
        var view = pass.finish();
        if (view.opaque().isEmpty()) {
            return;
        }
        PoseStack stack = context.matrixStack();
        stack.pushPose();
        try {
            stack.translate(pose.px() - eye.x, pose.py() - eye.y, pose.pz() - eye.z);
            stack.mulPose(new Quaternionf((float) pose.qx(), (float) pose.qy(), (float) pose.qz(), (float) pose.qw()));
            for (var section : view.opaque()) {
                for (var entry : cells.entrySet()) {
                    BlockPos pos = entry.getKey();
                    if ((pos.getX() >= 0 ? 1 : 0) + (pos.getZ() >= 0 ? 2 : 0) != section.number()) {
                        continue;
                    }
                    stack.pushPose();
                    stack.translate(pos.getX(), pos.getY(), pos.getZ());
                    client.getBlockRenderer().renderSingleBlock(entry.getValue(), stack, buffer,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                    stack.popPose();
                }
            }
            buffer.endBatch();
        } finally {
            stack.popPose();
        }
        drawn = frame;
        if (previousTick != now) {
            System.out.println("PLATE tick=" + now + " script=" + frame + " x=" + pose.px()
                    + " roll=" + frame + " sections=" + view.opaque().size() + " camera=" + eye);
            previousTick = now;
        }
    }

    private void capture(WorldRenderContext context) {
        if (captured >= FRAMES.length || drawn != FRAMES[captured]) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        String name = "plate-" + drawn + ".png";
        Path path = client.gameDirectory.toPath().resolve(name);
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            image.writeToFile(path);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot capture the scripted plate", failure);
        }
        captured++;
        drawn = -1;
        System.out.println("PLATE captured " + name);
    }
}

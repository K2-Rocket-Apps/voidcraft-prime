package dev.voidcraft.trial.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.engine.client.draw.HullStepGate;
import dev.voidcraft.adapter.engine.client.draw.HullVisibility;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.trial.ScriptedPlate;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;

/** Disposable client-only drawing probe. Never included in either game jar. */
public final class PlateTrial implements ClientModInitializer {
    private static final ShipId SHIP = new ShipId(1048, 1);
    private static final int[] FRAMES = {0, 30, 60};
    private static final long START = 6080;
    private final Map<Integer, Map<BlockPos, BlockState>> sections = new TreeMap<>();
    private MultiBufferSource.BufferSource buffer;
    private ClientLevel world;
    private int drawn = -1;
    private long previousTick = -1;
    private int next;
    private boolean ready;
    private long reported = -1;
    private final boolean ship = Boolean.getBoolean("voidcraft.trial.endeavour");
    private final int distance = Boolean.getBoolean("voidcraft.trial.terrain") ? 24 : 0;

    @Override
    public void onInitializeClient() {
        if (!Boolean.getBoolean("voidcraft.trial.plate")) {
            return;
        }
        if (Boolean.getBoolean("voidcraft.trial.aboard")) {
            dev.voidcraft.adapter.fabric.client.ship.AboardTrial.install();
            return;
        }
        WorldRenderEvents.BEFORE_ENTITIES.register(this::draw);
        WorldRenderEvents.END.register(this::capture);
    }

    private void build() {
        var cells = ship ? ScriptedPlate.endeavour() : ScriptedPlate.build();
        var graphics = GraphicsSettingsHolder.get();
        if (graphics.terrainLod().chunks() != distance) {
            GraphicsSettingsHolder.set(graphics.withTerrainLod(graphics.terrainLod().withChunks(distance)));
        }
        ScriptedPlate.report(cells);
        cells.forEach((pos, state) -> sections.computeIfAbsent(ScriptedPlate.section(pos),
                ignored -> new LinkedHashMap<>()).put(pos.subtract(ScriptedPlate.BASE), state));
        if (sections.size() != 8) throw new AssertionError("unexpected section set " + sections.keySet());
        buffer = MultiBufferSource.immediate(new BufferBuilder(2 * 1024 * 1024));
    }

    private void draw(WorldRenderContext context) {
        drawn = -1;
        var client = Minecraft.getInstance();
        if (world != context.world()) {
            world = context.world();
            previousTick = -1;
            reported = -1;
            ready = false;
            next = 0;
        }
        if (world.dimension() != Level.OVERWORLD || next == FRAMES.length
                || client.player == null || client.screen != null || !client.player.isSpectator()
                || client.player.getY() < 150 || context.frustum() == null) {
            return;
        }
        if (buffer == null) build();
        // The trial server holds daylight at 4000 until all spectators are ready.
        long now = world.getDayTime();
        if (!ready && now == 4000) {
            if (reported < 0 || world.getGameTime() - reported >= 40) {
                reported = world.getGameTime();
                System.out.println("PLATE warming " + TerrainLodPass.describe());
            }
            if (distance > 0) {
                String line = TerrainLodPass.describe();
                if (!line.contains("setting=" + distance + " chunks") || !line.contains("failed=false")
                        || !line.matches(".*maxRadius=[1-9][0-9]* .*")) return;
            }
            ready = true;
            System.out.println("PLATE ready " + world.dimension().location());
        }
        if (!ready) return;
        // A time sync packet can move the client's daylight clock back one tick. Hold
        // the last drawn pose until daylight catches up. Captures still require the exact
        // live tick and the log keeps every reversal visible.
        if (now < previousTick) {
            System.out.println("PLATE clock correction day=" + now + " game=" + world.getGameTime()
                    + " holding=" + previousTick);
            now = previousTick;
        }
        long elapsed = now - START;
        while (next < FRAMES.length && elapsed > FRAMES[next]) {
            System.out.println("PLATE missed step=" + FRAMES[next++] + " day=" + now);
        }
        if (next == FRAMES.length || elapsed < -60) return;
        int frame = (int) Math.max(0, elapsed);
        var pose = ScriptedPlate.pose(frame);
        var eye = context.camera().getPosition();
        var dimension = world.dimension().location();
        var camera = RegionId.local(new dev.voidcraft.model.space.DimensionKey(
                dimension.getNamespace(), dimension.getPath()));
        var pass = new HullVisibility(camera, new WorldPoint(eye.x, eye.y, eye.z), bounds ->
                context.frustum().isVisible(new AABB(bounds.min().x(), bounds.min().y(), bounds.min().z(),
                        bounds.max().x(), bounds.max().y(), bounds.max().z())));
        sections.keySet().forEach(key -> pass.visit(new HullStepGate.Section(SHIP, key), pose, ScriptedPlate.box(key)));
        var view = pass.finish();
        var visible = view.opaque().stream().map(HullStepGate.Section::number).sorted().toList();
        if (previousTick != now) {
            System.out.println("PLATE day=" + now + " game=" + world.getGameTime() + " " + ScriptedPlate.marker(frame)
                    + " sections=" + visible + " camera=" + eye + " dimension=" + dimension);
            previousTick = now;
        }
        if (visible.size() != sections.size() || !sections.keySet().equals(new java.util.TreeSet<>(visible))) {
            System.out.println("PLATE culled day=" + now);
            return;
        }
        PoseStack stack = context.matrixStack();
        stack.pushPose();
        try {
            stack.translate(pose.px() - eye.x, pose.py() - eye.y, pose.pz() - eye.z);
            stack.mulPose(new Quaternionf((float) pose.qx(), (float) pose.qy(), (float) pose.qz(), (float) pose.qw()));
            for (var section : view.opaque()) {
                for (var entry : sections.get(section.number()).entrySet()) {
                    BlockPos pos = entry.getKey();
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
        if (elapsed == FRAMES[next]) drawn = frame;
    }

    private void capture(WorldRenderContext context) {
        if (next == FRAMES.length || drawn != FRAMES[next] || context.world() != world
                || world.getDayTime() != START + drawn) return;
        Minecraft client = Minecraft.getInstance();
        String name = "plate-" + drawn + ".png";
        Path path = client.gameDirectory.toPath().resolve(name);
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            image.writeToFile(path);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot capture the scripted plate", failure);
        }
        next++;
        System.out.println("PLATE terrain " + drawn + " " + TerrainLodPass.describe());
        System.out.println("PLATE captured " + name + " day=" + world.getDayTime()
                + " game=" + world.getGameTime() + " " + ScriptedPlate.marker(drawn));
        drawn = -1;
    }
}

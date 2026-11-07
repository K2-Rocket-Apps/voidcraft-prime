package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.transporter.InhibitorRipple;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws the transport inhibitor's ripple on the walls of the room this player stands in (plan section 5.8, ADR-0152
 * Amendment 18), while the server says a working inhibitor holds it. The walls are the client's own sight of the ship
 * it stands aboard: the faces of the solid blocks bordering the air the player can walk to, found by a bounded walk
 * ({@value #MOST_CELLS} cells, {@value #MOST_FACES} faces) once a second in the ship's own blocks and drawn in her
 * moving frame. Client thread only.
 */
public final class InhibitorRippleClient {

    /** The most air cells one walk visits. */
    static final int MOST_CELLS = 2_000;

    /** The most wall faces drawn. */
    static final int MOST_FACES = 600;

    private static int mode = -1;
    // When the walk last ran; WALK_NOW asks for one on the next tick. Long.MIN_VALUE here overflowed
    // (clientTick - MIN_VALUE < 0), so the throttle below always returned and the ripple was never drawn.
    private static final long WALK_NOW = -20L;
    private static long walkedAt = WALK_NOW;
    private static long walkedShip;
    private static List<Face> faces = List.of();
    private static long clientTick;

    private InhibitorRippleClient() {
    }

    /** Registers the receiver, the walk and the draw; once. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.INHIBITOR_FIELD,
                (client, handler, buf, sender) -> {
                    int told = buf.readVarInt();
                    client.execute(() -> {
                        mode = told >= 0 && told < InhibitorMode.values().length ? told : -1;
                        walkedAt = clientTick + WALK_NOW;
                    });
                });
        ClientTickEvents.END_CLIENT_TICK.register(InhibitorRippleClient::tick);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(InhibitorRippleClient::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            mode = -1;
            faces = List.of();
        }));
    }

    private static void tick(Minecraft client) {
        clientTick++;
        if (mode < 0 || client.level == null || client.player == null) {
            faces = List.of();
            return;
        }
        if (clientTick - walkedAt < 20) {
            return;
        }
        walkedAt = clientTick;
        Optional<Long> ship = VsClientShipTransforms.shipCarrying(client.player);
        Optional<Matrix4dc> toWorld = ship.flatMap(id -> VsClientShipTransforms.renderShipToWorld(client.level, id));
        if (ship.isEmpty() || toWorld.isEmpty()) {
            faces = List.of();
            return;
        }
        Vector3d feet = new Vector3d(client.player.getX(), client.player.getY() + 0.5, client.player.getZ());
        new Matrix4d(toWorld.get()).invert().transformPosition(feet);
        walkedShip = ship.get();
        faces = walk(client.level, BlockPos.containing(feet.x, feet.y, feet.z));
    }

    /** The walls round the air the player can reach, nearest first, bounded. */
    static List<Face> walk(ClientLevel level, BlockPos start) {
        List<Face> found = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        if (solid(level, start)) {
            return found;
        }
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && seen.size() < MOST_CELLS && found.size() < MOST_FACES) {
            BlockPos cell = queue.poll();
            for (Direction side : Direction.values()) {
                BlockPos next = cell.relative(side);
                if (next.distManhattan(start) > InhibitorRipple.REACH * 2) {
                    continue;
                }
                if (solid(level, next)) {
                    found.add(new Face(cell, side, cell.distSqr(start)));
                } else if (seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        return List.copyOf(found);
    }

    private static boolean solid(ClientLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !state.isAir() && state.isCollisionShapeFullBlock(level, pos);
    }

    private static void render(WorldRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        if (mode < 0 || faces.isEmpty() || client.level == null || context.camera() == null) {
            return;
        }
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(client.level, walkedShip);
        if (toWorld.isEmpty() || client.player == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
        double seconds = (clientTick + context.tickDelta()) / 20.0;
        boolean reduced = TransporterSettingsHolder.get().motionReduced(AccessibilityHolder.get());
        int rgb = InhibitorRipple.rgb(mode == InhibitorMode.LOCKDOWN.ordinal(),
                TransporterSettingsHolder.get().coloursSafe(AccessibilityHolder.get()));
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        Vec3 eye = client.player.getEyePosition(context.tickDelta());
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        try {
            Vector3d a = new Vector3d();
            Vector3d c = new Vector3d();
            for (Face face : faces) {
                for (InhibitorRipple.Segment segment : InhibitorRipple.lattice()) {
                    face.point(segment.u0(), segment.v0(), a);
                    face.point(segment.u1(), segment.v1(), c);
                    toWorld.get().transformPosition(a);
                    toWorld.get().transformPosition(c);
                    double metres = Math.sqrt(a.distanceSquared(eye.x, eye.y, eye.z));
                    int alpha = (int) Math.round(255 * InhibitorRipple.strength(metres, seconds, reduced));
                    if (alpha <= 2) {
                        continue;
                    }
                    buffer.vertex(pose, (float) (a.x - camera.x), (float) (a.y - camera.y), (float) (a.z - camera.z))
                            .color(r, g, b, alpha).endVertex();
                    buffer.vertex(pose, (float) (c.x - camera.x), (float) (c.y - camera.y), (float) (c.z - camera.z))
                            .color(r, g, b, alpha).endVertex();
                }
            }
        } finally {
            Tesselator.getInstance().end();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * One wall face seen from the air: the solid block's face toward {@code air}.
     *
     * @param air the air cell, in the ship's blocks
     * @param side which way the wall is from it
     * @param distanceSquared how far from where the walk began
     */
    record Face(BlockPos air, Direction side, double distanceSquared) {

        /** A point of the face, 1 mm into the air, at its own u and v. */
        void point(double u, double v, Vector3d into) {
            double x = air.getX();
            double y = air.getY();
            double z = air.getZ();
            double inset = 0.999;
            switch (side) {
                case UP -> into.set(x + u, y + inset, z + v);
                case DOWN -> into.set(x + u, y + 1.0 - inset, z + v);
                case NORTH -> into.set(x + u, y + v, z + 1.0 - inset);
                case SOUTH -> into.set(x + u, y + v, z + inset);
                case WEST -> into.set(x + 1.0 - inset, y + v, z + u);
                default -> into.set(x + inset, y + v, z + u);
            }
        }
    }
}

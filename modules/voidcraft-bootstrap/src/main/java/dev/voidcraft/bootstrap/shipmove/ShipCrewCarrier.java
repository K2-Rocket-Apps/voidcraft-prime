package dev.voidcraft.bootstrap.shipmove;

import dev.voidcraft.adapter.fabric.gravity.PlacementSettle;
import dev.voidcraft.bootstrap.engine.CrewCarry;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Who stands aboard a ship, and how they are put back on her deck after a native move (ADR-0163's crew placement,
 * shared by Issue #39's planet transfer and Issue #745's {@code ship space}). Seen live: a client standing aboard
 * while her hull is teleported drags its own player by the hull's whole move. Each placed player's drag state is
 * therefore forgotten before and after the teleport, and for {@link #SETTLE_TICKS} ticks more.
 *
 * <p>Server thread only.
 */
public final class ShipCrewCarrier {

    /** Ticks after a placement for which a player's drag state is still forgotten. */
    public static final int SETTLE_TICKS = 3;

    /** A player aboard and where she stands in the ship's own frame. */
    public record Aboard(ServerPlayer player, ModelPoint local) {
        public Aboard {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(local, "local");
        }
    }

    private final CrewCarry carry;
    private final Map<UUID, Integer> settling = new HashMap<>();

    /** @param carry how the engine drags a player with the hull under them, forgotten around every placement */
    public ShipCrewCarrier(CrewCarry carry) {
        this.carry = Objects.requireNonNull(carry, "carry");
    }

    /**
     * Whether a ship-local point is aboard: inside the hull's block extent, a block's margin to each side and below,
     * and four blocks above it, so a player standing on her top deck counts.
     */
    public static boolean inside(BlockRegion extent, ModelPoint local) {
        return local.x() >= extent.min().x() - 1 && local.x() <= extent.max().x() + 2
                && local.y() >= extent.min().y() - 1 && local.y() <= extent.max().y() + 4
                && local.z() >= extent.min().z() - 1 && local.z() <= extent.max().z() + 2;
    }

    /** The players of {@code level} aboard a ship of that level, in the level's player order. */
    public static List<Aboard> aboard(ServerLevel level, ShipFrame frame, BlockRegion extent) {
        List<Aboard> aboard = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            ModelPoint local = feetOf(frame, new WorldPoint(player.getX(), player.getY(), player.getZ()),
                    player.getEyeHeight());
            if (inside(extent, local)) { aboard.add(new Aboard(player, local)); }
        }
        return aboard;
    }

    /** Forgets a player's drag state and stops her, before her ship is moved under her. */
    public void release(ServerPlayer player) {
        carry.forgetCarrier(player);
        player.setDeltaMovement(0, 0, 0);
    }

    /** Facing after a move, in Minecraft degrees. */
    public record Look(float yaw, float pitch) {
    }

    /** Rotate a passenger's facing by the same change of frame as the deck. */
    public static Look carriedLook(Rotation from, Rotation to, float yaw, float pitch) {
        if (from.equals(to)) {
            return new Look(yaw, pitch);
        }
        double heading = Math.toRadians(yaw);
        double angle = Math.toRadians(pitch);
        double flat = Math.cos(angle);
        WorldVector was = new WorldVector(-Math.sin(heading) * flat, -Math.sin(angle), Math.cos(heading) * flat);
        WorldVector now = to.rotate(from.unrotate(was));
        double horizontal = Math.hypot(now.x(), now.z());
        float facing = horizontal < 1e-10 ? yaw : (float) Math.toDegrees(Math.atan2(-now.x(), now.z()));
        return new Look(facing, (float) Math.toDegrees(Math.atan2(-now.y(), horizontal)));
    }

    /**
     * Puts a player with her feet at a ship-local point of a ship's frame in {@code level}, at rest, keeping her
     * facing. Her eye is put her eye height above those feet along the ship's own up, and her position her eye height
     * below that eye in the world, which is how artificial gravity reads feet back from a player (ADR-0079,
     * {@code CrewGravityService.positionAt}). On a level hull that is the point itself; on one that arrived tilted
     * (ADR-0170 Amendment 1: a hull released into space wears Earth's orientation there), putting the point itself
     * left a weightless player's feet beside her deck, and her field never took them.
     */
    public void place(ServerPlayer player, ServerLevel level, ShipFrame frame, ModelPoint local) {
        place(player, level, frame, local, player.getYRot());
    }

    /**
     * As {@link #place(ServerPlayer, ServerLevel, ShipFrame, ModelPoint)}, facing {@code yaw}: a ship that turned in
     * the move turns her crew with her.
     */
    public void place(ServerPlayer player, ServerLevel level, ShipFrame frame, ModelPoint local, float yaw) {
        place(player, level, frame, local, new Look(yaw, player.getXRot()));
    }

    /** A long move has no client drag to turn the player's gaze with the deck. */
    public void placeAfterTurn(ServerPlayer player, ServerLevel level, ShipFrame frame, ModelPoint local,
            Rotation before) {
        place(player, level, frame, local, carriedLook(before, frame.rotation(), player.getYRot(), player.getXRot()));
    }

    private void place(ServerPlayer player, ServerLevel level, ShipFrame frame, ModelPoint local, Look look) {
        WorldPoint at = standingAt(frame, local, player.getEyeHeight());
        carry.forgetCarrier(player);
        player.teleportTo(level, at.x(), at.y(), at.z(), net.minecraft.util.Mth.wrapDegrees(look.yaw()), look.pitch());
        player.setDeltaMovement(0, 0, 0);
        carry.forgetCarrier(player);
        settling.put(player.getUUID(), SETTLE_TICKS);
        PlacementSettle.server().placed(player.getUUID(), at.x(), at.y(), at.z());
    }

    /**
     * The entity position of a player whose feet are at a ship-local point: her eye her eye height above those feet
     * along the ship's own up, and her position that height below the eye in the world. It is the inverse of how
     * artificial gravity reads feet back ({@code CrewGravityService.feetFromEye}), whatever the ship's attitude.
     *
     * @param frame the ship's frame
     * @param feet where the feet go, in her frame
     * @param eyeHeight the player's eye height, metres
     * @return the world position to put the player at
     */
    public static WorldPoint standingAt(ShipFrame frame, ModelPoint feet, double eyeHeight) {
        WorldPoint eye = frame.toWorld(new ModelPoint(feet.x(), feet.y() + eyeHeight / frame.scale(), feet.z()));
        return new WorldPoint(eye.x(), eye.y() - eyeHeight, eye.z());
    }

    /** A standing player's eye height, for a player known only by where she was (a logout record). */
    public static final double STANDING_EYE_HEIGHT = 1.62;

    /**
     * Where a player's feet are in a ship's frame, read as artificial gravity reads them: her eye in the world, then
     * her eye height down the ship's own up ({@code CrewGravityService.feetFromEye}). {@link #standingAt} is its
     * inverse, so a crew member recorded here and placed there stands where she stood, on a tilted hull too.
     *
     * @param frame the ship's frame
     * @param position the player's entity position in the world
     * @param eyeHeight her eye height, metres
     * @return her feet, in the ship's frame
     */
    public static ModelPoint feetOf(ShipFrame frame, WorldPoint position, double eyeHeight) {
        ModelPoint eye = frame.toModel(new WorldPoint(position.x(), position.y() + eyeHeight, position.z()));
        return new ModelPoint(eye.x(), eye.y() - eyeHeight / frame.scale(), eye.z());
    }

    /** Once a tick: a placed player's drag state is forgotten until the hull's teleport is behind her. */
    public void settle(MinecraftServer server) {
        // A report far from a placement is refused for a while after its tick (PlacementSettle).
        PlacementSettle.server().tick(System.nanoTime());
        if (settling.isEmpty()) { return; }
        var entries = settling.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) { carry.forgetCarrier(player); }
            if (player == null || entry.getValue() <= 1) {
                entries.remove();
            } else {
                entry.setValue(entry.getValue() - 1);
            }
        }
    }

    /** Whether any player is still settling. */
    public boolean settling() {
        return !settling.isEmpty();
    }
}

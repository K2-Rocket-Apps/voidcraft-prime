package dev.voidcraft.adapter.fabric.space;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Which players the server currently treats as weightless, which are holding their breath in
 * vacuum, and which are breathing their suit's tank (ADR-0107). The life-support hook decides all
 * three once a tick; the mixins that must agree with it read them here.
 *
 * <p>Server game thread only, like the hook and every mixin target that reads it. Cleared when the
 * server stops, so an integrated server's next world starts empty.
 */
public final class SpaceWeightless {

    private static final Set<UUID> WEIGHTLESS = new HashSet<>();
    private static final Set<UUID> IN_VACUUM = new HashSet<>();
    private static final Set<UUID> ON_TANK = new HashSet<>();
    private static final Map<UUID, Vec3> IMPULSES = new HashMap<>();

    private SpaceWeightless() {
    }

    /**
     * @param player a player
     * @return whether no artificial gravity holds them in voidcraft:space this tick
     */
    public static boolean isWeightless(ServerPlayer player) {
        return WEIGHTLESS.contains(player.getUUID());
    }

    /**
     * @param player a player
     * @return whether they are in vacuum this tick, so vanilla must not refill their air bar
     */
    public static boolean isInVacuum(ServerPlayer player) {
        return IN_VACUUM.contains(player.getUUID());
    }

    /**
     * @param player a player
     * @param weightless whether no artificial gravity holds them in voidcraft:space
     * @param inVacuum whether they are in vacuum
     */
    public static void record(ServerPlayer player, boolean weightless, boolean inVacuum) {
        UUID id = player.getUUID();
        if (weightless) {
            WEIGHTLESS.add(id);
        } else {
            WEIGHTLESS.remove(id);
        }
        if (inVacuum) {
            IN_VACUUM.add(id);
        } else {
            IN_VACUUM.remove(id);
        }
    }

    /**
     * @param player a player
     * @return whether they are breathing their suit's tank, in vacuum or under water, so vanilla must not take
     *     their breath
     */
    public static boolean isOnTank(ServerPlayer player) {
        return ON_TANK.contains(player.getUUID());
    }

    /**
     * @param player a player
     * @param onTank whether they are breathing their suit's tank this tick, with air left in it
     */
    public static void recordTank(ServerPlayer player, boolean onTank) {
        if (onTank) {
            ON_TANK.add(player.getUUID());
        } else {
            ON_TANK.remove(player.getUUID());
        }
    }

    /**
     * The server sent a weightless player a velocity — knockback, an explosion, a decompression
     * gust, a teleport — which the drift check must take as their new line rather than as a cheat.
     *
     * @param player the player
     * @param velocity the velocity sent, metres per tick
     */
    public static void noteImpulse(ServerPlayer player, Vec3 velocity) {
        if (isWeightless(player)) {
            IMPULSES.put(player.getUUID(), velocity);
        }
    }

    /**
     * @param player a player
     * @return the last velocity the server sent them since this was last asked, if any
     */
    public static Optional<Vec3> takeImpulse(ServerPlayer player) {
        return Optional.ofNullable(IMPULSES.remove(player.getUUID()));
    }

    /** @param player a player who left, or stopped being tracked */
    public static void forget(UUID player) {
        WEIGHTLESS.remove(player);
        IN_VACUUM.remove(player);
        ON_TANK.remove(player);
        IMPULSES.remove(player);
    }

    /** Forget everyone: the server stopped. */
    public static void clear() {
        WEIGHTLESS.clear();
        IN_VACUUM.clear();
        ON_TANK.clear();
        IMPULSES.clear();
    }

    /**
     * Put a player who failed the drift check back on their line (ADR-0107 D6): a teleport, as
     * vanilla answers "moved wrongly", and the line's velocity sent as their motion so an honest
     * client resumes the drift it should have had.
     *
     * @param player the player
     * @param x where to put them, metres east
     * @param y metres up
     * @param z metres south
     * @param vx the line's velocity, metres per tick
     * @param vy metres per tick
     * @param vz metres per tick
     * @return whether they were rewound; not when the line's point is inside blocks
     */
    public static boolean rewind(ServerPlayer player, double x, double y, double z, double vx, double vy, double vz) {
        // Never into blocks: a line extrapolated across a hull's edge can end inside one.
        net.minecraft.world.phys.AABB there = player.getBoundingBox()
                .move(x - player.getX(), y - player.getY(), z - player.getZ());
        if (!player.level().noCollision(player, there)) {
            return false;
        }
        player.connection.teleport(x, y, z, player.getYRot(), player.getXRot());
        player.setDeltaMovement(vx, vy, vz);
        player.hurtMarked = true;
        return true;
    }

    /**
     * @param player a player
     * @param inflate how far around their box to look
     * @return whether a world block is within that distance of their box
     */
    public static boolean touchesWorldBlock(ServerPlayer player, double inflate) {
        return !player.level().noCollision(player, player.getBoundingBox().inflate(inflate));
    }
}

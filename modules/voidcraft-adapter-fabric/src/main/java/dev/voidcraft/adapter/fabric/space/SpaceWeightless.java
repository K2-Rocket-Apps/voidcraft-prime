package dev.voidcraft.adapter.fabric.space;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/**
 * Which players the server currently treats as weightless, and which are holding their breath in
 * vacuum (ADR-0107). The life-support hook decides both once a tick; the mixins that must agree
 * with it read them here.
 *
 * <p>Server game thread only, like the hook and every mixin target that reads it. Cleared when the
 * server stops, so an integrated server's next world starts empty.
 */
public final class SpaceWeightless {

    private static final Set<UUID> WEIGHTLESS = new HashSet<>();
    private static final Set<UUID> IN_VACUUM = new HashSet<>();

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

    /** @param player a player who left, or stopped being tracked */
    public static void forget(UUID player) {
        WEIGHTLESS.remove(player);
        IN_VACUUM.remove(player);
    }

    /** Forget everyone: the server stopped. */
    public static void clear() {
        WEIGHTLESS.clear();
        IN_VACUUM.clear();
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
     */
    public static void rewind(ServerPlayer player, double x, double y, double z, double vx, double vy, double vz) {
        player.connection.teleport(x, y, z, player.getYRot(), player.getXRot());
        player.setDeltaMovement(vx, vy, vz);
        player.hurtMarked = true;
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

package dev.voidcraft.adapter.fabric.space;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /voidcraftdev space go [x y z]}: a developer's way into {@code voidcraft:space}. It puts the player who runs
 * it in the space dimension, at the given position or, with none, at the default arrival: 3 km short of the default
 * pack's Cradle, at the height the build band is centred on, turned to face its waystation, which is where the live
 * proofs look at the sky from.
 *
 * <p>It moves one player and nothing else: no ship, no block, no item and no game mode changes. A player riding
 * something is dismounted and the vehicle stays where it was; and the player is as weightless as ADR-0107 makes
 * everyone there, and, in survival or adventure without a sealed suit, as exposed to vacuum. Going back is
 * {@code space back} (or vanilla's own {@code /execute in minecraft:overworld run tp @s <x> <y> <z>}). A console has
 * no player to move, so it is refused
 * and told to name one ({@code execute as <player> at <player> run voidcraftdev space go}; the {@code at} makes a
 * relative position relative to them and not to the console).
 *
 * <p>{@code /voidcraftdev space back [x y z]} is the way home ({@link #back}): it puts the player in the overworld at
 * the position given or, with none, at their own respawn point when that is in the overworld, else the world spawn.
 */
final class SpaceTravel {

    /** Where {@code space go} puts a player with no position given: the Cradle's approach, in the band's middle. */
    static final Vec3 DEFAULT_ARRIVAL = new Vec3(150_000.5, 128.5, 3_000.5);

    /** What the default arrival faces: the default pack's waystation. */
    static final Vec3 DEFAULT_FOCUS = new Vec3(150_700.5, 140.5, 150.5);

    private SpaceTravel() {
    }

    /**
     * @param target where the player is to be put
     * @param minY the lowest block height of the dimension
     * @param maxYExclusive one above the highest
     * @param withinBorder whether an x and a z are inside the dimension's world border (a shrunken border is the
     *     operator's, and a survival player put outside it would take border damage at once)
     * @return why the position is refused, or empty when the player may be put there
     */
    static Optional<String> refusal(Vec3 target, int minY, int maxYExclusive, BorderTest withinBorder) {
        if (!Double.isFinite(target.x) || !Double.isFinite(target.y) || !Double.isFinite(target.z)) {
            return Optional.of("a position must be finite numbers");
        }
        if (!withinBorder.contains(target.x, target.z)) {
            return Optional.of("x and z must be inside the world border");
        }
        if (target.y < minY || target.y >= maxYExclusive) {
            return Optional.of(String.format(Locale.ROOT, "y must be from %d to %d in voidcraft:space", minY,
                    maxYExclusive - 1));
        }
        return Optional.empty();
    }

    /** Whether a horizontal position is inside the world border. */
    @FunctionalInterface
    interface BorderTest {

        boolean contains(double x, double z);
    }

    /**
     * @param from where the player stands
     * @param to what they look at
     * @return the yaw in degrees, Minecraft's way: 0 faces +z (south), 90 faces -x (west)
     */
    static float yawToward(Vec3 from, Vec3 to) {
        return (float) Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z));
    }

    /**
     * @param from where the player stands
     * @param to what they look at
     * @return the pitch in degrees: negative looks up
     */
    static float pitchToward(Vec3 from, Vec3 to) {
        double horizontal = Math.hypot(to.x - from.x, to.z - from.z);
        return (float) -Math.toDegrees(Math.atan2(to.y - from.y, horizontal));
    }

    /**
     * Puts the player who ran the command in {@code voidcraft:space}.
     *
     * @param source who ran it
     * @param requested the position they named, or empty for the default arrival
     * @return 1 when a player was moved, 0 when the command was refused
     */
    static int go(CommandSourceStack source, Optional<Vec3> requested) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("only a player can go to space; to send one, run "
                    + "`execute as <player> run voidcraftdev space go`"));
            return 0;
        }
        ServerLevel space = source.getServer().getLevel(SpaceDimension.LEVEL);
        if (space == null) {
            source.sendFailure(Component.literal("voidcraft:space is not loaded on this server"));
            return 0;
        }
        Vec3 target = requested.orElse(DEFAULT_ARRIVAL);
        Optional<String> refused = refusal(target, space.getMinBuildHeight(), space.getMaxBuildHeight(),
                space.getWorldBorder()::isWithinBounds);
        if (refused.isPresent()) {
            source.sendFailure(Component.literal("not going to " + format(target) + ": " + refused.get()));
            return 0;
        }
        float yaw = requested.isPresent() ? player.getYRot() : yawToward(target, DEFAULT_FOCUS);
        float pitch = requested.isPresent() ? player.getXRot() : pitchToward(target, DEFAULT_FOCUS);
        // The form vanilla's own /tp uses: it also wakes a sleeper (who would otherwise keep the overworld bed occupied
        // for good), puts a short chunk ticket where they land and turns their head. The fall they were in is over.
        player.teleportTo(space, target.x, target.y, target.z, Set.<RelativeMovement>of(), yaw, pitch);
        player.resetFallDistance();
        String where = format(target);
        String exposure = player.gameMode.getGameModeForPlayer().isSurvival()
                ? ", and without a sealed space suit vacuum will hurt them (ADR-0107)" : "";
        source.sendSuccess(() -> Component.literal(player.getGameProfile().getName() + " is in voidcraft:space at "
                + where + ", weightless" + exposure + " (back: /voidcraftdev space back)"),
                false);
        return 1;
    }

    /**
     * Puts the player who ran the command back in the overworld, the way {@link #go} put them in space. It moves one
     * player and changes nothing else (no game mode, item or ship); a rider is dismounted and a sleeper woken.
     *
     * @param source who ran it
     * @param requested the position they named, or empty for their respawn point (when it is in the overworld) or the
     *     world spawn
     * @return 1 when a player was moved, 0 when the command was refused
     */
    static int back(CommandSourceStack source, Optional<Vec3> requested) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("only a player can come back from space; to bring one, run "
                    + "`execute as <player> run voidcraftdev space back`"));
            return 0;
        }
        ServerLevel overworld = source.getServer().getLevel(Level.OVERWORLD);
        if (overworld == null) {
            source.sendFailure(Component.literal("minecraft:overworld is not loaded on this server"));
            return 0;
        }
        Vec3 target;
        if (requested.isPresent()) {
            target = requested.get();
        } else {
            BlockPos respawn = player.getRespawnPosition();
            BlockPos at = respawn != null && Level.OVERWORLD.equals(player.getRespawnDimension())
                    ? respawn : overworld.getSharedSpawnPos();
            target = Vec3.atBottomCenterOf(at);
        }
        Optional<String> refused = refusal(target, overworld.getMinBuildHeight(), overworld.getMaxBuildHeight(),
                overworld.getWorldBorder()::isWithinBounds);
        if (refused.isPresent()) {
            source.sendFailure(Component.literal("not going to " + format(target) + ": " + refused.get()));
            return 0;
        }
        player.teleportTo(overworld, target.x, target.y, target.z, Set.<RelativeMovement>of(), player.getYRot(),
                player.getXRot());
        player.resetFallDistance();
        String where = format(target);
        source.sendSuccess(() -> Component.literal(player.getGameProfile().getName()
                + " is back in minecraft:overworld at " + where), false);
        return 1;
    }

    static String format(Vec3 position) {
        return String.format(Locale.ROOT, "(%.1f, %.1f, %.1f)", position.x, position.y, position.z);
    }
}

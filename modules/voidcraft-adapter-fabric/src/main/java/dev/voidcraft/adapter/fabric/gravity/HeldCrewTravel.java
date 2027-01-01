package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.adapter.fabric.gravity.mixin.EntityDeckFrameAccessor;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * One tick of the server's copy of a player a ship's field holds, in place of vanilla's {@code travel}.
 *
 * <p>Their client moves them. Vanilla runs the same movement on the server's copy as well and throws the place away,
 * but not the motion: the copy stands upright in the world, so on a deck that leans far enough it stands on nothing
 * and falls, at up to 2.7 blocks a tick, and the next thing that hurt them sent that to their client, which threw them
 * off the ship.
 *
 * <p>For the same reason her blocks are asked where the player really stands, in her frame: upside down, that copy
 * hangs above her deck, and magma, fire, a berry bush or a wither rose did not touch it.
 *
 * <p>One instance per player on the server. Server thread only; the port is set once by the composition root.
 */
public final class HeldCrewTravel {

    /**
     * Where a held player stands.
     *
     * @param ship her engine id
     * @param feet their feet in her frame, as the server last accepted them
     * @param attitude her attitude, from her axes to the world's
     * @param moves how often the server has moved them so far
     */
    public record Footing(long ship, Vec3 feet, Quaterniondc attitude, long moves) {

        public Footing {
            Objects.requireNonNull(feet, "feet");
            attitude = new Quaterniond(Objects.requireNonNull(attitude, "attitude"));
        }
    }

    private static final int UNLIT = Integer.MIN_VALUE;
    /** What vanilla takes for no motion at all along one of the world's axes, at the start of every tick. */
    private static final double ROUNDED_AWAY = 0.003;

    private static volatile Function<ServerPlayer, Optional<Footing>> footings = player -> Optional.empty();

    /** Where they stood the last time her blocks were asked, on which ship. */
    private Optional<Footing> last = Optional.empty();
    /** The player's own tick that was. */
    private int lastTick;
    private Optional<BlockPos> supporting = Optional.empty();
    /** The motion the last tick left their copy with, in the world. */
    private Vec3 left = Vec3.ZERO;
    /** How far the fire they stand in has got with them; vanilla forgets it when their copy stands in none. */
    private int kindled = UNLIT;

    /** @param standing where a player a field holds stands, empty when none does */
    public static void standingAt(Function<ServerPlayer, Optional<Footing>> standing) {
        footings = Objects.requireNonNull(standing, "standing");
    }

    /**
     * @param player a player on the server
     * @return true when a field holds them and this was their tick, so vanilla's must not run
     */
    public boolean travel(ServerPlayer player) {
        Optional<Footing> footing = footings.apply(player);
        if (footing.isEmpty()) {
            last = Optional.empty();
            supporting = Optional.empty();
            left = Vec3.ZERO;
            kindled = UNLIT;
            return false;
        }
        Footing now = footing.get();
        // The world's axes are not hers: rounded along them, part of an old blow would never die away on a ship that
        // leans far over, and the next one would send it to their client.
        Vec3 motion = player.getDeltaMovement();
        player.setDeltaMovement(HeldCrewMotion.after(new Vec3(whole(motion.x, left.x), whole(motion.y, left.y),
                whole(motion.z, left.z)), now.attitude()));
        touch(player, now);
        left = player.getDeltaMovement();
        last = footing;
        lastTick = player.tickCount;
        return true;
    }

    /**
     * The jump vanilla gives the server's copy of a player whose client has left the ground. A held one's goes up from
     * her deck: whatever hurts them before it has died away sends it to their client.
     *
     * @param player a player on the server
     * @param vanilla vanilla's jump
     */
    public static void jump(ServerPlayer player, Runnable vanilla) {
        Optional<Footing> footing = footings.apply(player);
        if (footing.isEmpty()) {
            vanilla.run();
            return;
        }
        jump(player, footing.get(), vanilla);
    }

    private static void jump(ServerPlayer player, Footing footing, Runnable vanilla) {
        Vec3 before = player.getDeltaMovement();
        AABB box = boxAt(player, footing.feet());
        Vec3 jumped = DeckFrame.ask(player, new DeckFrame.Stance(box, before, true, Optional.empty()), () -> {
            vanilla.run();
            return player.getDeltaMovement();
        });
        player.setDeltaMovement(HeldCrewMotion.jumped(before, jumped, player.getLookAngle(), footing.attitude()));
    }

    /**
     * The world step includes however far the deck travelled since the client saw it. Defer a held
     * player's jump until the local feet sent after this movement packet have been accepted.
     *
     * @param player the player leaving the ground
     * @param step the world step from vanilla's movement handler
     * @return whether the deck decides the jump
     */
    public static boolean takeOff(ServerPlayer player, Vec3 step) {
        return footings.apply(player).isPresent() || CrewGravityServerMoves.holds(player);
    }

    /**
     * Consecutive accepted reports in the same deck frame. Use the old footing while asking the block under
     * their feet for its jump factor. Walking off an edge and stepping onto a slab are both ordinary steps.
     *
     * @param player the player whose report passed the server's position and movement checks
     * @param before the preceding fresh report
     * @param now the report just accepted
     */
    public static void accepted(ServerPlayer player, CrewGravityPosePacket.Pose before,
            CrewGravityPosePacket.Pose now) {
        if (before.shipId() != now.shipId() || before.moves() != now.moves() || !before.grounded()
                || now.grounded() || now.feet().y() - before.feet().y() <= 1e-7 || player.getAbilities().flying) {
            return;
        }
        footings.apply(player).filter(deck -> deck.ship() == before.shipId() && deck.moves() == before.moves())
                .ifPresent(deck -> jump(player, deck, player::jumpFromGround));
    }

    static boolean rises(Vec3 step, Quaterniondc attitude) {
        return attitude.transformInverse(new Vector3d(step.x, step.y, step.z)).y > 1e-7;
    }

    private static AABB boxAt(ServerPlayer player, Vec3 feet) {
        double half = player.getBbWidth() / 2.0;
        return new AABB(feet.x - half, feet.y, feet.z - half, feet.x + half, feet.y + player.getBbHeight(),
                feet.z + half);
    }

    private static double whole(double motion, double before) {
        return motion == 0 && Math.abs(before) < ROUNDED_AWAY ? before : motion;
    }

    /** The end of vanilla's {@code Entity.move}: the block under them, and every block they are in. */
    private void touch(ServerPlayer player, Footing now) {
        Vec3 feet = now.feet();
        // No step when a lift took them there, or the way round outside the hull: a weightless tick is another mixin's,
        // so the last this one saw is then long ago.
        Vec3 before = last.filter(was -> was.ship() == now.ship() && was.moves() == now.moves()
                && player.tickCount - lastTick <= 1).map(Footing::feet)
                .filter(was -> was.closerThan(feet, CrewTravel.LONGEST_STEP)).orElse(feet);
        Vec3 step = feet.subtract(before);
        AABB box = boxAt(player, feet);
        boolean grounded = player.onGround();
        boolean alight = player.level().getBlockStatesIfLoaded(box.deflate(1.0E-6))
                .anyMatch(state -> state.getBlock() instanceof BaseFireBlock || state.is(Blocks.LAVA));
        if (alight && player.getRemainingFireTicks() < kindled && kindled <= 0) {
            player.setRemainingFireTicks(kindled);
        }
        Vec3 old = new Vec3(player.xOld, player.yOld, player.zOld);
        DeckFrame.ask(player, new DeckFrame.Stance(box, step, grounded, supporting), () -> {
            // A bush pricks whoever moves in it, by how far they came this tick.
            old(player, before);
            player.setOnGroundWithKnownMovement(grounded, step);
            supporting = player.mainSupportingBlockPos;
            if (grounded) {
                BlockPos under = player.getOnPosLegacy();
                BlockState state = player.level().getBlockState(under);
                state.getBlock().stepOn(player.level(), under, state, player);
            }
            ((EntityDeckFrameAccessor) player).voidcraft$checkInsideBlocks();
            old(player, old);
            return null;
        });
        kindled = alight ? player.getRemainingFireTicks() : UNLIT;
    }

    private static void old(ServerPlayer player, Vec3 at) {
        player.xOld = at.x;
        player.yOld = at.y;
        player.zOld = at.z;
    }
}

package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.client.mixin.EntityDeckFrameAccessor;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What the blocks a held player stands on and in do to them: honey and soul sand slow them, slime throws them back,
 * a cobweb catches them. The player is put in the ship's frame, where her blocks are, for the length of each question,
 * and vanilla's own code answers it.
 *
 * <p>Client thread only.
 */
final class CrewDeckEffects {

    /** Vanilla's own test for "caught in something". */
    private static final double CAUGHT = 1.0E-7;

    private Optional<BlockPos> supporting = Optional.empty();

    /** Forgets the block they stood on, when they board. */
    void reset() {
        supporting = Optional.empty();
    }

    /**
     * What a web, a bush or powder snow makes of this tick's movement; it is caught once, then let go.
     *
     * @param player the held player
     * @return how much of each axis is left, empty when nothing has caught them
     */
    static Optional<Vec3> caught(LocalPlayer player) {
        EntityDeckFrameAccessor frame = (EntityDeckFrameAccessor) player;
        Vec3 stuck = frame.voidcraft$stuck();
        if (stuck.lengthSqr() <= CAUGHT) {
            return Optional.empty();
        }
        frame.voidcraft$stuck(Vec3.ZERO);
        return Optional.of(stuck);
    }

    /**
     * @param player the held player
     * @param box their box, in her frame
     * @return how much of a jump the block under them leaves
     */
    float jumpFactor(LocalPlayer player, AABB box) {
        return onDeck(player, box, player.getDeltaMovement(), true,
                () -> ((EntityDeckFrameAccessor) player).voidcraft$blockJumpFactor());
    }

    /**
     * The end of vanilla's {@code Entity.move}, after a step has been taken and walls have stopped them.
     *
     * @param player the held player
     * @param box their box where the step ended, in her frame
     * @param velocity their velocity, with only what a wall stopped taken away
     * @param step the step
     * @param stoppedVertically whether a floor or a ceiling cut it short
     * @param grounded whether they stand on something
     * @return their velocity after the blocks have had their say
     */
    Vec3 afterStep(LocalPlayer player, AABB box, Vec3 velocity, Vec3 step, boolean stoppedVertically,
            boolean grounded) {
        return onDeck(player, box, velocity, grounded, () -> {
            player.setOnGroundWithKnownMovement(grounded, step);
            supporting = player.mainSupportingBlockPos;
            BlockPos under = player.getOnPosLegacy();
            BlockState state = player.level().getBlockState(under);
            if (stoppedVertically) {
                state.getBlock().updateEntityAfterFallOn(player.level(), player);
            }
            if (grounded) {
                state.getBlock().stepOn(player.level(), under, state, player);
            }
            EntityDeckFrameAccessor frame = (EntityDeckFrameAccessor) player;
            frame.voidcraft$checkInsideBlocks();
            float speed = frame.voidcraft$blockSpeedFactor();
            return player.getDeltaMovement().multiply(speed, 1.0, speed);
        });
    }

    private <T> T onDeck(LocalPlayer player, AABB box, Vec3 velocity, boolean grounded, Supplier<T> asked) {
        EntityDeckFrameAccessor frame = (EntityDeckFrameAccessor) player;
        Vec3 position = player.position();
        BlockPos block = player.blockPosition();
        AABB world = player.getBoundingBox();
        Vec3 motion = player.getDeltaMovement();
        boolean ground = player.onGround();
        Optional<BlockPos> support = player.mainSupportingBlockPos;
        Vec3 feet = new Vec3((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2);
        try {
            frame.voidcraft$position(feet);
            frame.voidcraft$blockPosition(BlockPos.containing(feet));
            frame.voidcraft$box(box);
            frame.voidcraft$feetBlock(null);
            player.setDeltaMovement(velocity);
            player.setOnGround(grounded);
            player.mainSupportingBlockPos = supporting;
            return asked.get();
        } finally {
            frame.voidcraft$position(position);
            frame.voidcraft$blockPosition(block);
            frame.voidcraft$box(world);
            frame.voidcraft$feetBlock(null);
            player.setDeltaMovement(motion);
            player.setOnGround(ground);
            player.mainSupportingBlockPos = support;
        }
    }
}

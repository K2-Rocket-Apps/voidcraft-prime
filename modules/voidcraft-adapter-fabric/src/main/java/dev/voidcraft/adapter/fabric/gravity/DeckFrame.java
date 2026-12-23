package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.adapter.fabric.gravity.mixin.EntityDeckFrameAccessor;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Puts somebody a ship's field holds in her own frame, where her blocks are, for the length of one question vanilla's
 * code answers from where an entity is, and puts them back (ADR-0079 Amendment 6). The game never sees them there:
 * the position is set without {@code setPos}, which would file them under a shipyard chunk.
 *
 * <p>On the thread that owns the entity only.
 */
public final class DeckFrame {

    /**
     * How they stand there.
     *
     * @param box their box in her frame, upright on her deck
     * @param velocity their velocity in her frame
     * @param grounded whether they stand on something
     * @param supporting the block of hers they stood on last, empty when not known
     */
    public record Stance(AABB box, Vec3 velocity, boolean grounded, Optional<BlockPos> supporting) {
    }

    private DeckFrame() {
    }

    /**
     * @param entity who is held
     * @param stance how they stand in her frame
     * @param asked the question
     * @param <T> its answer
     * @return the answer
     */
    public static <T> T ask(Entity entity, Stance stance, Supplier<T> asked) {
        EntityDeckFrameAccessor frame = (EntityDeckFrameAccessor) entity;
        Vec3 position = entity.position();
        BlockPos block = entity.blockPosition();
        AABB world = entity.getBoundingBox();
        Vec3 motion = entity.getDeltaMovement();
        boolean ground = entity.onGround();
        Optional<BlockPos> support = entity.mainSupportingBlockPos;
        AABB box = stance.box();
        Vec3 feet = new Vec3((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2);
        try {
            frame.voidcraft$position(feet);
            frame.voidcraft$blockPosition(BlockPos.containing(feet));
            frame.voidcraft$box(box);
            frame.voidcraft$feetBlock(null);
            entity.setDeltaMovement(stance.velocity());
            entity.setOnGround(stance.grounded());
            entity.mainSupportingBlockPos = stance.supporting();
            return asked.get();
        } finally {
            frame.voidcraft$position(position);
            frame.voidcraft$blockPosition(block);
            frame.voidcraft$box(world);
            frame.voidcraft$feetBlock(null);
            entity.setDeltaMovement(motion);
            entity.setOnGround(ground);
            entity.mainSupportingBlockPos = support;
        }
    }

    /**
     * Runs something that happens to an entity where they are in the world: a block of hers may hurt them while its
     * question is asked, and the sound, the blow and what they drop on dying belong there, not in her shipyard.
     *
     * @param entity who it happens to
     * @param happening what happens
     * @param <T> its outcome
     * @return the outcome
     */
    public static <T> T outside(Entity entity, Supplier<T> happening) {
        return happening.get();
    }
}

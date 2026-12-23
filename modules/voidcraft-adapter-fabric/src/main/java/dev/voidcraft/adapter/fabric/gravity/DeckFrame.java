package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.adapter.fabric.gravity.mixin.EntityDeckFrameAccessor;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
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

    /** Everything about an entity a question asked in another frame may read or change. */
    private record Pose(Vec3 position, BlockPos block, AABB box, Vec3 motion, boolean grounded,
            Optional<BlockPos> support) {

        static Pose of(Entity entity) {
            return new Pose(entity.position(), entity.blockPosition(), entity.getBoundingBox(),
                    entity.getDeltaMovement(), entity.onGround(), entity.mainSupportingBlockPos);
        }

        void take(Entity entity) {
            EntityDeckFrameAccessor frame = (EntityDeckFrameAccessor) entity;
            frame.voidcraft$position(position);
            frame.voidcraft$blockPosition(block);
            frame.voidcraft$box(box);
            frame.voidcraft$feetBlock(null);
            entity.setDeltaMovement(motion);
            entity.setOnGround(grounded);
            entity.mainSupportingBlockPos = support;
        }
    }

    /** Who is in a ship's frame on this thread now, and where they are in the world meanwhile. */
    private static final class Asked {

        private final Entity entity;
        private final Level level;
        private Pose world;
        /** Something moved them for good while the question was asked: a portal on her deck, say. */
        private boolean gone;

        private Asked(Entity entity) {
            this.entity = entity;
            level = entity.level();
            world = Pose.of(entity);
        }
    }

    /** One a thread: an integrated server and its client each ask about their own copy of the same player. */
    private static final ThreadLocal<Asked> ASKED = new ThreadLocal<>();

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
        AABB box = stance.box();
        Vec3 feet = new Vec3((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2);
        Asked before = ASKED.get();
        Asked now = new Asked(entity);
        ASKED.set(now);
        try {
            new Pose(feet, BlockPos.containing(feet), box, stance.velocity(), stance.grounded(), stance.supporting())
                    .take(entity);
            return asked.get();
        } finally {
            ASKED.set(before);
            if (!now.gone && entity.level() == now.level && entity.position().equals(feet)) {
                now.world.take(entity);
            }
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
        Asked now = ASKED.get();
        if (now == null || now.entity != entity || now.gone) {
            return happening.get();
        }
        Pose deck = Pose.of(entity);
        now.world.take(entity);
        ASKED.remove();
        try {
            return happening.get();
        } finally {
            ASKED.set(now);
            if (entity.level() == now.level && entity.position().equals(now.world.position())) {
                now.world = Pose.of(entity);
                deck.take(entity);
            } else {
                now.gone = true;
            }
        }
    }
}

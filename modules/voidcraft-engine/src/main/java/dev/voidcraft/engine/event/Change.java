package dev.voidcraft.engine.event;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;

/**
 * One thing that changed in a step. What the caller did since the last step comes first, in the order he did it. What
 * the step itself did follows in the order the kinds are listed here, and in each kind by body and then by cell, so
 * that every reader sees the same story.
 */
public sealed interface Change permits Change.Added, Change.CellPlaced, Change.CellDamaged, Change.CellLost,
        Change.GroundDamaged, Change.GroundLost, Change.Removed, Change.Split, Change.Joined, Change.Woke,
        Change.CameToRest, Change.OnGround, Change.OffGround, Change.Debris {

    /** The step it happened in. */
    long step();

    /** A body was added to the region. */
    record Added(long step, BodyId body) implements Change {
    }

    /** The caller put a block in a body between two steps. */
    record CellPlaced(long step, BodyId body, BlockCell cell, BlockTypeId block) implements Change {
    }

    /** A cell is still there but worn or pushed in. */
    record CellDamaged(long step, BodyId body, BlockCell cell, double wear, CellDepth depth) implements Change {
    }

    /**
     * A cell is gone.
     *
     * @param contact the contact that broke it, or empty when the caller took it away
     * @param answer  the rule that held in that contact and what each side brought
     */
    record CellLost(long step, BodyId body, BlockCell cell, BlockTypeId block, LossCause cause,
            Optional<ContactId> contact, Optional<ContactAnswer> answer) implements Change {
    }

    /** A cell of the ground is still there but worn or pushed in, by this body. */
    record GroundDamaged(long step, BodyId by, BlockCell cell, double wear, CellDepth depth) implements Change {
    }

    /** A cell of the ground is gone. */
    record GroundLost(long step, BodyId by, BlockCell cell, BlockTypeId block, LossCause cause,
            Optional<ContactAnswer> answer) implements Change {
    }

    /** A body was taken out of the region, by the caller or because its last block is gone. */
    record Removed(long step, BodyId body) implements Change {
    }

    /**
     * A piece came off. The biggest piece keeps the number of the body. The piece keeps the cell numbers and the pivot
     * of the body it came off.
     *
     * @param brokenBy the body that broke it off, or empty for the ground or the caller
     * @param cells    the cells of the new body
     * @param rooms    the empty cells of the rooms that go with it
     */
    record Split(long step, BodyId parent, BodyId child, Optional<BodyId> brokenBy, CellMask cells, CellMask rooms,
            WorldVector velocity, WorldVector spin) implements Change {
    }

    /** Two bodies were joined into one, for a dock or a repair. */
    record Joined(long step, BodyId kept, BodyId gone) implements Change {
    }

    /** A body woke. */
    record Woke(long step, BodyId body, WakeCause cause) implements Change {
    }

    /** A body came to rest. */
    record CameToRest(long step, BodyId body) implements Change {
    }

    /** A body now stands on this ground cell. It is told once. */
    record OnGround(long step, BodyId body, BlockCell cell) implements Change {
    }

    /** A body no longer stands on this ground cell. It is told once. */
    record OffGround(long step, BodyId body, BlockCell cell) implements Change {
    }

    /**
     * A piece came off that is too small to be a body, or one too many for its crash. Its cells are gone from the
     * region. It is told where they fly, so that the caller can show them falling.
     *
     * @param brokenBy the body that broke it off, or empty for the ground or the caller
     * @param cells    the cells the body lost with it; no {@link CellLost} is told of them
     * @param velocity the speed of the piece's own centre of mass when it came off
     */
    record Debris(long step, BodyId parent, Optional<BodyId> brokenBy, CellMask cells, WorldVector velocity,
            WorldVector spin) implements Change {
    }
}

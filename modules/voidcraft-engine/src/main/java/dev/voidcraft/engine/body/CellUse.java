package dev.voidcraft.engine.body;

import java.util.Objects;
import java.util.Optional;

/**
 * What is in one cell of a body, for a caller that wants to put a block there. A cell counts as taken when something is
 * in it by more than the quarter of a block that a touch may leave.
 *
 * @param body the body the block belongs to; empty for ground and for a free cell
 */
public record CellUse(Kind kind, Optional<BodyId> body) {

    /** What can be in a cell. */
    public enum Kind {
        /** Nothing. */
        FREE,
        /** A block of the body itself. */
        BLOCK,
        /** A block of another body. */
        OTHER_BODY,
        /** Natural ground. */
        GROUND
    }

    /** Nothing is there. */
    public static final CellUse FREE = new CellUse(Kind.FREE, Optional.empty());

    public CellUse {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(body, "body");
    }
}

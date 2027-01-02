package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * A cell that is inside something and that no motion put there: a placed block, a shut door, a ship woken inside
 * stone. It gives no push and no damage. The mark ends when the two are apart.
 *
 * @param other the body it is inside of, or empty for the ground
 * @param since the step it was marked in
 */
public record MarkedOverlap(BodyId body, BlockCell cell, Optional<BodyId> other, long since) {

    public MarkedOverlap {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(other, "other");
    }
}

package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * A follow-up blast a destroyed volatile cell proposes.
 *
 * <p>A proposal is not a hit and not a mutation. It carries no sequence, resolves nothing, and
 * changes no occupancy; the server turns it into a real {@link DamageHit} of kind
 * {@link DamageKind#SECONDARY_BLAST} in a <em>later</em> tick, under a fresh budget, with a fresh
 * sequence, and through the same authority gate as any other hit. That is what keeps the
 * secondary-explosion stage bounded: one committed plan proposes at most one follow-up per
 * destroyed volatile cell, and the follow-up may propose nothing at all.
 *
 * @param cell the ship-local cell that was destroyed
 * @param blast the material's declared follow-up radius and energy
 * @param causeRef provenance of the plan that destroyed the cell
 */
public record SecondaryProposal(BlockCell cell, SecondaryBlast blast, String causeRef) {

    public SecondaryProposal {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(blast, "blast");
        Objects.requireNonNull(causeRef, "causeRef");
        if (!blast.detonates()) {
            throw new IllegalArgumentException("an inert material does not propose a secondary blast");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
    }
}

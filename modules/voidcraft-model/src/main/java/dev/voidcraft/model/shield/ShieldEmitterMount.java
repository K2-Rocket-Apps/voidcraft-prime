package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Which face of the hull a shield emitter a player placed is on (ADR-0048 Amendment 1): the side pointing away from
 * the ship's own blocks around it.
 *
 * <p>The owner's rule: an emitter set anywhere on top of a ship helps her top shield, one set on her front helps
 * her front, and which way the block is turned does not matter. "On top" is not a position in her field box: on a
 * flat hull such as the Endeavour the box gives only the middle strip of her roof to Dorsal, and the rest to her
 * sides. It is where the hull is <em>around</em> the emitter: a roof has the ship beneath it, a bow plate has the
 * ship behind it.
 *
 * <p>So every occupied cell within {@link #RADIUS} pulls on the emitter with a weight of one over its distance cubed,
 * and the emitter faces the opposite way, onto the face whose outward axis that direction is nearest. The cube makes
 * what the emitter sits on dominate: an emitter on the edge of a one-block deck has the deck under it at one metre
 * and the deck beside it from one to four metres away, and with a square weight the sideways pull won and called it
 * Port; with the cube it is Dorsal, as a builder would say. Measured on the Endeavour's blueprint: an emitter set on
 * top of any of her 825 roof columns is Dorsal on 776 of them (the rest are her bow tip, which is Forward, and the
 * outer slopes of her sides), and thirty set beside her Dorsal emitter, each with a reactor core on top of it, are
 * all Dorsal.
 *
 * <p>Pure: the caller answers which cells are occupied, from whatever block read it has.
 */
public final class ShieldEmitterMount {

    /**
     * The emitter block's state property that says a player placed it, {@code "true"} or {@code "false"} as the Ship
     * API carries block properties (ADR-0144). A placed emitter's face is {@link #outwardFace}; one without the
     * property, or with it false (a generated hull's, an older world's), serves the face its position implies against
     * the field box.
     */
    public static final String PLACED_PROPERTY = "placed";

    /** How far around an emitter, in cells on each axis, the hull is read: a 9 x 9 x 9 cube. */
    public static final int RADIUS = 4;

    private ShieldEmitterMount() {
    }

    /**
     * The face pointing away from the hull around an emitter.
     *
     * @param emitter the emitter's ship-local cell
     * @param occupied whether a cell holds a block; asked only for cells within {@link #RADIUS}, never the emitter's
     * @return the face, or empty when nothing is around it or the pulls cancel exactly, which says nothing about
     *     where it is
     */
    public static Optional<ShieldRegion> outwardFace(BlockCell emitter, Predicate<BlockCell> occupied) {
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(occupied, "occupied");
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dy = -RADIUS; dy <= RADIUS; dy++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    if ((dx | dy | dz) == 0 || !occupied.test(emitter.offset(dx, dy, dz))) {
                        continue;
                    }
                    int squared = dx * dx + dy * dy + dz * dz;
                    double weight = 1.0 / (squared * Math.sqrt(squared));
                    x -= weight * dx;
                    y -= weight * dy;
                    z -= weight * dz;
                }
            }
        }
        ModelVector away = new ModelVector(x, y, z);
        ShieldRegion best = null;
        double bestScore = 1e-9;
        // The tie order an impact's classification uses, so an exact tie between two faces resolves the same way.
        for (ShieldRegion region : ShieldRegion.DEFAULT_TIE_ORDER) {
            double score = region.outwardAxis().dot(away);
            if (score > bestScore + 1e-12) {
                bestScore = score;
                best = region;
            }
        }
        return Optional.ofNullable(best);
    }
}

package dev.voidcraft.model.content;

import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import java.util.Optional;

/**
 * The vertical extent in which one placement generation puts block-built content (ADR-0109 D4, D7; ADR-0113).
 *
 * <p>A band belongs to a generation and never changes, because a generation's placement must be a pure function
 * of its inputs: the band is never read from the live dimension, so editing a dimension type cannot move an
 * object. What the dimension owes a band is containment, which {@link #requireContainedIn} checks at boot.
 *
 * <p><b>The margins are not mirror images.</b> An object centred at the lowest allowed height has
 * {@code edgeMargin} clear blocks below it and one centred at the highest has {@code edgeMargin - 1} above it,
 * because the top is exclusive and generation 1 shipped that way: the formula cannot change without moving every
 * generation 1 object, and generation 2 inherits it so that "the same algorithm over another band" stays true
 * (ADR-0113 D3).
 *
 * <p>Both bands are centred on y = 128 (the middle of the 384 m range slice 1 shipped), so the plane a region's
 * disc is drawn in and the height Valkyrien Skies keeps a ship's shipyard blocks at do not move between them.
 *
 * @param generation the placement generation this band belongs to
 * @param minY the lowest block {@code y}
 * @param height the band's height in blocks
 * @param edgeMarginMetres the clear metres kept between an object's surface and the band's top and bottom
 * @param maxObjectRadiusMetres the largest radius an object placed in this band may have
 */
public record SlabBand(int generation, int minY, int height, int edgeMarginMetres, long maxObjectRadiusMetres) {

    /** Generation 1's band, as slice 1 shipped it: y -64 to 319. */
    public static final SlabBand G1 = new SlabBand(ObjectGeneration.G1, -64, 384, 4, 128);

    /** Generation 2's band: y -384 to 639, the dimension of ADR-0113. */
    public static final SlabBand G2 = new SlabBand(ObjectGeneration.G2, -384, 1_024, 4, 320);

    public SlabBand {
        if (generation < 1) {
            throw new IllegalArgumentException("a band belongs to a generation of at least 1, got " + generation);
        }
        // Minecraft 1.20.1's own limits for a dimension type, verified by booting each case (ADR-0113).
        if (height < 16 || height % 16 != 0 || minY % 16 != 0 || minY < -2_032 || (long) minY + height > 2_032) {
            throw new IllegalArgumentException("y " + minY + " with height " + height
                    + " is not a dimension type Minecraft 1.20.1 accepts");
        }
        if (edgeMarginMetres < 0 || maxObjectRadiusMetres < 1
                || 2L * maxObjectRadiusMetres + 2L * edgeMarginMetres > height) {
            throw new IllegalArgumentException("a band " + height + " m tall cannot hold an object of radius "
                    + maxObjectRadiusMetres + " m with " + edgeMarginMetres + " m margins");
        }
    }

    /**
     * @param generation a generation read from a save or a command
     * @return its band, or empty for a generation this build does not implement (and for 0, a curated object's)
     */
    public static Optional<SlabBand> forGeneration(int generation) {
        return switch (generation) {
            case ObjectGeneration.G1 -> Optional.of(G1);
            case ObjectGeneration.G2 -> Optional.of(G2);
            default -> Optional.empty();
        };
    }

    /**
     * The band every implemented generation contains: what a curated object is admitted against when the world's
     * generation is one this build lacks, so nothing is placed where no generation could hold it.
     *
     * @return generation 1's band
     */
    public static SlabBand narrowest() {
        return G1;
    }

    /**
     * The band that contains every implemented generation's: the bound a record that cannot know its world checks
     * against, such as a durable object state read from a file. The world's own band is enforced where the state
     * is applied.
     *
     * @return the newest generation's band
     */
    public static SlabBand widest() {
        return G2;
    }

    /** @return one past the highest block {@code y} */
    public int maxYExclusive() {
        return minY + height;
    }

    /** @return the band's middle: the plane every region's disc is drawn in */
    public int centreY() {
        return minY + height / 2;
    }

    /**
     * @param radiusMetres an object's radius
     * @return the lowest {@code y} its centre may have, keeping its surface and margin inside the band
     */
    public long lowestCentreY(long radiusMetres) {
        return (long) minY + radiusMetres + edgeMarginMetres;
    }

    /**
     * @param radiusMetres an object's radius
     * @return the highest {@code y} its centre may have
     */
    public long highestCentreY(long radiusMetres) {
        return (long) maxYExclusive() - radiusMetres - edgeMarginMetres;
    }

    /**
     * @param minBuildHeight the dimension's lowest buildable {@code y}, as Minecraft reports it
     * @param maxBuildHeightExclusive the dimension's build limit, exclusive, as Minecraft reports it
     * @return whether every block of this band can exist in that dimension
     */
    public boolean containedIn(int minBuildHeight, int maxBuildHeightExclusive) {
        return minBuildHeight <= minY && maxBuildHeightExclusive >= maxYExclusive();
    }

    /**
     * @param minBuildHeight the dimension's lowest buildable {@code y}
     * @param maxBuildHeightExclusive the dimension's build limit, exclusive
     * @return this band, or {@link SpaceFaultCode#BAND_NOT_IN_DIMENSION} naming both ranges
     */
    public SpaceResult<SlabBand> requireContainedIn(int minBuildHeight, int maxBuildHeightExclusive) {
        if (containedIn(minBuildHeight, maxBuildHeightExclusive)) {
            return SpaceResult.of(this);
        }
        return SpaceResult.unavailable(SpaceFaultCode.BAND_NOT_IN_DIMENSION,
                describe() + " does not fit a dimension of y " + minBuildHeight + " to "
                        + (maxBuildHeightExclusive - 1));
    }

    /** @return {@code generation 2: y -384 to 639 (1024 m)}, for logs, refusals and diagnostics */
    public String describe() {
        return "generation " + generation + ": y " + minY + " to " + (maxYExclusive() - 1) + " (" + height + " m)";
    }
}

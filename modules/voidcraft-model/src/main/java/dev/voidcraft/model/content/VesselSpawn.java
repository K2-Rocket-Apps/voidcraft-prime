package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;

/**
 * What a pack or an operator file says about one vessel it wants <i>built</i>, rather than only tracked
 * (ADR-0111 D3).
 *
 * <p>A {@link VesselDeclaration} without one is slice 3's tracked reference to a ship that already exists; with one,
 * the framework builds the ship once, from a template, at a place, and then leaves it alone.
 *
 * @param template the key of the template it is built from
 * @param revision the declaration's generation, 1 to 9,999: durable state attaches to {@code (vessel key, revision)},
 *     so replacing a built vessel is raising this, never editing the rest
 * @param x the world block coordinate of the plate's centre
 * @param y its layer
 * @param z its centre z
 * @param bow where the template's {@code +Z} points in the world; horizontal
 */
public record VesselSpawn(CelestialKey template, int revision, long x, long y, long z, BlockFacing bow) {

    /** The lowest revision. */
    public static final int MIN_REVISION = 1;

    /** The highest revision. */
    public static final int MAX_REVISION = 9_999;

    public VesselSpawn {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(bow, "bow");
        if (revision < MIN_REVISION || revision > MAX_REVISION) {
            throw new IllegalArgumentException("revision is " + MIN_REVISION + " to " + MAX_REVISION + ", got "
                    + revision);
        }
        if (bow == BlockFacing.UP || bow == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a vessel's bow is horizontal, not " + bow);
        }
    }
}

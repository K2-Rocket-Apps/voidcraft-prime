package dev.voidcraft.model.space;

/**
 * A value that knows the coordinate space it is expressed in.
 *
 * <p>ADR-0006 forbids an unlabelled position, offset, or vector anywhere in the Ship API. Every
 * spatial value type implements this, so the label cannot be dropped by passing the value along.
 */
public interface SpatialValue {

    /**
     * The space this value is expressed in.
     *
     * @return the coordinate space, never null
     */
    CoordinateSpace space();
}

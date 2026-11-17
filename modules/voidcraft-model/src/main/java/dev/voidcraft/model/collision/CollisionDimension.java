package dev.voidcraft.model.collision;

import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;

/** A dimension collisions may be enabled in (Issue #660 scope 2). Any other dimension never has collisions. */
public enum CollisionDimension {
    /** The overworld. */
    OVERWORLD("overworld", new DimensionKey("minecraft", "overworld")),
    /** {@code voidcraft:space}. */
    SPACE("space", new DimensionKey("voidcraft", "space"));

    private final String key;
    private final DimensionKey dimension;

    CollisionDimension(String key, DimensionKey dimension) {
        this.key = key;
        this.dimension = dimension;
    }

    /** @return the name used in the config file */
    public String key() {
        return key;
    }

    /** @return the dimension */
    public DimensionKey dimension() {
        return dimension;
    }

    /**
     * @param dimension a dimension
     * @return the entry for it, or empty when collisions cannot be enabled there
     */
    public static Optional<CollisionDimension> of(DimensionKey dimension) {
        for (CollisionDimension candidate : values()) {
            if (candidate.dimension.equals(dimension)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}

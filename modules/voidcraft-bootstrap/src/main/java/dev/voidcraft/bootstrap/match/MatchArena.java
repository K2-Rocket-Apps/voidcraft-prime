package dev.voidcraft.bootstrap.match;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Locale;
import java.util.Objects;

/**
 * Where the runtime looks for a match's arena until #315 gives matches a fixed one: a point the existing
 * {@code ScenarioBuild} survey searches beside, exactly as it searches beside a player who starts a scenario.
 *
 * <p>Read from {@code -Dvoidcraft.match.arena=<namespace:path>,<x>,<y>,<z>}; by default the overworld at
 * x = z = 2048, away from spawn. In a dimension with no ground (voidcraft:space) the pads float at {@code y}.
 *
 * @param dimension the dimension
 * @param origin the point the survey starts from
 */
public record MatchArena(DimensionKey dimension, WorldPoint origin) {

    /** The system property that moves the arena. */
    public static final String PROPERTY = "voidcraft.match.arena";

    /** The default: the overworld, away from spawn. */
    public static final MatchArena DEFAULT = new MatchArena(new DimensionKey("minecraft", "overworld"),
            new WorldPoint(2048.5, 100.0, 2048.5));

    public MatchArena {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
    }

    /**
     * Parses {@code namespace:path,x,y,z}.
     *
     * @param text the property's value; blank for the default
     * @return the arena
     * @throws IllegalArgumentException when it is not of that form
     */
    public static MatchArena parse(String text) {
        if (text == null || text.isBlank()) {
            return DEFAULT;
        }
        String[] parts = text.trim().split(",");
        if (parts.length != 4 || !parts[0].contains(":")) {
            throw new IllegalArgumentException(PROPERTY + " is namespace:path,x,y,z, not '" + text + "'");
        }
        String[] id = parts[0].trim().toLowerCase(Locale.ROOT).split(":", 2);
        try {
            return new MatchArena(new DimensionKey(id[0], id[1]), new WorldPoint(
                    Double.parseDouble(parts[1].trim()), Double.parseDouble(parts[2].trim()),
                    Double.parseDouble(parts[3].trim())));
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException(PROPERTY + " is namespace:path,x,y,z, not '" + text + "'",
                    notANumber);
        }
    }

    @Override
    public String toString() {
        return dimension + " near x=" + (int) Math.floor(origin.x()) + " y=" + (int) Math.floor(origin.y()) + " z="
                + (int) Math.floor(origin.z());
    }
}

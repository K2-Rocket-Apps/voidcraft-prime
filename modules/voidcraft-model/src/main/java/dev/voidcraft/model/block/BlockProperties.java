package dev.voidcraft.model.block;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.BiPredicate;

/**
 * The block-state properties of one block other than its facing, as the platform names them, so a block read from a
 * ship can be written to another exactly as it stood (ADR-0144).
 *
 * <p>Opaque on purpose. The Ship API does not know what {@code half}, {@code shape} or {@code flight_style} mean and
 * must not: which properties a block declares, and what their values are, is the platform's business, exactly as
 * {@link BlockMutation.SetBlock} already says of a facing. The map is the platform's own spelling of each property and
 * value, so a platform reads a value back with its own parser and ignores a name it does not declare, the way a
 * facing a block has no property for is ignored rather than refused. Nothing in the domain branches on a name here;
 * only a transfer of a whole structure (a ship copy) carries them, and it decides which to leave behind.
 *
 * <p>Immutable, sorted by name, and equal when the properties are, whatever order they were given in. The facing
 * is not here: it has its own field on {@link BlockSection.Entry} and {@link BlockMutation.SetBlock}.
 *
 * @param values property name to value, never containing a blank name or value
 */
public record BlockProperties(Map<String, String> values) {

    /** A block with no properties beyond its facing, or one whose default state is wanted. */
    public static final BlockProperties NONE = new BlockProperties(Map.of());

    public BlockProperties {
        Objects.requireNonNull(values, "values");
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> each : values.entrySet()) {
            String name = Objects.requireNonNull(each.getKey(), "property name");
            String value = Objects.requireNonNull(each.getValue(), "property value");
            if (name.isBlank() || value.isBlank()) {
                throw new IllegalArgumentException("a block property has a name and a value: '" + name + "'='"
                        + value + "'");
            }
            sorted.put(name, value);
        }
        values = sorted.isEmpty() ? Map.of() : Collections.unmodifiableMap(sorted);
    }

    /**
     * Properties from a map.
     *
     * @param values name to value
     * @return the properties, {@link #NONE} when there are none
     */
    public static BlockProperties of(Map<String, String> values) {
        return values.isEmpty() ? NONE : new BlockProperties(values);
    }

    /** @return true when there are no properties */
    public boolean isEmpty() {
        return values.isEmpty();
    }

    /**
     * These properties less those a caller does not want carried.
     *
     * @param dropped decides, from the name and value, whether to leave a property behind
     * @return the remaining properties; this object when nothing was dropped
     */
    public BlockProperties without(BiPredicate<String, String> dropped) {
        Objects.requireNonNull(dropped, "dropped");
        Map<String, String> kept = new TreeMap<>();
        values.forEach((name, value) -> {
            if (!dropped.test(name, value)) {
                kept.put(name, value);
            }
        });
        return kept.size() == values.size() ? this : of(kept);
    }

    @Override
    public String toString() {
        return values.toString();
    }
}

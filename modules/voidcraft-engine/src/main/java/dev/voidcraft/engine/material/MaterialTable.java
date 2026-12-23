package dev.voidcraft.engine.material;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Strength, work, grip and weight of every block kind. It is the only place these numbers come from.
 *
 * <p>A table is an object with a name and a version. It is handed to each run and never kept in a static, so that two
 * tables can be used in one program at the same time. Rows are numbered from 1 in the order they were given; 0 means
 * no block.
 */
public final class MaterialTable {

    /** The named default: the row of every block that has none of its own. No Voidcraft block may ever need it. */
    public static final BlockTypeId ANY_OTHER = new BlockTypeId("voidcraft", "any_other_block");

    private final String name;
    private final int version;
    private final List<MaterialRow> rows;
    private final Map<Place, Map<BlockTypeId, Integer>> numbers = new EnumMap<>(Place.class);

    public MaterialTable(String name, int version, Collection<MaterialRow> rows) {
        this.name = Objects.requireNonNull(name, "name");
        this.version = version;
        this.rows = List.copyOf(rows);
        for (Place place : Place.values()) {
            numbers.put(place, new LinkedHashMap<>());
        }
        for (int index = 0; index < this.rows.size(); index++) {
            MaterialRow row = this.rows.get(index);
            if (numbers.get(row.place()).putIfAbsent(row.block(), index + 1) != null) {
                throw new IllegalArgumentException(label() + " has two rows for " + row.block() + " in " + row.place());
            }
        }
        if (this.rows.size() > 0xFFFF) {
            throw new IllegalArgumentException(label() + " has " + this.rows.size() + " rows, the most is 65,535");
        }
    }

    public String name() {
        return name;
    }

    public int version() {
        return version;
    }

    /** The name and version as every print and recording shows them. */
    public String label() {
        return name + " v" + version;
    }

    public List<MaterialRow> rows() {
        return rows;
    }

    public MaterialRow row(int number) {
        return rows.get(number - 1);
    }

    /** The number of a block's row, or empty when the table has none. */
    public Optional<Integer> find(BlockTypeId block, Place place) {
        return Optional.ofNullable(numbers.get(place).get(block));
    }

    /** The number of a block's row. */
    public int number(BlockTypeId block, Place place) {
        return find(block, place).orElseThrow(() -> new IllegalArgumentException(
                label() + " has no row for " + block + " in " + place));
    }

    /**
     * The number of the row that counts for a block nobody promised to list: its own row; for a block in the ground
     * without one, its row in a hull; and else the named default {@link #ANY_OTHER}.
     */
    public int numberOrDefault(BlockTypeId block, Place place) {
        return find(block, place).or(() -> find(block, Place.HULL)).orElseGet(() -> number(ANY_OTHER, place));
    }

    @Override
    public String toString() {
        return label();
    }
}

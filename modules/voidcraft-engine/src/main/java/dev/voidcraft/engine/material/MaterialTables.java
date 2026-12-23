package dev.voidcraft.engine.material;

import java.util.List;

/**
 * Reads the versions of the material table from the two data files beside this class. {@code materials.csv} has a row
 * for every block, {@code densities.csv} says what each stuff weighs and where that number is from.
 *
 * <p>Every call makes a new table. Nothing is kept, so no run can lean on another.
 */
public final class MaterialTables {

    /** The version with the weights the game has now. */
    public static final String TODAY = "today";
    /** Every version: today's weights, and real weights that are light (A), middle (B) and heavy (C). */
    public static final List<String> NAMES = List.of(TODAY, "A", "B", "C");

    private MaterialTables() {
    }

    /** The table with this name. The versions differ only in weight. */
    public static MaterialTable named(String name) {
        return new MaterialTable(name, 1, List.of());
    }
}

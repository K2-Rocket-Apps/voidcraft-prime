package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.MaterialTables;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;

/**
 * The versions of the material table the lab runs with. {@code today} has the weights the game has now; {@code A},
 * {@code B} and {@code C} are light, middle and heavy guesses at real ones. A miss with today's weights is a failure; a
 * miss with another version is only reported.
 */
public final class LabTables {

    /** The version every pass mark is meant for. */
    public static final String TODAY = MaterialTables.TODAY;

    /** Every version, today's first. */
    public static final List<String> NAMES = MaterialTables.NAMES;

    private LabTables() {
    }

    /** The table with this name. Each call makes a new one, so that no run can lean on another. */
    public static MaterialTable named(String name) {
        return MaterialTables.named(name);
    }

    /** A block from its name with a colon. */
    public static BlockTypeId block(String name) {
        int colon = name.indexOf(':');
        return new BlockTypeId(name.substring(0, colon), name.substring(colon + 1));
    }
}

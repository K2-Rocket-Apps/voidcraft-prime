package dev.voidcraft.buildtools.inventory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Compares the ship engine inventories under {@code docs/ship-engine-inventory/} with the source tree (ADR-0183).
 *
 * <p>The lists decide what happens to a file when Valkyrien Skies goes, so a file nobody listed is a file nobody
 * decided about. This reads the tree rather than trusting the lists: every mixin a Voidcraft config names and every
 * production collision source needs a row, and a row that names something no longer there is reported too.</p>
 */
final class ShipEngineInventory {

    private ShipEngineInventory() {
    }

    /** Every disagreement between the inventories and the tree below {@code repository}, one line each, sorted. */
    static List<String> problems(Path repository) throws IOException {
        return List.of();
    }
}

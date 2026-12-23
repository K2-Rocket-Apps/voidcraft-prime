package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.Leftovers;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.engine.material.Weight;
import dev.voidcraft.model.block.BlockTypeId;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The versions of the material table the lab runs with. {@code today} has the weights the game has now; {@code A},
 * {@code B} and {@code C} are light, middle and heavy guesses at real ones. A miss with today's weights is a failure; a
 * miss with another version is only reported.
 *
 * <p>The rows are stand-ins from a file beside this class, until the engine has a table of its own.
 */
public final class LabTables {

    /** The version every pass mark is meant for. */
    public static final String TODAY = "today";

    /** Every version, today's first. */
    public static final List<String> NAMES = List.of(TODAY, "A", "B", "C");

    private static final String FILE = "stand-in-materials.csv";

    private LabTables() {
    }

    /** The table with this name. Each call makes a new one, so that no run can lean on another. */
    public static MaterialTable named(String name) {
        try (InputStream file = LabTables.class.getResourceAsStream(FILE);
                BufferedReader in = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8))) {
            List<String[]> lines = in.lines().filter(line -> !line.startsWith("#")).map(line -> line.split(","))
                    .toList();
            int weight = Arrays.asList(lines.get(0)).indexOf(name);
            if (weight < 9) {
                throw new IllegalArgumentException("the lab has no table called " + name + ", only " + NAMES);
            }
            List<MaterialRow> rows = new ArrayList<>();
            for (String[] line : lines.subList(1, lines.size())) {
                rows.add(row(line, weight));
            }
            return new MaterialTable(name, 1, rows);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static MaterialRow row(String[] line, int weight) {
        return new MaterialRow(block(line[0]), Place.valueOf(line[1]), line[2].equals("yes"), 1e3 * number(line, 3),
                1e3 * number(line, 4), 1e3 * number(line, 5), 1e6 * number(line, 6), 1e6 * number(line, 7),
                number(line, 8), new Weight(number(line, weight), 1.0, 1.0, "stand-in: the weight of the whole block"),
                Leftovers.UNKNOWN);
    }

    private static double number(String[] line, int column) {
        return Double.parseDouble(line[column]);
    }

    /** A block from its name with a colon. */
    public static BlockTypeId block(String name) {
        int colon = name.indexOf(':');
        return new BlockTypeId(name.substring(0, colon), name.substring(colon + 1));
    }
}

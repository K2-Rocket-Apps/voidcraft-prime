package dev.voidcraft.engine.material;

import dev.voidcraft.model.block.BlockTypeId;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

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

    private static final int VERSION = 1;

    private MaterialTables() {
    }

    /** The table with this name. The versions differ only in weight. */
    public static MaterialTable named(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("there is no material table called " + name + ", only " + NAMES);
        }
        Map<String, String[]> densities = new HashMap<>();
        for (String[] line : read("densities.csv", 3)) {
            densities.put(line[0], line);
        }
        List<String[]> lines = read("materials.csv", -1);
        Columns columns = new Columns(lines.get(0), name, densities);
        return new MaterialTable(name, VERSION, lines.subList(1, lines.size()).stream().map(columns::row).toList());
    }

    private static List<String[]> read(String file, int limit) {
        try (InputStream in = MaterialTables.class.getResourceAsStream(file);
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<String[]> lines = new ArrayList<>();
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.startsWith("#") && !line.isBlank()) {
                    lines.add(line.split(",", limit));
                }
            }
            return lines;
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** Knows where each column stands and which of the weight columns the version uses. */
    private record Columns(List<String> names, int stuff, int solidShare, Map<String, String[]> densities) {

        Columns(String[] header, String version, Map<String, String[]> densities) {
            this(Arrays.asList(header), Arrays.asList(header).indexOf(version.equals(TODAY) ? TODAY : "stuff"),
                    Arrays.asList(header).indexOf("solid " + version), densities);
        }

        MaterialRow row(String[] line) {
            return new MaterialRow(block(text(line, "block")), Place.valueOf(text(line, "place")),
                    text(line, "touches").equals("yes"), number(line, "static Pa"), number(line, "impact Pa"),
                    number(line, "shear Pa"), number(line, "crush J"), number(line, "tear J"), number(line, "grip"),
                    weight(line), leftovers(line));
        }

        private Weight weight(String[] line) {
            String[] density = densities.get(line[stuff]);
            if (density == null) {
                throw new IllegalArgumentException("densities.csv does not know " + line[stuff] + " of " + line[0]);
            }
            boolean today = solidShare < 0;
            return new Weight(Double.parseDouble(density[1]), today ? 1.0 : number(line, "fill"),
                    today ? 1.0 : Double.parseDouble(line[solidShare]), density[0] + ": " + density[2]);
        }

        private Leftovers leftovers(String[] line) {
            return new Leftovers(kind(line, "after touch"), kind(line, "after break"), kind(line, "far look"),
                    yes(line, "floats"), yes(line, "leaves water"), maybe(line, "fluid density"),
                    maybe(line, "water drag"));
        }

        private String text(String[] line, String column) {
            return line[names.indexOf(column)];
        }

        private double number(String[] line, String column) {
            return Double.parseDouble(text(line, column));
        }

        private Optional<BlockTypeId> kind(String[] line, String column) {
            return text(line, column).isEmpty() ? Optional.empty() : Optional.of(block(text(line, column)));
        }

        private Optional<Boolean> yes(String[] line, String column) {
            return text(line, column).isEmpty() ? Optional.empty() : Optional.of(text(line, column).equals("yes"));
        }

        private OptionalDouble maybe(String[] line, String column) {
            return text(line, column).isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(number(line, column));
        }

        private static BlockTypeId block(String name) {
            int colon = name.indexOf(':');
            return new BlockTypeId(name.substring(0, colon), name.substring(colon + 1));
        }
    }
}

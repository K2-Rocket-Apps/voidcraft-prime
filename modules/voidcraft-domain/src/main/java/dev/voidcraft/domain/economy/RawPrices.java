package dev.voidcraft.domain.economy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The hand-set part of the price list: for each raw good, how many of it a normal player gathers in one hour of
 * doing just that, and how much such an hour is worth against an hour of normal mining. One line each:
 *
 * <pre>
 * minecraft:diamond 12          # twelve diamonds are one mining hour
 * #minecraft:logs 400 0.6       # an hour of chopping (400 logs) is worth 0.6 of a mining hour
 * floor 40000                   # anything else: 40,000 of it are one mining hour
 * exclude minecraft:bedrock     # never sold
 * </pre>
 *
 * A {@code #} followed by a space starts a comment; {@code #namespace:path} names an item tag.
 */
public final class RawPrices {

    private static final String STANDARD_RESOURCE = "/dev/voidcraft/domain/economy/raw-prices.txt";

    /** One hand price: {@code hourShare} of a mining hour for {@code perHour} units. */
    public record Entry(String key, double perHour, double hourShare) {

        public Entry {
            Objects.requireNonNull(key, "key");
            if (!(perHour > 0) || !(hourShare > 0) || hourShare > 10) {
                throw new IllegalArgumentException("a raw price needs a positive hourly count and share: " + key);
            }
        }

        /** @return whether the key names an item tag */
        public boolean tag() {
            return key.startsWith("#");
        }

        /** @return the price of one, in units, for an hour worth {@code hourUnits} */
        public long unitPrice(long hourUnits) {
            return Math.max(1, Math.round(hourUnits * hourShare / perHour));
        }
    }

    private final Map<String, Entry> entries;
    private final Set<String> excluded;
    private final double floorPerHour;

    private RawPrices(Map<String, Entry> entries, Set<String> excluded, double floorPerHour) {
        this.entries = Map.copyOf(entries);
        this.excluded = Set.copyOf(excluded);
        this.floorPerHour = floorPerHour;
    }

    /** @return the table shipped in the mod jar */
    public static RawPrices standard() {
        try (InputStream in = RawPrices.class.getResourceAsStream(STANDARD_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("the standard raw price table is missing: " + STANDARD_RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * @param text the table
     * @return it parsed
     * @throws IllegalArgumentException naming the first bad line
     */
    public static RawPrices parse(String text) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        Set<String> excluded = new LinkedHashSet<>();
        double floor = 0;
        int number = 0;
        for (String raw : text.split("\n", -1)) {
            number++;
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] words = line.split("\\s+");
            try {
                if (words[0].equals("floor") && words.length == 2) {
                    floor = positive(words[1]);
                } else if (words[0].equals("exclude") && words.length == 2) {
                    excluded.add(id(words[1]));
                } else if (words.length == 2 || words.length == 3) {
                    String key = words[0].startsWith("#") ? "#" + id(words[0].substring(1)) : id(words[0]);
                    double share = words.length == 3 ? positive(words[2]) : 1.0;
                    if (entries.put(key, new Entry(key, positive(words[1]), share)) != null) {
                        throw new IllegalArgumentException("priced twice");
                    }
                } else {
                    throw new IllegalArgumentException("expected '<item> <per hour> [share]'");
                }
            } catch (RuntimeException bad) {
                throw new IllegalArgumentException("raw price line " + number + " '" + raw.trim() + "': "
                        + bad.getMessage(), bad);
            }
        }
        if (!(floor > 0)) {
            throw new IllegalArgumentException("the raw price table names no floor");
        }
        return new RawPrices(entries, excluded, floor);
    }

    private static String stripComment(String line) {
        int at = line.indexOf("# ");
        if (line.trim().startsWith("#") && (line.trim().length() == 1 || line.trim().charAt(1) == ' ')) {
            return "";
        }
        return at < 0 ? line : line.substring(0, at);
    }

    private static String id(String word) {
        String id = word.toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("not a namespaced id: " + word);
        }
        return id;
    }

    private static double positive(String word) {
        double value = Double.parseDouble(word);
        if (!(value > 0) || Double.isInfinite(value)) {
            throw new IllegalArgumentException("not a positive number: " + word);
        }
        return value;
    }

    /** @return every hand entry, items and tags */
    public Map<String, Entry> entries() {
        return entries;
    }

    /** @return the items the table says are never sold */
    public Set<String> excluded() {
        return excluded;
    }

    /** @return how many of an unpriced item are one mining hour */
    public double floorPerHour() {
        return floorPerHour;
    }
}

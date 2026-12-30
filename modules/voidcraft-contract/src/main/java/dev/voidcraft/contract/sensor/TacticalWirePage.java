package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.List;
import java.util.Objects;

/** One ordered slice of a Tactical observer's normalised, versioned power map. */
public record TacticalWirePage(ContactToken token, int revision, int part, int count, List<Run> runs) {
    public static final int LIMIT = 108;
    public static final int MAX_PAGES = 256;

    public TacticalWirePage {
        Objects.requireNonNull(token);
        runs = List.copyOf(runs);
        if (revision <= 0 || revision > 0xfffff || part < 0 || part >= count || count > MAX_PAGES
                || runs.size() > LIMIT || part + 1 < count && runs.size() != LIMIT) {
            throw new IllegalArgumentException("invalid cable page");
        }
    }

    public record Run(int label, short x, short y, short z, short u, short v, short w, int distance, int length) {
        public Run {
            if (label < 1 || label > 8 || distance < -1 || distance >= 65535 || length < 1 || length > 65535
                    || (x == u ? 0 : 1) + (y == v ? 0 : 1) + (z == w ? 0 : 1) != 1) {
                throw new IllegalArgumentException("invalid cable run");
            }
        }
    }
}

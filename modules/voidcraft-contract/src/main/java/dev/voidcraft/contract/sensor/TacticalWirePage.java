package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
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

    /** Bits start at one. Losing the active target or scan cancels even an unfinished transfer. */
    public static int authorizedLabels(ScienceProjection report, ContactToken token, int revision) {
        if (report.solution().filter(s -> s.tier() == ScanTier.DEEP && s.contact().equals(token)).isEmpty()) {
            return 0;
        }
        return report.knowledge().contacts().stream()
                .filter(c -> c.token().equals(token) && c.tier() == ScanTier.DEEP
                        && c.carries(KnowledgeField.HULL_SILHOUETTE) && c.carries(KnowledgeField.SUBSYSTEM_CELLS)
                        && c.carries(KnowledgeField.SUBSYSTEM_INVENTORY))
                .flatMap(c -> c.entriesOf(KnowledgeField.POWER_TOPOLOGY).stream())
                .flatMap(field -> PowerNetworkReading.decode(field.value()).stream())
                .filter(bus -> bus.version() == revision)
                .mapToInt(bus -> 1 << bus.index()).reduce(0, (a, b) -> a | b);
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

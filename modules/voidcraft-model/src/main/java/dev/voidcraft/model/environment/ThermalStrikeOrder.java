package dev.voidcraft.model.environment;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.condition.SystemFamily;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Which components one thermal interval may strike.
 *
 * <p>Sensors go first, then computers, then life support, then everything else. A component with
 * no health left is skipped. The walk keeps at most {@code strikes} candidates of each rank, so
 * the result is bounded even when the ship has many components.
 */
public final class ThermalStrikeOrder {

    private static final int RANKS = 4;

    private ThermalStrikeOrder() {
    }

    /**
     * Rank of a type. Lower is struck first.
     *
     * @param type the component type
     * @return 0 sensors, 1 computers, 2 life support, 3 the rest
     */
    public static int rank(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        if (SystemFamily.of(type) == SystemFamily.SENSORS) {
            return 0;
        }
        if ("voidcraft".equals(type.namespace()) && type.path().startsWith("computer/")) {
            return 1;
        }
        if (SystemFamily.of(type) == SystemFamily.LIFE_SUPPORT) {
            return 2;
        }
        return 3;
    }

    /**
     * The components this interval strikes, in rank order.
     *
     * @param records the ship's live records
     * @param strikes how many to return
     * @return at most {@code strikes} intact components
     */
    public static List<ComponentRecord> choose(List<ComponentRecord> records, int strikes) {
        Objects.requireNonNull(records, "records");
        if (strikes <= 0 || records.isEmpty()) {
            return List.of();
        }
        List<List<ComponentRecord>> buckets = new ArrayList<>(RANKS);
        for (int i = 0; i < RANKS; i++) {
            buckets.add(new ArrayList<>(strikes));
        }
        for (ComponentRecord record : records) {
            if (!record.health().isIntact()) {
                continue;
            }
            List<ComponentRecord> bucket = buckets.get(rank(record.typeId()));
            if (bucket.size() < strikes) {
                bucket.add(record);
            }
        }
        List<ComponentRecord> chosen = new ArrayList<>(strikes);
        for (List<ComponentRecord> bucket : buckets) {
            for (ComponentRecord record : bucket) {
                if (chosen.size() == strikes) {
                    return List.copyOf(chosen);
                }
                chosen.add(record);
            }
        }
        return List.copyOf(chosen);
    }
}

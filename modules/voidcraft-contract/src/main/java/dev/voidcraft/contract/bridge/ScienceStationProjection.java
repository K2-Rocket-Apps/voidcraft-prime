package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.SensorMode;
import java.util.List;
import java.util.Objects;

/**
 * Science's own station display: every installed sensor array's commanded mode, no ordinary ship
 * observer receives.
 *
 * <p>Gated by role, not merely by ship relation, matching {@link EngineeringStationProjection}'s
 * own rule (ADR-0019 Decision D3): only an observer seated at a station whose permission table
 * grants {@code SENSORS} receives array detail here. {@link #omitted()} is what everyone else
 * receives.
 *
 * <p>Scan progress, discovered knowledge, and target solutions are deliberately not repeated
 * here: they already reach this same seat through the existing per-observer
 * {@code voidcraft:science} channel ({@code dev.voidcraft.contract.sensor.ScienceProjection}),
 * which every open station session receives regardless of role and which this projection does
 * not duplicate. This projection carries only the one thing that channel cannot: which array is
 * this ship's own equipment, and what mode it is set to.
 *
 * @param present whether this observer is entitled
 * @param arrays every installed sensor array's identity and commanded mode, bounded
 */
public record ScienceStationProjection(boolean present, List<SensorArrayRow> arrays) {

    /** The most array rows one projection carries. */
    public static final int MAX_ROWS = 16;

    public ScienceStationProjection {
        Objects.requireNonNull(arrays, "arrays");
        arrays = List.copyOf(arrays);
        if (arrays.size() > MAX_ROWS) {
            throw new IllegalArgumentException("array rows must not exceed " + MAX_ROWS);
        }
        if (!present && !arrays.isEmpty()) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no arrays
     */
    public static ScienceStationProjection omitted() {
        return new ScienceStationProjection(false, List.of());
    }

    /**
     * One installed sensor array's identity and commanded mode.
     *
     * @param array the array component's identity
     * @param mode the array's commanded mode
     */
    public record SensorArrayRow(ComponentKey array, SensorMode mode) {

        public SensorArrayRow {
            Objects.requireNonNull(array, "array");
            Objects.requireNonNull(mode, "mode");
        }
    }
}

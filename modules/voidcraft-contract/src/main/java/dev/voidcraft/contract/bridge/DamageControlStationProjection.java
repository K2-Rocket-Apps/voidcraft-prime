package dev.voidcraft.contract.bridge;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import java.util.List;
import java.util.Objects;

/**
 * Damage Control's own station display: every open hazard-suppression and repair task, no
 * ordinary ship observer receives.
 *
 * <p>Gated by role, not merely by ship relation, matching {@link EngineeringStationProjection}'s
 * own rule (ADR-0019 Decision D3): only an observer seated at a station whose permission table
 * grants {@code DAMAGE_CONTROL} receives task detail here. {@link #omitted()} is what everyone
 * else receives.
 *
 * <p>Reuses {@link DamageControlTaskProjection} — the same row {@code DecompressionProjector}
 * already builds for the atmosphere/decompression channel — rather than a second shape for the
 * same {@code DamageControlTask} model, per Issue #32's own hazard tasks and Issue #33's repair
 * tasks. This is a read-only status surface: Issue #32/#33's repair and hazard-suppression work
 * happens through direct physical tool interaction with the damaged block, not a station command,
 * so this projection has no corresponding {@code StationCommandKind} and none is added for it.
 *
 * @param present whether this observer is entitled
 * @param tasks every open damage-control task this ship currently has, bounded
 */
public record DamageControlStationProjection(boolean present, List<DamageControlTaskProjection> tasks) {

    /**
     * The most task rows one projection carries.
     *
     * <p>Small relative to {@link EngineeringStationProjection#MAX_ROWS}: a {@link
     * DamageControlTaskProjection} row carries several free-text fields at up to 32 characters
     * each, so it is the most expensive row the bridge readout wire carries per entry — the wire
     * codec's own worst-case test is sized against this cap, not the other way around.
     */
    public static final int MAX_TASKS = 12;

    public DamageControlStationProjection {
        Objects.requireNonNull(tasks, "tasks");
        tasks = List.copyOf(tasks);
        if (tasks.size() > MAX_TASKS) {
            throw new IllegalArgumentException("task rows must not exceed " + MAX_TASKS);
        }
        if (!present && !tasks.isEmpty()) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no tasks
     */
    public static DamageControlStationProjection omitted() {
        return new DamageControlStationProjection(false, List.of());
    }
}

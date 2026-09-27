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
 * <p>ADR-0068 widens it from "the tasks" to everything a Damage Control officer needs to see the
 * ship's damage whole: the one merged task list (fires, repair work orders, and the decompression
 * system's seal and bulkhead tasks, each counted when it does not fit), every durable breach whether
 * or not it is still venting, the doors decompression last decided about with their state now, and
 * the intact equipment that is dark only because of damage upstream.
 *
 * <p><b>Every cell here is measured from the seat's console.</b> Task, breach, door and unpowered rows
 * carry the offset of their ship-local cell from the observing seat's own console cell, in whole blocks
 * along the ship's axes (+Z bow, +X port, +Y dorsal), converted at one boundary
 * ({@code DamageControlStationProjector.offset}); a shipyard cell means nothing to a crew member. The
 * task rows share {@link DamageControlTaskProjection}'s shape with the decompression channel, whose
 * cells are ship-local: the frame belongs to the projection that carries the row.
 *
 * @param present whether this observer is entitled
 * @param tasks every open damage-control task this ship currently has, bounded
 * @param omittedTasks open tasks past {@link #MAX_TASKS}, counted and not carried
 * @param breaches durable breach cells, at most {@link #MAX_BREACHES}
 * @param breachTotal how many durable breach cells the ship carries in all
 * @param bulkheads doors decompression last decided about, at most {@link #MAX_BULKHEADS}
 * @param unpowered intact equipment not being fed, at most {@link #MAX_UNPOWERED}
 * @param unpoweredTotal how many pieces of intact equipment are unfed in all
 */
public record DamageControlStationProjection(
        boolean present,
        List<DamageControlTaskProjection> tasks,
        int omittedTasks,
        List<DamageControlBreachRow> breaches,
        int breachTotal,
        List<DamageControlBulkheadRow> bulkheads,
        List<DamageControlUnpoweredRow> unpowered,
        int unpoweredTotal) {

    /**
     * The most task rows one projection carries.
     *
     * <p>Small relative to {@link EngineeringStationProjection#MAX_ROWS}: a {@link
     * DamageControlTaskProjection} row carries several free-text fields at up to 32 characters
     * each, so it is the most expensive row the bridge readout wire carries per entry — the wire
     * codec's own worst-case test is sized against this cap, not the other way around.
     */
    public static final int MAX_TASKS = 12;

    /** The most breach rows one projection carries. */
    public static final int MAX_BREACHES = 6;

    /** The most door rows one projection carries. */
    public static final int MAX_BULKHEADS = 4;

    /** The most unpowered-equipment rows one projection carries. */
    public static final int MAX_UNPOWERED = 6;

    public DamageControlStationProjection {
        Objects.requireNonNull(tasks, "tasks");
        tasks = List.copyOf(tasks);
        breaches = List.copyOf(Objects.requireNonNull(breaches, "breaches"));
        bulkheads = List.copyOf(Objects.requireNonNull(bulkheads, "bulkheads"));
        unpowered = List.copyOf(Objects.requireNonNull(unpowered, "unpowered"));
        if (tasks.size() > MAX_TASKS) {
            throw new IllegalArgumentException("task rows must not exceed " + MAX_TASKS);
        }
        if (breaches.size() > MAX_BREACHES || bulkheads.size() > MAX_BULKHEADS
                || unpowered.size() > MAX_UNPOWERED) {
            throw new IllegalArgumentException("damage control rows exceed their wire bounds");
        }
        if (omittedTasks < 0 || breachTotal < breaches.size() || unpoweredTotal < unpowered.size()) {
            throw new IllegalArgumentException("counts must cover the rows they count");
        }
        if (!present && (!tasks.isEmpty() || omittedTasks != 0 || breachTotal != 0 || !bulkheads.isEmpty()
                || unpoweredTotal != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * Tasks only, as before ADR-0068.
     *
     * @param present whether this observer is entitled
     * @param tasks the task rows
     */
    public DamageControlStationProjection(boolean present, List<DamageControlTaskProjection> tasks) {
        this(present, tasks, 0, List.of(), 0, List.of(), List.of(), 0);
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

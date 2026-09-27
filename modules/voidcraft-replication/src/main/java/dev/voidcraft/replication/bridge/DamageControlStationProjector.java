package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.DamageControlUnpoweredRow;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.repair.DamageControlWork;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.condition.UnpoweredSystem;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds Damage Control's own station projection, scoped to an observer seated in a role
 * {@code DAMAGE_CONTROL}-permitted.
 *
 * <p>Reads the same committed {@link HazardShipView}, {@link RepairSystem} work orders and
 * {@link DecompressionShipView} the decompression channel reads, merged by the one rule both use
 * ({@link DamageControlWork}); never steps any of them. ADR-0064 adds the durable breach cells, the
 * doors decompression last decided about, and the intact equipment the ship condition found unfed.
 *
 * <p>Every free-text field is fitted to the row's wire bound here rather than refused: a cause
 * reference is provenance for the crew, not an identifier, and one over-long reference used to
 * throw from inside the projection and cost the seat its whole readout — ship condition included.
 */
public final class DamageControlStationProjector {

    /**
     * Projects one ship's Damage Control station detail for one observer: tasks only.
     *
     * @param hazards the authoritative hazard system
     * @param repairs the authoritative repair system
     * @param ship the ship
     * @param damageControlPermitted whether this observer's seated role is granted the
     *     DAMAGE_CONTROL domain
     * @return the projection, omitted when not entitled
     */
    public DamageControlStationProjection project(
            HazardSystem hazards, RepairSystem repairs, ShipKey ship, boolean damageControlPermitted) {
        return project(hazards, repairs, Optional.empty(), ShipConditionSystem.BreachCells.NONE, Optional.empty(),
                ship, damageControlPermitted);
    }

    /**
     * Projects one ship's whole Damage Control station detail for one observer.
     *
     * @param hazards the authoritative hazard system
     * @param repairs the authoritative repair system
     * @param decompression the authoritative decompression system, if wired
     * @param breaches the durable breach cells
     * @param condition the ship condition, for equipment dark because of damage upstream
     * @param ship the ship
     * @param damageControlPermitted whether this observer's role is granted DAMAGE_CONTROL
     * @return the projection, omitted when not entitled
     */
    public DamageControlStationProjection project(
            HazardSystem hazards,
            RepairSystem repairs,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            ShipKey ship,
            boolean damageControlPermitted) {
        Objects.requireNonNull(hazards, "hazards");
        Objects.requireNonNull(repairs, "repairs");
        Objects.requireNonNull(decompression, "decompression");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(ship, "ship");
        if (!damageControlPermitted) {
            return DamageControlStationProjection.omitted();
        }
        Optional<DecompressionShipView> vented = decompression.flatMap(system -> system.last(ship));
        List<DamageControlTask> merged =
                DamageControlWork.merge(vented, hazards.last(ship), repairs.damageControlTasks(ship));
        List<DamageControlTaskProjection> rows = new ArrayList<>();
        for (DamageControlTask task : merged) {
            if (rows.size() >= DamageControlStationProjection.MAX_TASKS) {
                break;
            }
            rows.add(row(task));
        }
        return new DamageControlStationProjection(
                true,
                rows,
                merged.size() - rows.size(),
                breaches(breaches, vented, ship),
                Math.max(0, breaches.count(ship)),
                bulkheads(decompression, ship),
                unpowered(condition.map(system -> system.current(ship))),
                condition.map(system -> {
                    ShipCondition now = system.current(ship);
                    return now.unpowered().size() + now.unpoweredOmitted();
                }).orElse(0));
    }

    /**
     * One task as a wire row, every text field fitted to its bound.
     *
     * @param task the task
     * @return the row
     */
    public static DamageControlTaskProjection row(DamageControlTask task) {
        return new DamageControlTaskProjection(
                task.kind().name(),
                task.cell().x(),
                task.cell().y(),
                task.cell().z(),
                Math.max(0.0, Math.min(1.0, task.severity())),
                fit(task.context().causeRef()),
                fitList(task.context().affectedSystems()),
                fitList(task.context().prerequisites()),
                fitList(task.context().equipment()),
                fit(task.context().accessibility().name()),
                fit(task.context().recommendedAction()));
    }

    /**
     * A text field fitted to {@link #TEXT_LIMIT} characters: the first part kept, never blank.
     *
     * @param value the text
     * @return the fitted text
     */
    public static String fit(String value) {
        if (value == null || value.isBlank()) {
            return "unspecified";
        }
        String trimmed = value.strip();
        return trimmed.length() <= TEXT_LIMIT ? trimmed : trimmed.substring(0, TEXT_LIMIT - 1) + "~";
    }

    /** The longest text a task row carries, as {@link DamageControlTaskProjection} requires. */
    public static final int TEXT_LIMIT = 32;

    private static List<String> fitList(List<String> values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return List.of(fit(value));
            }
        }
        return List.of();
    }

    private static List<DamageControlBreachRow> breaches(
            ShipConditionSystem.BreachCells breaches, Optional<DecompressionShipView> vented, ShipKey ship) {
        Set<BlockCell> venting = new HashSet<>();
        vented.ifPresent(view -> {
            for (DecompressionSource source : view.sources()) {
                if (source.vacuum()) {
                    venting.add(source.position().containingCell());
                }
            }
        });
        List<DamageControlBreachRow> rows = new ArrayList<>();
        for (BlockCell cell : breaches.first(ship, DamageControlStationProjection.MAX_BREACHES)) {
            rows.add(new DamageControlBreachRow(cell.x(), cell.y(), cell.z(), venting.contains(cell)));
        }
        return rows;
    }

    private static List<DamageControlBulkheadRow> bulkheads(Optional<DecompressionSystem> decompression, ShipKey ship) {
        List<BulkheadStatus> doors = decompression.map(system -> system.retainedBulkheads(ship)).orElse(List.of());
        List<DamageControlBulkheadRow> rows = new ArrayList<>();
        // Newest decisions last in the retained list; the console shows the newest.
        for (int index = doors.size() - 1; index >= 0 && rows.size() < DamageControlStationProjection.MAX_BULKHEADS;
                index--) {
            BulkheadStatus door = doors.get(index);
            rows.add(new DamageControlBulkheadRow(
                    door.cell().x(), door.cell().y(), door.cell().z(), door.open(), door.outcome()));
        }
        return rows;
    }

    private static List<DamageControlUnpoweredRow> unpowered(Optional<ShipCondition> condition) {
        List<DamageControlUnpoweredRow> rows = new ArrayList<>();
        for (UnpoweredSystem system : condition.map(ShipCondition::unpowered).orElse(List.of())) {
            if (rows.size() == DamageControlStationProjection.MAX_UNPOWERED) {
                break;
            }
            String type = system.type().toString();
            if (type.length() > DamageControlUnpoweredRow.MAX_TYPE_CHARS) {
                type = type.substring(0, DamageControlUnpoweredRow.MAX_TYPE_CHARS);
            }
            rows.add(new DamageControlUnpoweredRow(
                    type, system.cell().x(), system.cell().y(), system.cell().z(), system.reason()));
        }
        return rows;
    }
}

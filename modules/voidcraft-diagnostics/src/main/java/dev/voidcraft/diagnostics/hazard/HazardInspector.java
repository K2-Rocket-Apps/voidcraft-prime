package dev.voidcraft.diagnostics.hazard;

import dev.voidcraft.domain.hazard.HazardViewSource;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Bounded server-operator diagnostics for authoritative fire state and damage-control work. */
@CalledOn(ThreadRole.GAME)
public final class HazardInspector {

    public static final int DEFAULT_LINE_LIMIT = 128;

    private final HazardViewSource views;
    private final int lineLimit;

    public HazardInspector(HazardViewSource views) {
        this(views, DEFAULT_LINE_LIMIT);
    }

    public HazardInspector(HazardViewSource views, int lineLimit) {
        this.views = Objects.requireNonNull(views, "views");
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive");
        }
        this.lineLimit = lineLimit;
    }

    public Optional<HazardShipView> inspect(ShipKey ship) {
        return views.last(Objects.requireNonNull(ship, "ship"));
    }

    /** Reports cause, severity, cell, derived task and active-state budget exhaustion. */
    public List<String> describe(ShipKey ship) {
        HazardShipView view = inspect(ship).orElse(null);
        if (view == null) {
            return List.of("ship " + ship.value() + " has no hazard view");
        }
        List<String> lines = new ArrayList<>();
        lines.add(String.format(
                Locale.ROOT,
                "hazards state=%d fires=%d tasks=%d active-budget-exhausted=%s",
                view.stateVersion(),
                view.hazards().size(),
                view.tasks().size(),
                view.activeBudgetExhausted()));
        for (HazardState hazard : view.hazards()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "  fire cell=%s severity=%.3f cause=%s changed=%d",
                    hazard.cell(), hazard.severity(), hazard.causeRef(), hazard.changedAt().tick()));
        }
        for (DamageControlTask task : view.tasks()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "  task=%s cell=%s severity=%.3f prerequisite=%s accessible=%s",
                    task.kind(),
                    task.cell(),
                    task.severity(),
                    task.context().prerequisites(),
                    task.context().accessibility()));
        }
        return List.copyOf(lines.subList(0, Math.min(lines.size(), lineLimit)));
    }
}

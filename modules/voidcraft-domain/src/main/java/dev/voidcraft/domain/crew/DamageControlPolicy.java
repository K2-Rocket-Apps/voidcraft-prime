package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.Objects;

/**
 * The deterministic baseline Damage Control hand (ADR-0112 D6).
 *
 * <p>Physical repair work — a work order that names a tool — becomes a repair started with that tool, through the
 * same access, tool, material and hazard gate a player's repair tool goes through; whether the hand is in reach
 * and carrying the material is that gate's answer, not this policy's. Posted orders (a door, an airlock) are
 * carried out from a Damage Control console like any role's. Damage-control work with no physical remedy a crew
 * member can apply yet — clearing an obstructed bulkhead, isolating a pressure path whose door is not named — is
 * not acted on ({@link #acts}): the board parks it, and an idle actor names it {@code NO_ACTION_AVAILABLE}, rather
 * than guessing at a remedy.
 */
public final class DamageControlPolicy implements CrewRolePolicy {

    private final StationOrderPolicy orders = new StationOrderPolicy(StationRoles.DAMAGE_CONTROL);

    @Override
    public StationRole role() {
        return StationRoles.DAMAGE_CONTROL;
    }

    @Override
    public CrewPlan plan(CrewActor actor, CrewTask task, CrewView view) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(view, "view");
        if (task.work() instanceof CrewWork.StationOrder) {
            return orders.plan(actor, task, view);
        }
        CrewWork.DamageControl damage = (CrewWork.DamageControl) task.work();
        if (damage.tool().isEmpty()) {
            return CrewPlan.none(CrewReason.NO_ACTION_AVAILABLE, "no crew action for "
                    + damage.kind().name().toLowerCase(java.util.Locale.ROOT) + " yet");
        }
        if (!actor.equipment().contains(damage.tool().orElseThrow())) {
            return CrewPlan.none(CrewReason.EQUIPMENT_MISSING, "needs " + damage.tool().orElseThrow());
        }
        return CrewPlan.act(new CrewAction.StartRepair(damage.cell(), damage.tool().orElseThrow()));
    }

    @Override
    public boolean acts(CrewTask task) {
        return task.work() instanceof CrewWork.StationOrder
                || task.work() instanceof CrewWork.DamageControl damage && damage.tool().isPresent();
    }
}

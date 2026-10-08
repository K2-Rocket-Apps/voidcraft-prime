package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRole;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * The deterministic baseline policy for a console role: sit at the lowest-numbered console of the task's role and
 * submit the posted command (ADR-0112 D6).
 *
 * <p>This is the whole of what a Helm, Tactical, Engineering, Science or Captain's hand does in Issue #44: carry
 * out an order exactly as posted. Deciding <em>which</em> orders to post — flying a course, picking a target,
 * rerouting power — is a later role behaviour or enemy command (Issues #45, #46) that posts orders onto the same
 * board.
 */
public final class StationOrderPolicy implements CrewRolePolicy {

    private final StationRole role;

    /**
     * @param role the role it plans for
     */
    public StationOrderPolicy(StationRole role) {
        this.role = Objects.requireNonNull(role, "role");
    }

    @Override
    public StationRole role() {
        return role;
    }

    @Override
    public CrewPlan plan(CrewActor actor, CrewTask task, CrewView view) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(view, "view");
        if (!(task.work() instanceof CrewWork.StationOrder order)) {
            return CrewPlan.none(CrewReason.NO_ACTION_AVAILABLE, role.id() + " has no action for "
                    + task.work().describe());
        }
        return consoleFor(task, view)
                .<CrewPlan>map(station -> CrewPlan.act(new CrewAction.IssueCommand(
                        station.id(), order.kind(), order.target(), order.payload())))
                .orElseGet(() -> CrewPlan.none(CrewReason.NO_STATION, "no " + task.role().id() + " console aboard"));
    }

    @Override
    public boolean acts(CrewTask task) {
        return task.work() instanceof CrewWork.StationOrder;
    }

    /**
     * The console a task's command is given from: the lowest-numbered one of its role on its ship.
     *
     * @param task the task
     * @param view what the actor may know
     * @return the console, empty when the ship has none of that role
     */
    static Optional<StationDescriptor> consoleFor(CrewTask task, CrewView view) {
        return view.stations().stream()
                .filter(station -> station.role().equals(task.role()) && station.ship().equals(task.ship()))
                .min(Comparator.comparingLong(station -> station.id().value()));
    }
}

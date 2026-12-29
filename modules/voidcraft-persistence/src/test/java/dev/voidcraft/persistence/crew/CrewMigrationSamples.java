package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** The semantic contents of the frozen crew fixtures, without calling a persistence writer. */
final class CrewMigrationSamples {

    private static final ShipKey SHIP = new ShipKey(731L);

    private CrewMigrationSamples() {
    }

    /** V3 centre, indexed subsystem and an unrelated following task with its original fields. */
    static CrewShipSnapshot versionThreeTargets() {
        List<CrewTask> tasks = new ArrayList<>();
        for (int id = 1; id <= 2; id++) {
            OptionalInt index = id == 1 ? OptionalInt.empty() : OptionalInt.of(37);
            CrewWork work = new CrewWork.StationOrder(StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                    new CommandPayload.TargetSelectionPayload(47L + id, index));
            tasks.add(CrewTask.posted(new CrewTaskId(id), SHIP, StationRoles.TACTICAL, work,
                    CrewPriority.of(532, 814).dueBy(813L), Optional.of(new BlockCell(3, 7, 2)),
                    CrewReachability.REACHABLE, "target:" + id, 92L, 20L));
        }
        tasks.add(snapshot().tasks().get(16));
        return new CrewShipSnapshot(SHIP, 19L, 45L, List.of(), tasks);
    }

    /** V2's seven independent flags, followed by non-Helm tasks with non-default tails. */
    static CrewShipSnapshot versionTwoSnapshot() {
        CrewShipSnapshot base = snapshot();
        List<CrewTask> tasks = new ArrayList<>();
        for (int mask = 0; mask < 128; mask++) {
            CrewTask task = base.tasks().get(mask & 15);
            CrewWork.StationOrder order = (CrewWork.StationOrder) task.work();
            HelmIntent old = ((CommandPayload.HelmIntentPayload) order.payload()).intent();
            AssistFlags flags = new AssistFlags((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0,
                    (mask & 8) != 0, (mask & 16) != 0, (mask & 32) != 0, (mask & 64) != 0);
            HelmIntent intent = new HelmIntent(old.translation(), old.rotation(), old.headingTarget(),
                    old.velocityTarget(), old.throttle(), flags, old.emergencyStop());
            CrewWork work = new CrewWork.StationOrder(order.kind(), order.target(),
                    new CommandPayload.HelmIntentPayload(intent));
            tasks.add(copy(task, mask + 1L, work));
        }
        for (int i = 16; i < base.tasks().size(); i++) {
            tasks.add(copy(base.tasks().get(i), 129L + i - 16, base.tasks().get(i).work()));
        }
        return new CrewShipSnapshot(base.ship(), base.revision(), base.savedTick(), base.actors(), tasks);
    }

    private static CrewTask copy(CrewTask task, long id, CrewWork work) {
        return new CrewTask(new CrewTaskId(id), task.ship(), task.role(), work, task.priority(), task.location(),
                task.reachability(), "v2:" + id, task.sourceVersion(), task.state(), task.assignee(), task.attempts(),
                task.notBeforeTick(), task.createdTick(), task.openSinceTick(), task.revision(), task.lastOutcome(),
                task.endReason());
    }

    static CrewShipSnapshot snapshot() {
        CrewActor actor = new CrewActor(new ActorKey(4_700_000_000_000_000_123L), SHIP,
                Set.of(StationRoles.HELM, StationRoles.TACTICAL),
                Set.of(new RepairToolId("voidcraft", "conduit_splicer")), CrewActorState.DISCONNECTED, 27L, 19L);
        List<CrewTask> tasks = new ArrayList<>();
        for (int mask = 0; mask < 16; mask++) {
            AssistFlags flags = new AssistFlags((mask & 1) != 0, (mask & 2) != 0,
                    (mask & 4) != 0, (mask & 8) != 0);
            HelmIntent intent = new HelmIntent(new ModelVector(0.25, -0.5, 0.75),
                    new ModelVector(-0.125, 0.375, -0.625),
                    (mask & 1) == 0 ? Optional.empty() : Optional.of(new WorldVector(0.0, 0.0, 1.0)),
                    (mask & 2) == 0 ? Optional.empty() : Optional.of(new WorldVector(3.0, -4.0, 5.0)),
                    0.625, flags, (mask & 4) != 0);
            CrewWork work = new CrewWork.StationOrder(StationCommandKinds.HELM_SET_INTENT,
                    CommandTarget.NONE, new CommandPayload.HelmIntentPayload(intent));
            tasks.add(new CrewTask(new CrewTaskId(mask + 1L), SHIP, StationRoles.HELM, work,
                    CrewPriority.of(600 + mask, 700 - mask).dueBy(900L + mask),
                    Optional.of(new BlockCell(mask, 2, -3)), CrewReachability.UNKNOWN, "helm:" + mask,
                    200L + mask, CrewTaskState.WAITING_RETRY, Optional.empty(), mask + 1, 400L + mask,
                    100L + mask, 300L + mask, 2L + mask,
                    Optional.of(CrewOutcome.refused("RATE_LIMITED", true, 350L + mask)), Optional.empty()));
        }
        List<StationCommandKind> kinds = List.of(StationCommandKinds.TRACTOR_SET_MODE,
                StationCommandKinds.TRACTOR_SET_STRENGTH, StationCommandKinds.TRACTOR_SET_LENGTH);
        List<CommandPayload> payloads = List.of(
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.BORESIGHT),
                new CommandPayload.TractorStrengthPayload(250, false),
                new CommandPayload.TractorLengthPayload(100, false));
        for (int index = 0; index < kinds.size(); index++) {
            StationCommandKind kind = kinds.get(index);
            tasks.add(CrewTask.posted(new CrewTaskId(17L + index), SHIP, StationRoles.TACTICAL,
                    new CrewWork.StationOrder(kind, new CommandTarget.OnComponent(new ComponentKey(80L + index)),
                            payloads.get(index)),
                    CrewPriority.of(500, 500), Optional.empty(), CrewReachability.REACHABLE,
                    "tractor:" + index, 99L + index, 20L));
        }
        return new CrewShipSnapshot(SHIP, 37L, 500L, List.of(actor), tasks);
    }
}

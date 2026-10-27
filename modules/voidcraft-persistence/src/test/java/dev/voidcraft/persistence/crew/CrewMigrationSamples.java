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
import java.util.Set;

/** The semantic contents of the frozen pre-fighter v1 fixture, without calling a persistence writer. */
final class CrewMigrationSamples {

    private static final ShipKey SHIP = new ShipKey(731L);

    private CrewMigrationSamples() {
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

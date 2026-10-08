package dev.voidcraft.persistence.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0112 D10: crew rosters and task boards on disk, across a restart. */
class CrewPersistenceTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("files are written atomically, read back sorted, and deleted when a ship's crew state is empty")
    void fileStore() throws IOException {
        FileCrewStore store = new FileCrewStore(directory, new CrewCodec());
        assertEquals(List.of(), new FileCrewStore(directory.resolve("absent"), new CrewCodec()).loadAll());
        CrewShipSnapshot sample = CrewSamples.sample();
        store.save(sample);
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(List.of("ship-31.dat"), files.map(file -> file.getFileName().toString()).toList(),
                    "no temporary file is left behind");
        }
        List<CrewStore.StoredShip> loaded = store.loadAll();
        assertEquals(1, loaded.size());
        assertEquals(sample, loaded.get(0).snapshot().orElseThrow());

        store.save(new CrewShipSnapshot(sample.ship(), sample.revision() + 1, 13L, List.of(), List.of()));
        assertEquals(List.of(), store.loadAll(), "an empty crew leaves no file");
    }

    @Test
    @DisplayName("an unreadable file is reported and set aside intact, where the ship's next save cannot overwrite it")
    void unreadableFileIsSetAside() throws IOException {
        Path corrupt = directory.resolve("ship-77.dat");
        Files.write(corrupt, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13});
        List<String> reported = new ArrayList<>();
        CrewPersister persister = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(0, persister.loadAll((file, failure) -> reported.add(file)));
        assertEquals(List.of("ship-77.dat.unreadable"), reported);
        assertFalse(Files.exists(corrupt));
        assertEquals(13L, Files.size(directory.resolve("ship-77.dat.unreadable")));

        Files.write(corrupt, new byte[] {9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
        reported.clear();
        new CrewPersister(new FileCrewStore(directory, new CrewCodec())).loadAll((file, failure) -> reported.add(file));
        assertEquals(List.of("ship-77.dat.unreadable-2"), reported, "an earlier one is not overwritten either");
        assertEquals(13L, Files.size(directory.resolve("ship-77.dat.unreadable")));
    }

    @Test
    @DisplayName("an unreadable identities file is set aside intact, where the next save cannot overwrite it")
    void unreadableIdentitiesAreSetAside() throws IOException {
        Path corrupt = directory.resolve("identities.dat");
        byte[] garbage = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        Files.write(corrupt, garbage);
        List<String> reported = new ArrayList<>();
        CrewPersister persister = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(0, persister.loadAll((file, failure) -> reported.add(file)));
        assertEquals(List.of("identities.dat.unreadable"), reported);
        assertFalse(Files.exists(corrupt));
        assertEquals(13L, Files.size(directory.resolve("identities.dat.unreadable")));

        CrewSystem crew = CrewSamples.crew(new CrewSamples.Port());
        persister.saveDirty(crew, new TickStamp(1L));
        assertTrue(Files.exists(corrupt), "a later save writes a new identities file");
        assertEquals(13L, Files.size(directory.resolve("identities.dat.unreadable")),
                "the unreadable marks are not overwritten");
        assertFalse(Arrays.equals(garbage, Files.readAllBytes(corrupt)));

        Files.write(corrupt, new byte[] {9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
        reported.clear();
        new CrewPersister(new FileCrewStore(directory, new CrewCodec())).loadAll((file, failure) -> reported.add(file));
        assertEquals(List.of("identities.dat.unreadable-2"), reported, "an earlier one is not overwritten either");
        assertEquals(13L, Files.size(directory.resolve("identities.dat.unreadable")));
    }

    @Test
    @DisplayName("a dismissed actor's identity and an ended task's are not minted again after a restart")
    void identitiesOutliveTheirOwners() {
        CrewSamples.Port port = new CrewSamples.Port();
        CrewSystem before = CrewSamples.crew(port);
        TickStamp start = new TickStamp(5L);
        before.shipActive(CrewSamples.SHIP, start);
        before.enlist(CrewSamples.SHIP, Set.of(StationRoles.HELM), Set.of(), start).orElseThrow();
        CrewActor gone = before.enlist(CrewSamples.SHIP, Set.of(StationRoles.HELM), Set.of(), start).orElseThrow();
        before.dismiss(gone.actor(), start);
        before.post(CrewSamples.SHIP, new CrewTaskReport("order:x", StationRoles.HELM,
                new CrewWork.StationOrder(
                        StationCommandKinds.HELM_SET_THROTTLE,
                        CommandTarget.NONE,
                        new CommandPayload.HelmThrottlePayload(100, false)),
                CrewPriority.of(500, 500), Optional.empty(),
                CrewReachability.REACHABLE, 1L), start);
        CrewTaskId ended = before.tasksOf(CrewSamples.SHIP).get(0).id();
        before.cancel(ended, start);
        new CrewPersister(new FileCrewStore(directory, new CrewCodec())).saveDirty(before, start);

        CrewSystem after = CrewSamples.crew(new CrewSamples.Port());
        CrewPersister loading = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        loading.loadAll((file, failure) -> {
            throw new AssertionError(file, failure);
        });
        loading.reservePending(after);
        TickStamp boot = new TickStamp(1L);
        after.shipActive(new ShipKey(99L), boot);
        CrewActor newcomer = after.enlist(new ShipKey(99L), Set.of(StationRoles.HELM),
                Set.of(), boot).orElseThrow();
        assertTrue(newcomer.actor().value() > gone.actor().value(),
                "the dismissed " + gone.actor() + " is not handed to " + newcomer.actor());
        assertTrue(after.identities().nextTaskId() > ended.value(), "nor is " + ended + " minted again");
    }

    @Test
    @DisplayName("a clean shutdown writes every ship, so a restart rebases by the time the server was down")
    void shutdownRefreshesTheSavedTick() {
        CrewSystem crew = CrewSamples.populated(new CrewSamples.Port());
        CrewPersister persister = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        persister.saveDirty(crew, new TickStamp(12L));
        assertEquals(0, persister.saveDirty(crew, new TickStamp(40_000L)), "nothing changed since tick 12");
        persister.saveAll(crew, new TickStamp(40_000L));
        CrewShipSnapshot stored = new FileCrewStore(directory, new CrewCodec()).loadAll().get(0).snapshot()
                .orElseThrow();
        assertEquals(40_000L, stored.savedTick());
        assertEquals(2L, stored.revision(), "the second write of this ship's state");
    }

    @Test
    @DisplayName("a ship whose stored crew is not installed yet is never saved over; what was posted first is merged")
    void pendingShipIsNotOverwritten() {
        CrewSystem before = CrewSamples.populated(new CrewSamples.Port());
        new CrewPersister(new FileCrewStore(directory, new CrewCodec())).saveDirty(before, new TickStamp(12L));
        int stored = before.actorsOf(CrewSamples.SHIP).size();

        CrewSystem after = CrewSamples.crew(new CrewSamples.Port());
        CrewPersister loading = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        loading.loadAll((file, failure) -> {
            throw new AssertionError(file, failure);
        });
        loading.reservePending(after);
        TickStamp boot = new TickStamp(1L);
        after.enlist(CrewSamples.SHIP, Set.of(StationRoles.SCIENCE), Set.of(), boot).orElseThrow();
        loading.saveDirty(after, boot);
        assertEquals(stored, new FileCrewStore(directory, new CrewCodec()).loadAll().get(0).snapshot().orElseThrow()
                .actors().size(), "the stored crew is still on disk");

        loading.installPending(after, List.of(new ShipHandle(CrewSamples.SHIP, ShipEpoch.INITIAL)), boot);
        loading.saveDirty(after, new TickStamp(2L));
        assertEquals(stored + 1, new FileCrewStore(directory, new CrewCodec()).loadAll().get(0).snapshot()
                .orElseThrow().actors().size(), "and the newcomer joins them once she loads");
    }

    @Test
    @DisplayName("a restart restores each ship's crew when she is active again, reserves every identity first, and"
            + " forgets a retired ship's file")
    void restart() {
        CrewSamples.Port port = new CrewSamples.Port();
        CrewSystem before = CrewSamples.populated(port);
        CrewPersister saving = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(2, saving.saveDirty(before, new TickStamp(12L)), "her file and the identity marks");
        assertEquals(0, saving.saveDirty(before, new TickStamp(13L)), "nothing changed: nothing is written");
        List<CrewActor> crewBefore = before.actorsOf(CrewSamples.SHIP);
        List<CrewTask> workBefore = before.tasksOf(CrewSamples.SHIP);

        CrewSamples.Port restartedPort = new CrewSamples.Port();
        CrewSystem after = CrewSamples.crew(restartedPort);
        CrewPersister loading = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(1, loading.loadAll((file, failure) -> {
            throw new AssertionError(file, failure);
        }));
        loading.reservePending(after);
        assertEquals(1, loading.pendingShips());

        TickStamp boot = new TickStamp(2L);
        after.shipActive(CrewSamples.SHIP, boot);
        CrewActor newcomer = after.enlist(CrewSamples.SHIP, Set.of(StationRoles.SCIENCE), Set.of(), boot)
                .orElseThrow();
        assertTrue(crewBefore.stream().noneMatch(actor -> actor.actor().equals(newcomer.actor())),
                "an identity minted before the install never collides with a stored one");
        after.dismiss(newcomer.actor(), boot);

        assertEquals(0, loading.installPending(after, List.of(), boot), "not active: not installed");
        assertEquals(1, loading.installPending(after,
                List.of(new ShipHandle(CrewSamples.SHIP, ShipEpoch.INITIAL)), boot));
        assertEquals(0, loading.pendingShips());

        assertEquals(crewBefore.stream().map(CrewActor::actor).toList(),
                after.actorsOf(CrewSamples.SHIP).stream().map(CrewActor::actor).toList());
        List<CrewTask> workAfter = after.tasksOf(CrewSamples.SHIP);
        assertEquals(workBefore.stream().map(CrewTask::id).toList(), workAfter.stream().map(CrewTask::id).toList());
        assertTrue(workAfter.stream().noneMatch(task -> task.state().held()),
                "nothing is held across a restart: the seat it was held through is gone");
        assertTrue(workAfter.stream().anyMatch(task -> task.state() == CrewTaskState.WAITING_RETRY),
                "a retry still waits out its backoff");

        after.tick(new TickStamp(3L));
        assertFalse(restartedPort.dispatched.isEmpty(), "and the restored crew take up the restored work: "
                + after.journal(CrewSamples.SHIP) + " " + after.tasksOf(CrewSamples.SHIP));

        after.shipRetired(CrewSamples.SHIP, new TickStamp(4L));
        loading.saveDirty(after, new TickStamp(4L));
        assertEquals(List.of(), new FileCrewStore(directory, new CrewCodec()).loadAll(),
                "a retired ship's crew file is deleted");
    }
}

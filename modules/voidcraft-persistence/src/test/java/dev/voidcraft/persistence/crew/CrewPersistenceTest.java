package dev.voidcraft.persistence.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
    @DisplayName("an unreadable file is reported and left exactly where it was")
    void unreadableFileStays() throws IOException {
        Path corrupt = directory.resolve("ship-77.dat");
        Files.write(corrupt, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13});
        List<String> reported = new ArrayList<>();
        CrewPersister persister = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(0, persister.loadAll((file, failure) -> reported.add(file)));
        assertEquals(List.of("ship-77.dat"), reported);
        assertTrue(Files.exists(corrupt));
        assertEquals(13L, Files.size(corrupt));
    }

    @Test
    @DisplayName("a restart restores each ship's crew when she is active again, reserves every identity first, and"
            + " forgets a retired ship's file")
    void restart() {
        CrewSamples.Port port = new CrewSamples.Port();
        CrewSystem before = CrewSamples.populated(port);
        CrewPersister saving = new CrewPersister(new FileCrewStore(directory, new CrewCodec()));
        assertEquals(1, saving.saveDirty(before, new TickStamp(12L)));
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

package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationCapture;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerGraph;
import dev.voidcraft.domain.power.PowerGraphCapture;
import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PowerCheckpointPayloadTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final Id ID = new Id(new UUID(39, 2), 1);
    private static final PowerCheckpointCodec CODEC = new PowerCheckpointCodec();

    @Test
    void graphPagesAreEncodedOnTheExistingWriterAndRetainedAfterTheWrite(@TempDir Path directory) throws Exception {
        var store = new TrackingPowerStore(directory);
        var persister = PowerPersister.offThread(store, 20);
        var graph = graph(SHIP, 300);
        var cursor = graph.captureForPersist();
        var pages = new ArrayList<PowerGraphCapture.Page>();
        while (!cursor.exhausted()) { pages.add(cursor.next(128)); }
        var captured = new PowerCheckpointCodec.Graph(
                SHIP, cursor.version(), cursor.nodeMint(), cursor.edgeMint(), pages);
        pages.clear();
        try {
            persister.fenceForTransfer(ID, SHIP).toCompletableFuture().get(2, TimeUnit.SECONDS);
            var checkpoint = persister.retainTransferCheckpoint(ID, captured, 7, CODEC)
                    .toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertEquals("power", checkpoint.participant());
            assertEquals(7, checkpoint.generation());
            assertEquals("power/39", checkpoint.provenance());
            assertEquals(PowerGraphPersistState.of(graph), CODEC.graph(checkpoint, SHIP));
            assertEquals(CODEC.graph(checkpoint, SHIP), store.load(SHIP).orElseThrow());
            assertFalse(Thread.currentThread() == store.writtenOn, "the existing serialized writer owns the save");
            assertThrows(IllegalStateException.class,
                    () -> persister.retainTransferCheckpoint(ID, captured, 7, CODEC));
        } finally {
            persister.awaitWriter();
            persister.releaseTransferFence(ID, SHIP);
            persister.flush(emptySystem());
        }
    }

    @Test
    void graphRecoveryKeepsOriginalPayloadAndGreaterStoredAndLiveMints(@TempDir Path directory) throws Exception {
        var store = new FilePowerStore(directory, new PowerCodec());
        var original = graph(SHIP, 2);
        original.restoreMintCounters(10, 20);
        var retained = CODEC.graph(PowerGraphPersistState.of(original), 3);
        var current = graph(SHIP, 1);
        current.restoreMintCounters(300, 40);
        store.save(PowerGraphPersistState.of(current));
        var persister = PowerPersister.offThread(store, 20);
        try {
            persister.fenceForTransfer(ID, SHIP).toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertEquals(retained, persister.restoreTransferCheckpoint(ID, SHIP, retained, 200, 500, CODEC)
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
            var restored = store.load(SHIP).orElseThrow();
            assertEquals(original.snapshot(), restored.snapshot());
            assertEquals(300, restored.nodeMint());
            assertEquals(500, restored.edgeMint());
            assertEquals(10, CODEC.graph(retained, SHIP).nodeMint(), "retained provenance is not rewritten");
        } finally {
            persister.awaitWriter();
            persister.releaseTransferFence(ID, SHIP);
            persister.flush(emptySystem());
        }
    }

    @Test
    void allocationRetainsOwnedEnergyAndRanksWithoutReadingLiveMaps(@TempDir Path directory) {
        var jobs = new ArrayDeque<Runnable>();
        var store = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        var persister = new PowerAllocationPersister(store, jobs::add);
        var pages = new ArrayList<PowerAllocationCapture.Page>();
        pages.add(new PowerAllocationCapture.Page(Map.of(new PowerNodeId(3), 712),
                Map.of(new PowerNodeId(4), PowerPriority.CRITICAL)));
        var captured = new PowerCheckpointCodec.Allocation(SHIP, pages);
        persister.fenceForTransfer(ID, SHIP);
        jobs.remove().run();
        var future = persister.retainTransferCheckpoint(ID, captured, 3, CODEC).toCompletableFuture();
        pages.clear();
        assertFalse(future.isDone());
        assertTrue(store.load(SHIP).isEmpty());
        jobs.remove().run();
        var checkpoint = future.join();
        assertEquals("power-alloc", checkpoint.participant());
        assertEquals("power-alloc/39", checkpoint.provenance());
        assertEquals(712, CODEC.allocation(checkpoint, SHIP).storedEnergy().get(new PowerNodeId(3)));
        assertEquals(CODEC.allocation(checkpoint, SHIP), store.load(SHIP).orElseThrow());
        persister.releaseTransferFence(ID, SHIP);
        persister.fenceForTransfer(ID, SHIP);
        jobs.remove().run();
        var recovered = persister.restoreTransferCheckpoint(ID, SHIP, checkpoint, CODEC).toCompletableFuture();
        jobs.remove().run();
        assertEquals(checkpoint, recovered.join());
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void recoveryRejectsForeignPayloadEvenWhenItsOuterLabelMatches(@TempDir Path directory) {
        var store = new FilePowerStore(directory, new PowerCodec());
        var persister = new PowerPersister(store);
        var foreign = CODEC.graph(PowerGraphPersistState.of(graph(new ShipKey(40), 2)), 3);
        var forged = new Checkpoint("power", 3, "power/39", foreign.payload());
        persister.fenceForTransfer(ID, SHIP);
        assertThrows(CompletionException.class,
                () -> persister.restoreTransferCheckpoint(ID, SHIP, forged, 1, 1, CODEC).toCompletableFuture().join());
        assertTrue(store.load(SHIP).isEmpty());
        assertThrows(IllegalStateException.class,
                () -> persister.restoreTransferCheckpoint(ID, SHIP, forged, 1, 1, CODEC));
    }

    @Test
    void recoveryDoesNotReplaceUnreadablePowerFile(@TempDir Path directory) throws Exception {
        Files.createDirectories(directory);
        Path file = directory.resolve("ship-39.dat");
        Files.write(file, new byte[] {1, 2, 3});
        var persister = new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        var retained = CODEC.graph(PowerGraphPersistState.of(graph(SHIP, 2)), 3);
        persister.fenceForTransfer(ID, SHIP);
        assertThrows(CompletionException.class,
                () -> persister.restoreTransferCheckpoint(ID, SHIP, retained, 1, 1, CODEC)
                        .toCompletableFuture().join());
        assertTrue(Arrays.equals(new byte[] {1, 2, 3}, Files.readAllBytes(file)));
    }

    @Test
    void recoveryBoundsExistingFileCountsBeforeAllocatingOrOverwriting(@TempDir Path directory) throws Exception {
        var retained = CODEC.graph(PowerGraphPersistState.of(graph(SHIP, 2)), 3);
        byte[] body = Arrays.copyOfRange(retained.payload().copy(), 12, retained.payload().size());
        // This count cannot describe the tiny file, even with a valid checksum. No array should be allocated for it.
        ByteBuffer.wrap(body).putInt(40, Integer.MAX_VALUE);
        byte[] invalid = PowerCodec.frame(1, body);
        Path file = directory.resolve("ship-39.dat");
        Files.write(file, invalid);
        var persister = new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        persister.fenceForTransfer(ID, SHIP);
        var failure = assertThrows(CompletionException.class,
                () -> persister.restoreTransferCheckpoint(ID, SHIP, retained, 1, 1, CODEC)
                        .toCompletableFuture().join());
        assertTrue(failure.getCause() instanceof IllegalArgumentException,
                "malformed lengths must be refused before allocation, got " + failure.getCause());
        assertTrue(Arrays.equals(invalid, Files.readAllBytes(file)));
    }

    @Test
    void fileReadersBoundSizeAndRefuseDuplicatedAllocationEntries(@TempDir Path directory) throws Exception {
        var graphStore = new FilePowerStore(directory, new PowerCodec());
        var allocationStore = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        assertTrue(graphStore.loadForTransfer(SHIP).isEmpty());
        assertTrue(allocationStore.loadForTransfer(SHIP).isEmpty());
        Path file = directory.resolve("ship-39.dat");
        Files.write(file, new byte[(1 << 20) + 1]);
        assertThrows(IllegalArgumentException.class, () -> graphStore.loadForTransfer(SHIP));
        assertThrows(IllegalArgumentException.class, () -> allocationStore.loadForTransfer(SHIP));
        assertEquals((1 << 20) + 1, Files.size(file));
        byte[] duplicate = ByteBuffer.allocate(48).putInt(0x56435041).putInt(1).putLong(SHIP.value())
                .putInt(2).putLong(1).putInt(20).putLong(1).putInt(30).putInt(0).array();
        byte[] bytes = PowerCodec.frame(1, duplicate);
        Files.write(file, bytes);
        assertThrows(IllegalArgumentException.class, () -> allocationStore.loadForTransfer(SHIP));
        assertTrue(Arrays.equals(bytes, Files.readAllBytes(file)));
    }

    @Test
    void allocationPayloadRejectsForeignProvenanceAndDuplicateCapturedValues() {
        var retained = CODEC.allocation(new PowerAllocationPersistState(SHIP,
                Map.of(new PowerNodeId(1), 9), Map.of()), 3);
        assertThrows(IllegalArgumentException.class, () -> CODEC.allocation(retained, new ShipKey(40)));
        var page = new PowerAllocationCapture.Page(Map.of(new PowerNodeId(1), 9), Map.of());
        assertThrows(IllegalArgumentException.class,
                () -> new PowerCheckpointCodec.Allocation(SHIP, List.of(page, page)).flatten());
    }

    @Test
    void hostileGraphCountsTrailingBytesAndRewoundMintsCannotBecomeRecoveryEvidence() {
        var retained = CODEC.graph(PowerGraphPersistState.of(graph(SHIP, 2)), 3);
        byte[] body = Arrays.copyOfRange(retained.payload().copy(), 12, retained.payload().size());
        ByteBuffer.wrap(body).putInt(40, Integer.MAX_VALUE);
        var oversized = new Checkpoint("power", 3, "power/39", new Bytes(PowerCodec.frame(1, body)));
        assertThrows(IllegalArgumentException.class, () -> CODEC.graph(oversized, SHIP));
        byte[] original = Arrays.copyOfRange(retained.payload().copy(), 12, retained.payload().size());
        var trailing = new Checkpoint("power", 3, "power/39",
                new Bytes(PowerCodec.frame(1, Arrays.copyOf(original, original.length + 1))));
        assertThrows(IllegalArgumentException.class, () -> CODEC.graph(trailing, SHIP));
        ByteBuffer.wrap(original).putLong(24, 1);
        var rewound = new Checkpoint("power", 3, "power/39", new Bytes(PowerCodec.frame(1, original)));
        assertThrows(IllegalArgumentException.class, () -> CODEC.graph(rewound, SHIP));
    }

    private static PowerGraph graph(ShipKey ship, int count) {
        var graph = new PowerGraph(ship);
        for (int n = 1; n <= count; n++) {
            graph.apply(new PowerGraphMutation.AddNode(new PowerNode(new PowerNodeId(n), ship,
                    new BlockCell(n, 0, 0), PowerNodeRole.CONDUIT, 0, false)));
        }
        return graph;
    }

    private static PowerNetworkSystem emptySystem() {
        return new PowerNetworkSystem(new ComponentRegistry(new ComponentTypeCatalog()),
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
    }

    private static final class TrackingPowerStore implements PowerStore {
        private final FilePowerStore delegate;
        volatile Thread writtenOn;
        TrackingPowerStore(Path directory) { delegate = new FilePowerStore(directory, new PowerCodec()); }
        @Override public Optional<PowerGraphPersistState> load(ShipKey ship) { return delegate.load(ship); }
        @Override public Optional<PowerGraphPersistState> loadForTransfer(ShipKey ship) {
            return delegate.loadForTransfer(ship);
        }
        @Override public void save(PowerGraphPersistState state) {
            writtenOn = Thread.currentThread(); delegate.save(state);
        }
        @Override public void delete(ShipKey ship) { delegate.delete(ship); }
        @Override public List<PowerGraphPersistState> loadAll() { return delegate.loadAll(); }
    }
}

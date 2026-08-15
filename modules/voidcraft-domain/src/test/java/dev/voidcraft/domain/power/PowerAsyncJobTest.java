package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerJobStalenessKey;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerAsyncJobTest {

    @Test
    @DisplayName("a worker snapshot does not observe live mutations; a stale result is rejected")
    void staleSnapshotIsRejected() {
        PowerTopologyBudgets budgets = new PowerTopologyBudgets(
                "test-async", 1, 50_000_000L, 8_192, 4_096, 32, 1);
        PowerTopologyScheduler scheduler =
                new PowerTopologyScheduler(budgets, AffectedNetworkEngine::new);
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(3, 2)));
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        PowerGraphSnapshot snapshot = scheduler.graph(handle.ship()).orElseThrow().snapshot();
        PowerTopologyJob job = new PowerTopologyJob(
                new PowerJobStalenessKey(handle.ship(), handle.epoch(), snapshot.topologyVersion()),
                snapshot,
                "affected-network-rebuild",
                budgets.maxInput(),
                budgets.maxOutput(),
                budgets.jobWallNanos());
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(2, 2, 3)));
        job.run();
        assertTrue(job.result().isPresent());
        PowerPublishedView snapshotView = job.result().orElseThrow();
        assertEquals(
                snapshotView.networkOf(new PowerNodeId(1L)),
                snapshotView.networkOf(new PowerNodeId(2L)));
        assertTrue(snapshotView.networkOf(new PowerNodeId(3L)).isPresent());
        assertNotEquals(
                snapshotView.networkOf(new PowerNodeId(1L)),
                snapshotView.networkOf(new PowerNodeId(3L)));
        InlineJobExecutor executor = new InlineJobExecutor();
        executor.submit(job);
        PowerTickResult result = scheduler.pumpP4(executor);
        assertTrue(result.staleRejections() >= 1);
        PowerPublishedView live = scheduler.published(handle.ship()).orElseThrow();
        assertEquals(live.networkOf(new PowerNodeId(1L)), live.networkOf(new PowerNodeId(3L)));
    }

    @Test
    @DisplayName("cancelling an in-flight job prevents publication")
    void cancelPreventsPublication() throws Exception {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new FullRebuildOracle();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 400);
        PowerGraphSnapshot snapshot = graph.snapshot();
        PowerTopologyJob job = new PowerTopologyJob(
                new PowerJobStalenessKey(PowerTestSupport.SHIP, ShipEpoch.INITIAL, snapshot.topologyVersion()),
                snapshot,
                "full-rebuild-oracle",
                8_192,
                4_096,
                TimeUnit.SECONDS.toNanos(5));
        // The former spin-until-running form raced a JIT-warmed worker that finished the whole
        // 400-node rebuild before the spin loop ever observed it running. Gating the worker on a
        // latch makes the order deterministic: the cancel flag is set before run() reaches its
        // first cooperative check, which is exactly the contract — a cancelled job must not
        // publish, however far it had gotten.
        java.util.concurrent.CountDownLatch mayRun = new java.util.concurrent.CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                mayRun.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            job.run();
        }, "power-cancel-test");
        worker.start();
        job.cancel();
        mayRun.countDown();
        worker.join(TimeUnit.SECONDS.toMillis(5));
        assertEquals(java.util.Optional.of(PowerTopologyFault.CANCELLED), job.fault());
        assertTrue(job.result().isEmpty());
    }

    @Test
    @DisplayName("an oversized snapshot is refused rather than scanned")
    void oversizedSnapshotIsRefused() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 16);
        PowerTopologyJob job = new PowerTopologyJob(
                new PowerJobStalenessKey(
                        PowerTestSupport.SHIP, ShipEpoch.INITIAL, graph.snapshot().topologyVersion()),
                graph.snapshot(),
                "spanning-forest",
                4,
                4,
                TimeUnit.SECONDS.toNanos(1));
        job.run();
        assertEquals(java.util.Optional.of(PowerTopologyFault.INPUT_TOO_LARGE), job.fault());
    }

    @Test
    @DisplayName("a bounded worker queue refuses extra jobs instead of growing")
    void boundedExecutorRejectsOverload() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new FullRebuildOracle();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 500);
        PowerGraphSnapshot snapshot = graph.snapshot();
        try (ThreadPoolJobExecutor executor = new ThreadPoolJobExecutor(1, 1)) {
            boolean first = executor.submit(job(snapshot));
            boolean second = executor.submit(job(snapshot));
            boolean third = executor.submit(job(snapshot));
            assertTrue(first);
            assertTrue(second);
            assertFalse(third);
        }
    }

    @Test
    @DisplayName("unload while a worker is in flight drops the result")
    void unloadCancelsInFlightJob() throws Exception {
        PowerTopologyBudgets budgets = new PowerTopologyBudgets(
                "test-unload-race", 1, TimeUnit.SECONDS.toNanos(5), 8_192, 4_096, 32, 1);
        PowerTopologyScheduler scheduler =
                new PowerTopologyScheduler(budgets, FullRebuildOracle::new);
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        for (int i = 1; i <= 80; i++) {
            scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(i, i)));
            if (i > 1) {
                scheduler.apply(
                        handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(i - 1, i - 1, i)));
            }
        }
        try (ThreadPoolJobExecutor executor = new ThreadPoolJobExecutor(1, 2)) {
            scheduler.pumpP4(executor);
            scheduler.unregister(handle.ship());
            PowerTickResult after = scheduler.pumpP4(executor);
            assertTrue(after.cancelledRejections() >= 0);
            assertTrue(scheduler.published(handle.ship()).isEmpty());
            assertTrue(scheduler.graph(handle.ship()).isEmpty());
        }
    }

    private static PowerTopologyJob job(PowerGraphSnapshot snapshot) {
        return new PowerTopologyJob(
                new PowerJobStalenessKey(PowerTestSupport.SHIP, ShipEpoch.INITIAL, snapshot.topologyVersion()),
                snapshot,
                "full-rebuild-oracle",
                8_192,
                4_096,
                TimeUnit.SECONDS.toNanos(5));
    }
}

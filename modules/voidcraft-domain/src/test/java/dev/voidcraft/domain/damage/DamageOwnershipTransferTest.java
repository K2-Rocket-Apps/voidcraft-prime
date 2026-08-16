package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The split / merge / ownership-migration prototype.
 *
 * <p>Valkyrien Skies 2.4.11 emits no identity-level split, so the supported outcome for an
 * observation Voidcraft made on its own is a safe deferral. The one case that does migrate is the
 * one where the caller already holds the successor, and it goes onto Issue #10's queue rather
 * than onto anything this issue invented.
 */
class DamageOwnershipTransferTest {

    private static final ShipKey SUCCESSOR = new ShipKey(4242L);

    @Test
    @DisplayName("a severed hull with no successor evidence migrates nothing")
    void severedWithoutEvidenceDefers() {
        Recorder sink = new Recorder();
        DamageCommit committed = cutThreeBlockBar();
        assertEquals(PartitionVerdict.DISCONNECTED, committed.plan().partition());
        assertTrue(DamageOwnershipTransfer
                .migrate(committed, Optional.empty(), sink).isEmpty());
        assertEquals(List.of(), sink.calls);
    }

    @Test
    @DisplayName("an inconclusive observation migrates nothing even with successor evidence")
    void inconclusiveDefersEvenWithEvidence() {
        Recorder sink = new Recorder();
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 600; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, new WorldPoint(300.5, 0.5, 0.5), 1))
                .orElseThrow();
        DamageCommit committed = fx.commands()
                .commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        assertEquals(PartitionVerdict.INCONCLUSIVE, committed.plan().partition());
        assertTrue(DamageOwnershipTransfer
                .migrate(committed, Optional.of(SUCCESSOR), sink).isEmpty());
        assertEquals(List.of(), sink.calls);
    }

    @Test
    @DisplayName("a severed hull with a successor the caller holds queues one bounded migration")
    void severedWithEvidenceMigrates() {
        Recorder sink = new Recorder();
        DamageCommit committed = cutThreeBlockBar();
        BlockRegion region = DamageOwnershipTransfer
                .migrate(committed, Optional.of(SUCCESSOR), sink).orElseThrow();
        assertEquals(BlockRegion.of(new BlockCell(1, 0, 0)), region);
        assertEquals(1, sink.calls.size());
        Recorder.Call call = sink.calls.get(0);
        assertEquals(committed.plan().ship().ship(), call.source());
        assertEquals(SUCCESSOR, call.target());
        assertEquals(region, call.region());
        assertEquals(committed.tick(), call.tick());
    }

    @Test
    @DisplayName("a full migration queue is a deferral, not a lost job")
    void fullQueueDefers() {
        DamageCommit committed = cutThreeBlockBar();
        assertTrue(DamageOwnershipTransfer.migrate(
                committed, Optional.of(SUCCESSOR),
                (source, target, region, tick) -> false).isEmpty());
    }

    @Test
    @DisplayName("a successor equal to the source is not a split and is refused before the queue")
    void selfSuccessorIsNotASplit() {
        Recorder sink = new Recorder();
        DamageCommit committed = cutThreeBlockBar();
        assertTrue(DamageOwnershipTransfer.migrate(
                committed, Optional.of(committed.plan().ship().ship()), sink).isEmpty());
        assertEquals(List.of(), sink.calls);
    }

    @Test
    @DisplayName("a merge — two pieces rejoined — reports CONNECTED and migrates nothing")
    void mergeMigratesNothing() {
        Recorder sink = new Recorder();
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 3; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        for (int x = 4; x < 7; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        // The bridging cell is destroyed into slag, so the two halves stay joined.
        fx.hull().put(new BlockCell(3, 0, 0), DamageFixture.SLAGGING);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, new WorldPoint(3.5, 0.5, 0.5), 1)).orElseThrow();
        DamageCommit committed = fx.commands()
                .commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        assertEquals(PartitionVerdict.CONNECTED, committed.plan().partition());
        assertTrue(DamageOwnershipTransfer
                .migrate(committed, Optional.of(SUCCESSOR), sink).isEmpty());
        assertEquals(List.of(), sink.calls);
    }

    private static DamageCommit cutThreeBlockBar() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 3; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, new WorldPoint(1.5, 0.5, 0.5), 1)).orElseThrow();
        return fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
    }

    private static final class Recorder implements OwnershipMigrationSink {
        private final List<Call> calls = new ArrayList<>();

        @Override
        public boolean enqueue(ShipKey source, ShipKey target, BlockRegion region, TickStamp tick) {
            calls.add(new Call(source, target, region, tick));
            return true;
        }

        private record Call(ShipKey source, ShipKey target, BlockRegion region, TickStamp tick) {
        }
    }
}

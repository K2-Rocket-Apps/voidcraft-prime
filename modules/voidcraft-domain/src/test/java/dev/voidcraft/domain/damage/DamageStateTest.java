package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DamageStateTest {

    @Test
    void perShipAndServerCapsApplyBeforeAnyUnboundedQueueGrowth() {
        DamageState state = new DamageState(new DamageRuntimeConfig(2, 3, 2, 4, 8, 1, 8));
        ShipHandle first = handle(1L);
        ShipHandle second = handle(2L);
        enqueue(state, first, 1L).orElseThrow();
        enqueue(state, first, 2L).orElseThrow();
        assertEquals(DamageFaultCode.RATE_LIMITED,
                enqueue(state, first, 3L).fault().orElseThrow().code());
        enqueue(state, second, 1L).orElseThrow();
        assertEquals(DamageFaultCode.RATE_LIMITED,
                enqueue(state, second, 2L).fault().orElseThrow().code());
        assertEquals(3, state.queuedTotal());
    }

    @Test
    void retryTelemetrySaturatesButTransientWorkIsNeverDiscarded() {
        DamageState state = new DamageState(new DamageRuntimeConfig(2, 4, 2, 3, 8, 1, 8));
        ShipHandle ship = handle(1L);
        long id = enqueue(state, ship, 1L).orElseThrow().id();
        for (int i = 0; i < 20; i++) {
            assertEquals(Math.min(i + 1, 3), state.markAttempt(ship.ship(), id).attempts());
        }
        assertEquals(1, state.queuedCount(ship.ship()));
        long saturatedGeneration = state.snapshotDirty().get(0).generation();
        state.markAttempt(ship.ship(), id);
        assertEquals(saturatedGeneration, state.snapshotDirty().get(0).generation(),
                "a saturated telemetry counter must not create endless persistence churn");
    }

    @Test
    void rejectedInstallLeavesServerQueueAccountingUntouched() {
        DamageState source = new DamageState(new DamageRuntimeConfig(4, 4, 2, 3, 8, 1, 8));
        ShipHandle ship = handle(1L);
        enqueue(source, ship, 1L).orElseThrow();
        enqueue(source, ship, 2L).orElseThrow();

        DamageState target = new DamageState(new DamageRuntimeConfig(1, 1, 1, 3, 8, 1, 8));
        assertThrows(IllegalArgumentException.class,
                () -> target.install(source.snapshotDirty().get(0)));

        assertEquals(0, target.queuedTotal());
        assertTrue(target.dirtyShips().isEmpty());
        enqueue(target, handle(2L), 1L).orElseThrow();
        assertEquals(1, target.queuedTotal(),
                "a failed startup install must not consume future queue capacity");
    }

    @Test
    void partialIntegrityRollsBackExactlyAndReplacementResetsAtCommitOnly() {
        DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        ShipKey ship = new ShipKey(9L);
        BlockCell cell = new BlockCell(1, 2, 3);
        BlockTypeId stone = new BlockTypeId("minecraft", "stone");
        BlockIntegrityChange change = new BlockIntegrityChange(cell, stone, 5, 5, 3);

        List<DamageState.IntegrityUndo> undo = state.applyIntegrity(ship, List.of(change));
        assertEquals(3, state.remainingIntegrity(ship, cell, stone, 5));
        state.rollbackIntegrity(ship, undo);
        assertEquals(5, state.remainingIntegrity(ship, cell, stone, 5));
        state.applyIntegrity(ship, List.of(change));
        assertEquals(7, state.remainingIntegrity(
                ship, cell, new BlockTypeId("minecraft", "deepslate"), 7));
        assertEquals(stone, state.snapshotDirty().get(0).integrity().get(0).type(),
                "a P7 read must not mutate durable state");
        BlockTypeId deepslate = new BlockTypeId("minecraft", "deepslate");
        state.applyIntegrity(
                ship, List.of(new BlockIntegrityChange(cell, deepslate, 7, 7, 6)));
        assertEquals(deepslate, state.snapshotDirty().get(0).integrity().get(0).type());
    }

    @Test
    void integrityAdmissionCapRejectsAtomicallyButCreditsSamePlanRemoval() {
        DamageState state = new DamageState(
                new DamageRuntimeConfig(2, 2, 2, 3, 8, 1, 1));
        ShipKey ship = new ShipKey(10L);
        BlockTypeId stone = new BlockTypeId("minecraft", "stone");
        BlockCell first = new BlockCell(0, 0, 0);
        BlockCell second = new BlockCell(1, 0, 0);
        state.applyIntegrity(
                ship, List.of(new BlockIntegrityChange(first, stone, 5, 5, 4)));

        BlockIntegrityChange overflow = new BlockIntegrityChange(second, stone, 5, 5, 4);
        assertTrue(!state.canApplyIntegrity(ship, List.of(overflow)));
        assertThrows(IllegalStateException.class,
                () -> state.applyIntegrity(ship, List.of(overflow)));
        assertEquals(4, state.remainingIntegrity(ship, first, stone, 5));
        assertEquals(5, state.remainingIntegrity(ship, second, stone, 5));

        List<BlockIntegrityChange> replace = List.of(
                new BlockIntegrityChange(first, stone, 5, 4, 0),
                new BlockIntegrityChange(second, stone, 5, 5, 4));
        assertTrue(state.canApplyIntegrity(ship, replace));
        state.applyIntegrity(ship, replace);
        assertEquals(second, state.snapshotDirty().get(0).integrity().get(0).cell());
    }

    @Test
    void pipelineReportsStateCapacityBeforeAdmittingANonDurablePartialHit() {
        DamageState state = new DamageState(
                new DamageRuntimeConfig(2, 2, 2, 3, 8, 1, 1));
        ShipHandle handle = handle(11L);
        BlockCell retained = new BlockCell(-1, 0, 0);
        BlockCell target = new BlockCell(0, 0, 0);
        state.applyIntegrity(handle.ship(), List.of(new BlockIntegrityChange(
                retained, DamageFixture.THICK, 8, 8, 7)));
        DamageHull hull = new DamageHull(handle);
        hull.put(target, DamageFixture.THICK);
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(
                hull,
                DamageFixture.catalog(),
                config,
                dev.voidcraft.model.damage.ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config),
                Optional.empty(),
                state);
        pipeline.bindFrame(handle, 1L, DamageFixture.identityFrame());
        pipeline.beginTick(new TickStamp(1L));

        var refused = pipeline.resolve(DamageOrigin.SERVER, DamageFixture.ray(
                handle, 1L, new WorldPoint(0.5, 0.5, 0.5), 14));

        assertEquals(DamageFaultCode.STATE_CAPACITY,
                refused.fault().orElseThrow().code());
        assertEquals(DamageFixture.THICK, hull.typeAt(target));
        assertEquals(1, state.snapshotDirty().get(0).integrity().size());
    }

    @Test
    void aMintedSequenceSurvivesARestartThatResetEveryAttackersOwnCounter() {
        // Issue #31's live restart run: one ship hit at sequence 500, saved, and restarted. Every
        // attacker's own command counter starts again at 1 in the new process, which is below the
        // durable watermark; a producer sequence would be refused and the hit silently lost.
        DamageState before = new DamageState(DamageRuntimeConfig.defaults());
        ShipHandle ship = handle(1L);
        enqueue(before, ship, 500L).orElseThrow();
        DamageState restarted = new DamageState(DamageRuntimeConfig.defaults());
        restarted.install(before.snapshotDirty().get(0));

        assertEquals(DamageFaultCode.STALE_SEQUENCE,
                enqueue(restarted, ship, 1L).fault().orElseThrow().code(),
                "the durable replay guard still refuses what it refused before");
        long minted = restarted.mintRequestSequence(ship.ship());
        assertTrue(minted > 500L, "a minted sequence clears the restored watermark, got " + minted);
        enqueue(restarted, ship, minted).orElseThrow();
        assertEquals(DamageFaultCode.STALE_SEQUENCE,
                enqueue(restarted, ship, minted).fault().orElseThrow().code(),
                "and a request already accepted is still refused when submitted again");
    }

    @Test
    void twoProducersMintingInOneTickNeverCollide() {
        DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        ShipHandle ship = handle(1L);
        long first = state.mintRequestSequence(ship.ship());
        long second = state.mintRequestSequence(ship.ship());
        assertTrue(second > first);
        // Accepted out of order: the later-minted request lands first, and the earlier one is a
        // replay by the watermark's rule. That is the guard working, and why a producer mints at the
        // moment it builds the request rather than holding a sequence across ticks.
        enqueue(state, ship, second).orElseThrow();
        assertEquals(DamageFaultCode.STALE_SEQUENCE,
                enqueue(state, ship, first).fault().orElseThrow().code());
        assertTrue(state.mintRequestSequence(ship.ship()) > second);
        assertEquals(1L, state.mintRequestSequence(handle(2L).ship()),
                "each target ship has its own sequence space");
    }

    private static dev.voidcraft.model.damage.DamageResult<
            dev.voidcraft.model.damage.QueuedDamage> enqueue(
            DamageState state, ShipHandle ship, long sequence) {
        return state.enqueue(
                new DamageRequest(
                        ship,
                        1L,
                        new WorldPoint(0.5, 0.5, 0.5),
                        new WorldPoint(0.5, 2.5, 0.5),
                        Optional.empty(),
                        1,
                        10,
                        DamageKind.RAY,
                        DamageIngress.PRIMARY,
                        0,
                        1,
                        "queue:" + sequence,
                        sequence),
                new ModelPoint(0.5, 0.5, 0.5),
                new ModelPoint(0.5, 2.5, 0.5),
                Optional.empty(),
                new TickStamp(1L));
    }

    private static ShipHandle handle(long key) {
        return new ShipHandle(new ShipKey(key), ShipEpoch.INITIAL);
    }
}

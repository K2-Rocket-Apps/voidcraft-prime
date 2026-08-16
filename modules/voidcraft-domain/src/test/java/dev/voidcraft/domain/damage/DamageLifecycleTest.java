package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;

import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageLifecycleTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);

    @Test
    @DisplayName("unload refuses resolve before any further hull mutation")
    void unload() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        fx.hull().setLoaded(false);
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4));
        assertEquals(DamageFaultCode.SHIP_NOT_LOADED, result.fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a non-resident cell defers the whole interaction and consumes no sequence")
    void chunkBoundary() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.THIN);
        fx.hull().markNonResident(new BlockCell(1, 0, 0));
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 8));
        assertEquals(DamageFaultCode.REGION_NOT_RESIDENT, result.fault().orElseThrow().code());
        assertEquals(2, fx.hull().occupiedCount());
        // The deferral did not burn the sequence: once the chunk loads, the same hit resolves.
        fx.hull().markResident(new BlockCell(1, 0, 0));
        DamagePlan retried = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 8))
                .orElseThrow();
        assertEquals(2, retried.mutations().size());
    }

    @Test
    @DisplayName("a non-resident neighbour of a cut makes the observation inconclusive, not a fault")
    void inconclusiveAroundAnUnloadedNeighbour() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x <= 5; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        fx.hull().put(new BlockCell(3, 1, 0), DamageFixture.THIN);
        fx.hull().markNonResident(new BlockCell(3, 2, 0));
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, new WorldPoint(1.5, 0.5, 0.5), 1)).orElseThrow();
        assertEquals(PartitionVerdict.INCONCLUSIVE, plan.partition());
        // The mutation itself sampled only resident cells, so the interaction still resolves.
        assertEquals(1, plan.mutations().size());
    }

    @Test
    @DisplayName("a resolved but uncommitted plan leaves occupancy unchanged")
    void saveInterruption() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        assertEquals(1, plan.mutations().size());
        assertEquals(1, fx.hull().occupiedCount());
        // A tick that ends without P8 discards the staged view rather than leaking it forward.
        fx.pipeline().beginTick(new TickStamp(2L));
        assertEquals(1, fx.hull().occupiedCount());
        assertTrue(fx.hull().sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
    }

    @Test
    @DisplayName("a commit that throws after the hull writes rolls back whole, not part-way")
    void commitRollsBackOnThrow() {
        // The realistic trigger: another subsystem already journalled a later tick for this ship,
        // so the damage entry's append throws. That happens after applyPlan has already emptied
        // three cells and zeroed three components, which is exactly the partial state P8 forbids.
        BoundedCausalJournal journal =
                new BoundedCausalJournal(CausalJournalLimits.patrol());
        DamageFixture.Fixture fx = DamageFixture.withJournal(journal);
        for (int x = 0; x < 3; x++) {
            BlockCell cell = new BlockCell(x, 0, 0);
            fx.hull().put(cell, DamageFixture.THIN);
            fx.hull().placeOccupant(
                    new DamageOccupant(new ComponentKey(x + 1L), cell, new ComponentHealth(2, 2)));
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 3))
                .orElseThrow();
        assertEquals(3, plan.mutations().size());
        assertEquals(3, plan.componentStrikes().size());
        journal.append(new BoundedCausalJournal.Draft(
                fx.handle().ship(),
                new TickStamp(9L),
                CausalKind.STRUCTURE_OBSERVED,
                "someone-else",
                InvalidationTopic.COMPONENT_INDEX,
                Optional.empty(),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Structure(StructureChangeKind.BLOCKS_ADDED),
                java.util.Set.of(CausalConsumer.DIAGNOSTIC),
                CausalSeverity.INFO));

        assertThrows(IllegalArgumentException.class, () ->
                fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)));
        // Whole or not at all: every block and every component health the commit had already
        // written is back, and nothing was published.
        assertEquals(3, fx.hull().occupiedCount());
        for (int x = 0; x < 3; x++) {
            assertEquals(2, fx.hull().healthOf(new ComponentKey(x + 1L)).orElseThrow().current());
        }
        assertTrue(fx.pipeline().lastCommit().isEmpty());
    }

    @Test
    @DisplayName("a duplicate sequence is stale and does not spend the rate budget")
    void duplicateEvent() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        for (int replay = 0; replay < 40; replay++) {
            DamageResult<DamagePlan> result = fx.commands().resolve(
                    DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4));
            assertEquals(DamageFaultCode.STALE_SEQUENCE, result.fault().orElseThrow().code());
        }
        // Forty replays did not exhaust the eight-per-tick rate: a fresh sequence still resolves.
        assertEquals(0, fx.pipeline().admission().metrics().rateLimited());
        assertTrue(fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 2L, CENTRE, 4)).isAvailable());
    }

    @Test
    @DisplayName("protection denial mutates nothing and consumes the sequence")
    void protectionRefusal() {
        DamageFixture.Fixture fx = DamageFixture.withProtection(ProtectionPolicy.denyAll("SALVAGE"));
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4));
        assertEquals(DamageFaultCode.PROTECTED, result.fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
        // Replaying the refused hit cannot bypass the hook: the sequence is already spent.
        DamageResult<DamagePlan> replay = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4));
        assertEquals(DamageFaultCode.STALE_SEQUENCE, replay.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a hit aimed at another ship is CROSS_OWNER, in resolve and in commit")
    void crossOwner() {
        DamageFixture.Fixture attacker = DamageFixture.tierS();
        ShipHandle other = new ShipHandle(new ShipKey(99L), ShipEpoch.INITIAL);
        assertEquals(DamageFaultCode.CROSS_OWNER, attacker.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(other, 1L, CENTRE, 4)).fault().orElseThrow().code());

        // The two-hull case: a plan legitimately resolved against ship B may not be committed
        // through ship A's pipeline, however well formed it is.
        DamageFixture.Fixture victim = DamageFixture.of(
                other, DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                Optional.empty());
        victim.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = victim.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(other, 1L, CENTRE, 4)).orElseThrow();
        attacker.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        assertEquals(DamageFaultCode.CROSS_OWNER, attacker.commands()
                .commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).fault().orElseThrow().code());
        assertEquals(1, attacker.hull().occupiedCount());
        assertEquals(1, victim.hull().occupiedCount());
    }

    @Test
    @DisplayName("a stale epoch is refused in resolve and in commit")
    void epochSuperseded() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        ShipHandle stale = new ShipHandle(fx.handle().ship(), fx.handle().epoch().next());
        assertEquals(DamageFaultCode.EPOCH_SUPERSEDED, fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(stale, 1L, CENTRE, 4)).fault().orElseThrow().code());

        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        DamagePlan supersededPlan = new DamagePlan(
                DamagePlan.SCHEMA_VERSION, stale, plan.hitId(), plan.sequence(), plan.kind(),
                plan.causeRef(), plan.mutations(), plan.componentStrikes(), plan.energy(),
                plan.split(), plan.dirtyCells(), plan.secondaryProposals(), plan.truncated());
        assertEquals(DamageFaultCode.EPOCH_SUPERSEDED, fx.commands()
                .commit(DamageOrigin.SERVER, supersededPlan, new TickStamp(1L))
                .fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a plan cannot be committed twice, nor after its admission window closed")
    void commitOnceInOneWindow() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        fx.hull().put(new BlockCell(5, 0, 0), DamageFixture.THIN);
        DamagePlan first = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        fx.commands().commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        assertEquals(DamageFaultCode.STALE_SEQUENCE, fx.commands()
                .commit(DamageOrigin.SERVER, first, new TickStamp(1L)).fault().orElseThrow().code());

        DamagePlan second = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 2L, new WorldPoint(5.5, 0.5, 0.5), 4)).orElseThrow();
        fx.pipeline().beginTick(new TickStamp(2L));
        assertEquals(DamageFaultCode.BUDGET_DEFERRED, fx.commands()
                .commit(DamageOrigin.SERVER, second, new TickStamp(2L)).fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a forged plan reusing an admitted hit id cannot commit on that admission")
    void forgedPlanOnAnAdmittedId() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 20; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan admitted = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 1)).orElseThrow();
        assertEquals(1, admitted.mutationUnits());
        List<BlockMutation> forgedMutations = new java.util.ArrayList<>();
        for (int x = 0; x < 20; x++) {
            forgedMutations.add(new BlockMutation.RemoveBlock(new BlockCell(x, 0, 0)));
        }
        DamagePlan forged = new DamagePlan(
                DamagePlan.SCHEMA_VERSION, admitted.ship(), admitted.hitId(), admitted.sequence(),
                admitted.kind(), admitted.causeRef(), forgedMutations, List.of(),
                new EnergyAccount(1, 0, 0, 1, 0, 1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 256),
                List.of(new BlockCell(0, 0, 0)), List.of(), false);
        assertEquals(DamageFaultCode.BUDGET_DEFERRED, fx.commands()
                .commit(DamageOrigin.SERVER, forged, new TickStamp(1L)).fault().orElseThrow().code());
        assertEquals(20, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("an unbound or scaled frame, and an over-cap radius, are INVALID_HIT")
    void invalidHit() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.pipeline().bindFrame(fx.handle(), 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 2.0));
        assertEquals(DamageFaultCode.INVALID_HIT, fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).fault().orElseThrow().code());
        fx.pipeline().bindFrame(fx.handle(), 1L, DamageFixture.identityFrame());
        assertEquals(DamageFaultCode.INVALID_HIT, fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.blast(fx.handle(), 2L, CENTRE, 8, 17)).fault().orElseThrow().code());
        // A frame version other than the P1-bound one is refused even at unit scale.
        assertEquals(DamageFaultCode.INVALID_HIT, fx.commands().resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle(), 2L, CENTRE, Optional.empty(), 4, 0, 0,
                        DamageKind.RAY, 0, "wrong-frame", 3L)).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("more than eight resolves in one tick are rate limited, and the next tick resets")
    void rateLimited() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        for (long seq = 1L; seq <= 8L; seq++) {
            assertTrue(fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), seq, CENTRE, 4)).isAvailable(), "seq " + seq);
        }
        assertEquals(DamageFaultCode.RATE_LIMITED, fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 9L, CENTRE, 4)).fault().orElseThrow().code());
        assertEquals(1, fx.pipeline().admission().metrics().rateLimited());
        fx.pipeline().beginTick(new TickStamp(2L));
        assertEquals(0, fx.pipeline().admission().metrics().rateLimited());
        assertTrue(fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 10L, CENTRE, 4)).isAvailable());
    }

    @Test
    @DisplayName("a second hit in the same tick sees what the first hit already did")
    void tickLocalView() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull().put(cell, DamageFixture.INNER);
        fx.hull().placeOccupant(
                new DamageOccupant(new ComponentKey(7L), cell, new ComponentHealth(4, 4)));
        DamagePlan first = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 2)).orElseThrow();
        assertEquals(1, first.mutations().size());
        assertEquals(0, first.componentStrikes().get(0).healthAfter().current());

        // The block is already gone as far as this tick is concerned, so the second hit finds
        // nothing to destroy and proposes no strike that could resurrect the component.
        DamagePlan second = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 2L, CENTRE, 1)).orElseThrow();
        assertEquals(List.of(), second.mutations());
        assertEquals(List.of(), second.componentStrikes());
        assertEquals(0, second.mutationUnits());

        fx.commands().commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        fx.commands().commit(DamageOrigin.SERVER, second, new TickStamp(1L)).orElseThrow();
        assertEquals(0, fx.hull().occupantsAt(cell).get(0).health().current());
        assertEquals(0, fx.hull().occupiedCount());
        // One block, one unit of energy spent on it, and one mutation unit charged.
        assertEquals(2, fx.pipeline().admission().metrics().unitsUsed());
    }

    @Test
    @DisplayName("hull health writes reach a placed component and ignore an unplaced key")
    void healthWrites() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull().put(cell, DamageFixture.THIN);
        fx.hull().placeOccupant(
                new DamageOccupant(new ComponentKey(5L), cell, new ComponentHealth(3, 3)));
        assertEquals(3, fx.hull().healthOf(new ComponentKey(5L)).orElseThrow().current());
        fx.hull().applyHealth(new ComponentKey(5L), new ComponentHealth(1, 3));
        assertEquals(1, fx.hull().healthOf(new ComponentKey(5L)).orElseThrow().current());
        fx.hull().applyHealth(new ComponentKey(404L), new ComponentHealth(0, 3));
        assertTrue(fx.hull().healthOf(new ComponentKey(404L)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> fx.hull().placeOccupant(
                new DamageOccupant(new ComponentKey(5L), new BlockCell(1, 0, 0),
                        new ComponentHealth(3, 3))));
    }

}

package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageBudgetBurstTest {

    private static final DamageBudget S = DamageBudget.forTier(DamageTier.S);
    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);

    @Test
    @DisplayName("no plan may exceed the tier's maximum single plan; the walk stops instead")
    void planIsBoundedByUnitsNotCells() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        // 120 destructible cells, each also holding a component. Every cell is worth two mutation
        // units, so a cell-counted cap would produce 192 units against a 96-unit tier ceiling.
        for (int x = 0; x < 120; x++) {
            BlockCell cell = new BlockCell(x, 0, 0);
            fx.hull().put(cell, DamageFixture.THIN);
            fx.hull().placeOccupant(
                    new DamageOccupant(new ComponentKey(x + 1L), cell, new ComponentHealth(1, 1)));
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 200))
                .orElseThrow();
        assertEquals(S.maxSinglePlan(), plan.mutationUnits());
        assertEquals(48, plan.mutations().size());
        assertEquals(48, plan.componentStrikes().size());
        assertTrue(plan.truncated());
        assertEquals(1, fx.pipeline().admission().metrics().truncated());
        // The walk stopped before charging the cell it could not fit, so the ledger still balances
        // and the unbudgeted energy is accounted as leftover rather than quietly vanishing.
        assertEquals(200, plan.energy().incoming());
        assertEquals(
                plan.energy().residual(),
                plan.energy().armorSpent() + plan.energy().toughnessSpent()
                        + plan.energy().leftoverExit() + plan.energy().stopped());
        assertEquals(152, plan.energy().leftoverExit());
    }

    @Test
    @DisplayName("a stacked cell cannot smuggle unbounded component strikes into one plan")
    void stackedOccupantsCannotEscapeTheCap() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull().put(cell, DamageFixture.THIN);
        for (int i = 0; i < 500; i++) {
            fx.hull().placeOccupant(
                    new DamageOccupant(new ComponentKey(i + 1L), cell, new ComponentHealth(1, 1)));
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        // The single cell is worth 501 units, so it does not fit at all and the plan is empty.
        assertTrue(plan.mutationUnits() <= S.maxSinglePlan());
        assertEquals(0, plan.mutationUnits());
        assertTrue(plan.truncated());
    }

    @Test
    @DisplayName("the first plan of a tick may exceed the tick budget; later plans are deferred")
    void firstPlanOverTickBudgetLaterDeferred() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 200; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan first = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 96))
                .orElseThrow();
        assertEquals(96, first.mutationUnits());
        assertTrue(first.mutationUnits() > S.commitUnitsPerTick(),
                "the forward-progress case needs a first plan past the tick budget");
        fx.commands().commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        assertTrue(fx.pipeline().admission().overCommitBudget());

        DamageResult<DamagePlan> second = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 2L, new WorldPoint(150.5, 0.5, 0.5),
                        new WorldVector(1, 0, 0), 20));
        assertEquals(DamageFaultCode.BUDGET_DEFERRED, second.fault().orElseThrow().code());
        assertEquals(1, fx.pipeline().admission().metrics().deferred());

        // ADR-0019 D5: the deferred plan is not replayed. The same region re-resolves next tick
        // under a fresh sequence and is admitted, and it really does remove those blocks.
        fx.pipeline().beginTick(new TickStamp(2L));
        fx.server().beginTick();
        int before = fx.hull().occupiedCount();
        DamagePlan reresolved = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 3L, new WorldPoint(150.5, 0.5, 0.5),
                        new WorldVector(1, 0, 0), 20)).orElseThrow();
        assertEquals(20, reresolved.mutationUnits());
        fx.commands().commit(DamageOrigin.SERVER, reresolved, new TickStamp(2L)).orElseThrow();
        assertEquals(before - 20, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("the server-wide total defers a ship that would push the tick past it")
    void serverTotalIsEnforcedAcrossShips() {
        DamageConfig config = new DamageConfig(DamageTier.S, 16, 256, 8, 100);
        DamageWorkBudget server = new DamageWorkBudget(config);
        DamageFixture.Fixture alpha = shipOn(1L, config, server);
        DamageFixture.Fixture beta = shipOn(2L, config, server);
        for (int x = 0; x < 200; x++) {
            alpha.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
            beta.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan first = alpha.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(alpha.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 96))
                .orElseThrow();
        assertEquals(96, first.mutationUnits());
        assertEquals(96, server.unitsUsed());

        // Beta's first plan of the tick still gets through: forward progress outranks the total.
        DamagePlan betaFirst = beta.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(beta.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 10))
                .orElseThrow();
        assertEquals(10, betaFirst.mutationUnits());
        // Its second is refused by the server total rather than by its own untouched tick budget.
        DamageResult<DamagePlan> betaSecond = beta.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(beta.handle(), 2L, new WorldPoint(50.5, 0.5, 0.5),
                        new WorldVector(1, 0, 0), 10));
        assertEquals(DamageFaultCode.SERVER_BUDGET_DEFERRED, betaSecond.fault().orElseThrow().code());
        assertEquals(1, beta.pipeline().admission().metrics().serverDeferred());
        assertEquals(1, server.deferred());
        assertTrue(betaFirst.mutationUnits() + first.mutationUnits() >= server.unitsPerTick());
    }

    @Test
    @DisplayName("a damage burst converges, stays inside every budget, and shows real backpressure")
    void burstConverges() {
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamageWorkBudget server = new DamageWorkBudget(config);
        DamageFixture.Fixture fx = shipOn(7L, config, server);
        // A 13x13 plate: far more than one tick's budget, so the burst must span ticks.
        for (int x = 0; x < 13; x++) {
            for (int y = 0; y < 13; y++) {
                fx.hull().put(new BlockCell(x, y, 0), DamageFixture.THIN);
            }
        }
        int initial = fx.hull().occupiedCount();
        assertEquals(169, initial);
        long sequence = 1L;
        int ticks = 0;
        int deferred = 0;
        int rateLimited = 0;
        List<Integer> unitsPerTick = new ArrayList<>();
        while (fx.hull().occupiedCount() > 0 && ticks < 200) {
            ticks++;
            fx.pipeline().beginTick(new TickStamp(ticks));
            server.beginTick();
            List<DamagePlan> admitted = new ArrayList<>();
            // Ten offers a tick against an eight-per-tick rate: the flood is part of the fixture.
            // Impacts sweep the whole plate deterministically so convergence is about the budget,
            // not about whether the fixture happens to aim at a cell that is still there.
            for (int offer = 0; offer < 10; offer++) {
                // Stride 17 is coprime with 169, so the offers inside one tick land far apart and
                // the budget, not the tick-local overlay, is what shrinks the later plans.
                int index = (offer * 17 + (ticks - 1) * 3) % 169;
                WorldPoint impact = new WorldPoint((index % 13) + 0.5, (index / 13) + 0.5, 0.5);
                DamageResult<DamagePlan> resolved = fx.commands().resolve(
                        DamageOrigin.SERVER,
                        DamageFixture.blast(fx.handle(), sequence++, impact, 40, 3));
                if (resolved.isAvailable()) {
                    admitted.add(resolved.orElseThrow());
                }
            }
            for (DamagePlan plan : admitted) {
                fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(ticks)).orElseThrow();
            }
            deferred += fx.pipeline().admission().metrics().deferred();
            rateLimited += fx.pipeline().admission().metrics().rateLimited();
            unitsPerTick.add(fx.pipeline().admission().metrics().unitsUsed());
        }
        assertEquals(0, fx.hull().occupiedCount(), "the burst must clear the plate");
        assertTrue(ticks > 1, "a 169-cell plate cannot clear inside one 64-unit tick budget");
        assertTrue(ticks < 200, "the burst must converge");
        assertTrue(deferred > 0, "backpressure must actually be observed, not just possible");
        assertTrue(rateLimited > 0, "the rate limit must actually be observed");
        for (int units : unitsPerTick) {
            // Only the forward-progress exception can pass the tick budget, and never the plan cap.
            assertTrue(units <= S.commitUnitsPerTick() + S.maxSinglePlan(),
                    "a tick committed " + units + " units");
        }
    }

    private static DamageFixture.Fixture shipOn(
            long ship, DamageConfig config, DamageWorkBudget server) {
        ShipHandle handle = new ShipHandle(new ShipKey(ship), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamagePipeline pipeline = new DamagePipeline(
                hull, DamageFixture.catalog(), config, ProtectionPolicy.ALLOW_ALL,
                server, Optional.empty());
        pipeline.bindFrame(handle, 1L, DamageFixture.identityFrame());
        pipeline.beginTick(new TickStamp(1L));
        return new DamageFixture.Fixture(
                handle, hull, pipeline, new DamageCommands(pipeline), server);
    }
}

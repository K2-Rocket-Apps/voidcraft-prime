package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Production catalog through the authoritative P7/P8 plan, including remnant and secondary. */
class ProductionHullDamagePipelineTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);
    private static final WorldVector PLUS_X = new WorldVector(1, 0, 0);

    @Test
    void beamCutsSkinAndPlateButStopsInBelt() {
        Fixture fx = fixture();
        for (int x = 0; x < 4; x++) {
            fx.hull.put(new BlockCell(x, 0, 0), block(List.of(
                    "ablative_plate", "hull_plate", "belt_armor", "spall_liner").get(x)));
        }
        DamagePlan plan = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, PLUS_X, 250)).orElseThrow();
        assertEquals(List.of(
                new BlockMutation.SetBlock(new BlockCell(0, 0, 0), block("slag")),
                new BlockMutation.RemoveBlock(new BlockCell(1, 0, 0))), plan.mutations());
        assertEquals(3, plan.mutationUnits());
        assertEquals(0, plan.energy().leftoverExit());
        assertEquals(6, plan.energy().stopped());
        assertEquals(7, plan.integrityChanges().get(2).before()
                - plan.integrityChanges().get(2).after());
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        assertEquals(block("slag"), fx.hull.sample(new BlockCell(0, 0, 0)).orElseThrow().type());
        assertEquals(block("spall_liner"), fx.hull.sample(new BlockCell(3, 0, 0)).orElseThrow().type());
    }

    @Test
    void committedSlagCostsASecondShot() {
        Fixture fx = fixture();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull.put(cell, block("ablative_plate"));
        DamagePlan first = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, 48)).orElseThrow();
        assertEquals(List.of(new BlockMutation.SetBlock(cell, block("slag"))), first.mutations());
        assertEquals(1, first.mutationUnits());
        fx.commands.commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        fx.pipeline.beginTick(new TickStamp(2L));
        DamagePlan second = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 2L, CENTRE, 10)).orElseThrow();
        assertEquals(List.of(new BlockMutation.RemoveBlock(cell)), second.mutations());
        assertEquals(1, second.mutationUnits());
        fx.commands.commit(DamageOrigin.SERVER, second, new TickStamp(2L)).orElseThrow();
        assertFalse(fx.hull.sample(cell).orElseThrow().solid());
    }

    @Test
    void sameTickShotCanClearTheSlagLeftByCapitalArmour() {
        Fixture fx = fixture();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull.put(cell, block("capital_armor"));

        DamagePlan first = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, 2_368)).orElseThrow();
        assertEquals(List.of(new BlockMutation.SetBlock(cell, block("slag"))), first.mutations());
        fx.commands.commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();

        DamagePlan second = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 2L, CENTRE, 10)).orElseThrow();
        assertEquals(List.of(new BlockMutation.RemoveBlock(cell)), second.mutations());
        fx.commands.commit(DamageOrigin.SERVER, second, new TickStamp(1L)).orElseThrow();
        assertFalse(fx.hull.sample(cell).orElseThrow().solid());
    }

    @Test
    void stagedCapitalArmourReplacementStartsSlagAtFullIntegrity() {
        Fixture fx = fixture();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull.put(cell, block("capital_armor"));

        DamagePlan first = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, 2_368)).orElseThrow();
        DamagePlan second = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 2L, CENTRE, 10)).orElseThrow();
        assertEquals(List.of(new BlockMutation.SetBlock(cell, block("slag"))), first.mutations());
        assertEquals(2, second.integrityChanges().get(0).before());
        assertEquals(List.of(new BlockMutation.RemoveBlock(cell)), second.mutations());

        fx.commands.commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, second, new TickStamp(1L)).orElseThrow();
        assertFalse(fx.hull.sample(cell).orElseThrow().solid());
    }

    @Test
    void reactiveDefeatProposesBoundedNextTickNeighbourDamageWithoutRecursion() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), block("reactive_plate"));
        fx.hull.put(new BlockCell(1, 0, 0), block("spall_liner"));
        DamagePlan direct = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, 33)).orElseThrow();
        assertEquals(1, direct.secondaryProposals().size());
        var blast = direct.secondaryProposals().get(0).blast();
        assertEquals(1, blast.radiusCells());
        assertEquals(40, blast.energy());
        fx.commands.commit(DamageOrigin.SERVER, direct, new TickStamp(1L)).orElseThrow();
        fx.pipeline.beginTick(new TickStamp(2L));
        DamagePlan secondary = fx.commands.resolve(DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, CENTRE, Optional.empty(), 40, 0, 0,
                        DamageKind.SECONDARY_BLAST, 1, "reactive", 2L)).orElseThrow();
        assertEquals(List.of(new BlockMutation.RemoveBlock(new BlockCell(1, 0, 0))),
                secondary.mutations());
        assertEquals(List.of(), secondary.secondaryProposals());
        assertTrue(secondary.mutationUnits() <= DamageBudget.forTier(fx.config.tier()).maxSinglePlan());
    }

    @Test
    void denseReactiveVolleyCannotExceedSinglePlanMutationBudget() {
        Fixture fx = fixture();
        for (int x = 0; x < 128; x++) {
            fx.hull.put(new BlockCell(x, 0, 0), block("reactive_plate"));
        }
        DamagePlan plan = fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, PLUS_X, 5000)).orElseThrow();
        assertEquals(DamageBudget.forTier(fx.config.tier()).maxSinglePlan(), plan.mutationUnits());
        assertEquals(plan.mutationUnits(), plan.secondaryProposals().size());
        assertTrue(plan.truncated());
    }

    /** Water, lava or a fire standing in a hole is not armour: the shot goes on into her as if the cell were empty. */
    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    void aShotLosesNothingToWhatRanIntoTheHole(String filling) {
        DamagePlan open = throughTwoCellsOf(Optional.empty());
        DamagePlan filled = throughTwoCellsOf(Optional.of(new BlockTypeId("minecraft", filling)));
        assertEquals(1, open.mutations().size(), "through an empty hole the shot breaks the plate behind it");
        assertEquals(open.energy(), filled.energy(), filling + " takes no energy");
        assertEquals(open.mutations(), filled.mutations(), filling + " is not a block the shot destroyed");
        assertEquals(open.integrityChanges(), filled.integrityChanges());
    }

    /** A shot along +X through two cells of a hole, then a hull plate it can only just break, then armour. */
    private static DamagePlan throughTwoCellsOf(Optional<BlockTypeId> filling) {
        Fixture fx = fixture();
        filling.ifPresent(type -> {
            fx.hull.put(new BlockCell(0, 0, 0), type);
            fx.hull.put(new BlockCell(1, 0, 0), type);
        });
        fx.hull.put(new BlockCell(2, 0, 0), block("hull_plate"));
        fx.hull.put(new BlockCell(3, 0, 0), block("belt_armor"));
        int cost = ProductionMaterialCatalog.create().profileOf(block("hull_plate")).destroyCost();
        return fx.commands.resolve(DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle, 1L, CENTRE, PLUS_X, cost)).orElseThrow();
    }

    private static BlockTypeId block(String name) {
        return new BlockTypeId("voidcraft", name);
    }

    private static Fixture fixture() {
        ShipHandle handle = new ShipHandle(new ShipKey(134L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(hull, ProductionMaterialCatalog.create(),
                config, ProtectionPolicy.ALLOW_ALL, new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, DamageFixture.identityFrame());
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline), config);
    }

    private record Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline,
            DamageCommands commands, DamageConfig config) {
    }
}

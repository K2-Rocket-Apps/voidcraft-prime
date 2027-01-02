package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0149: a ray that breaks into a hull meets the crew in the rooms it crosses, in path order with the cells, and
 * every unit of energy is accounted for: {@code residual == armour + toughness + leftover + stopped + personnel}.
 */
class PersonnelInterceptionTest {

    private static final BlockTypeId HULL_PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    private static final int RANGE = 128;

    @Test
    @DisplayName("a beam through a plate meets a crewman in the room behind it before the far wall")
    void aCrewmanBehindABreachedPlateStopsHisShareFirst() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), HULL_PLATE);
        fx.hull.put(new BlockCell(4, 0, 0), CAPITAL_ARMOR);
        // A body two cells into the room: 2.5 m from the impact at the plate's centre.
        BodyInterception.Body crewman = new BodyInterception.Body(9L, 2.5 / RANGE, 34);
        DamagePlan plan = fx.fire(250, List.of(crewman));

        assertEquals(List.of(new BlockMutation.RemoveBlock(new BlockCell(0, 0, 0))), plan.mutations());
        assertEquals(List.of(new BodyInterception.Share(crewman, 34)), fx.pipeline.lastPersonnelShares());
        EnergyAccount energy = plan.energy();
        assertEquals(34, energy.personnelAbsorbed());
        // 250 - 72 for the plate - 34 for the crewman = 144, all of it armour class against capital armour (64)...
        assertEquals(250, energy.armorSpent() + energy.toughnessSpent() + energy.leftoverExit() + energy.stopped()
                + energy.personnelAbsorbed());
    }

    @Test
    @DisplayName("a body behind a wall the ray cannot break is not reached")
    void aBodyBehindAnUnbrokenWallIsSafe() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), CAPITAL_ARMOR);
        BodyInterception.Body crewman = new BodyInterception.Body(9L, 2.5 / RANGE, 34);
        DamagePlan plan = fx.fire(250, List.of(crewman));

        assertTrue(fx.pipeline.lastPersonnelShares().isEmpty());
        assertEquals(0, plan.energy().personnelAbsorbed());
    }

    @Test
    @DisplayName("a weak shot that only just breaks the plate stops in the first body behind it")
    void aWeakShotStopsInTheFirstBody() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), new BlockTypeId("minecraft", "glass"));
        BodyInterception.Body first = new BodyInterception.Body(1L, 1.5 / RANGE, 12);
        BodyInterception.Body second = new BodyInterception.Body(2L, 3.5 / RANGE, 12);
        DamagePlan plan = fx.fire(4, List.of(second, first));

        // Glass costs 1; the 3 left stop in the first body and never reach the second.
        assertEquals(List.of(new BodyInterception.Share(first, 3)), fx.pipeline.lastPersonnelShares());
        assertEquals(3, plan.energy().personnelAbsorbed());
        assertEquals(0, plan.energy().leftoverExit());
    }

    @Test
    @DisplayName("a hit with no bodies resolves exactly as before")
    void noBodiesChangesNothing() {
        Fixture with = fixture();
        with.hull.put(new BlockCell(0, 0, 0), HULL_PLATE);
        Fixture without = fixture();
        without.hull.put(new BlockCell(0, 0, 0), HULL_PLATE);
        assertEquals(without.fire(250, List.of()).energy(), with.fire(250, List.of()).energy());
    }

    @Test
    void obliquePhysicalEntryReachesTheUpperWallBeforeTheWearer() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), new BlockTypeId("minecraft", "glass"));
        fx.hull.put(new BlockCell(1, 1, 0), CAPITAL_ARMOR);
        fx.hull.put(new BlockCell(1, 0, 0), new BlockTypeId("minecraft", "glass"));
        WorldPoint anchor = fx.frame.toWorld(new BlockCell(0, 0, 0).centreInModel());
        WorldPoint entry = fx.frame.toWorld(new dev.voidcraft.model.space.ModelPoint(0, .95, .5));
        var heading = fx.frame.toWorld(new ModelVector(1, .2, 0));
        var contact = new BodyInterception.Contact(new java.util.UUID(0, 1), entry.plus(heading));
        var field = new BodyInterception.Body(3, 2.5 / RANGE, 60, Optional.of(contact));
        var hit = new DamageHit(fx.handle, 1L, anchor, Optional.of(heading), 32, 0, 0, DamageKind.RAY,
                0, RANGE, "oblique", 1L, Optional.empty(), 0, List.of(field));
        var plan = fx.pipeline.resolve(DamageOrigin.SERVER, hit, entry).orElseThrow();
        assertEquals(0, plan.energy().personnelAbsorbed());
        assertEquals(0, plan.energy().leftoverExit());
        assertEquals(1, plan.mutations().size());

        // A screened candidate must never change what the same beam strikes upstream.
        Fixture empty = fixture();
        empty.hull.put(new BlockCell(0, 0, 0), new BlockTypeId("minecraft", "glass"));
        empty.hull.put(new BlockCell(1, 1, 0), CAPITAL_ARMOR);
        empty.hull.put(new BlockCell(1, 0, 0), new BlockTypeId("minecraft", "glass"));
        var clear = new DamageHit(empty.handle, 1L, anchor, Optional.of(heading), 32, 0, 0, DamageKind.RAY,
                0, RANGE, "oblique", 1L, Optional.empty(), 0, List.of());
        var unoccupied = empty.pipeline.resolve(DamageOrigin.SERVER, clear, entry).orElseThrow();
        assertEquals(plan.mutations(), unoccupied.mutations());
        assertEquals(plan.integrityChanges(), unoccupied.integrityChanges());
        assertEquals(plan.energy(), unoccupied.energy());
    }

    private static Fixture fixture() {
        ShipHandle handle = new ShipHandle(new ShipKey(149L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(hull, ProductionMaterialCatalog.create(),
                config, ProtectionPolicy.ALLOW_ALL, new DamageWorkBudget(config), Optional.empty());
        ShipFrame frame = DamageFixture.identityFrame();
        pipeline.bindFrame(handle, 1L, frame);
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, frame);
    }

    private record Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline, ShipFrame frame) {

        DamagePlan fire(int energy, List<BodyInterception.Body> bodies) {
            WorldPoint impact = frame.toWorld(new BlockCell(0, 0, 0).centreInModel());
            return pipeline.resolve(DamageOrigin.SERVER, new DamageHit(handle, 1L, impact,
                    Optional.of(frame.toWorld(new ModelVector(1, 0, 0))), energy, 0, 0, DamageKind.RAY, 0, RANGE,
                    "personnel-test", 1L, Optional.empty(), 0, bodies)).orElseThrow();
        }
    }
}

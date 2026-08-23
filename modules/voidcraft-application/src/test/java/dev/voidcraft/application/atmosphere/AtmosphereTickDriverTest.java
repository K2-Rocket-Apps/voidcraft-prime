package dev.voidcraft.application.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTickResult;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentTickResult;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The driver places mirror updates in P2 and publication in P4, under its configured budget. */
class AtmosphereTickDriverTest {

    private static final ShipKey SHIP = new ShipKey(28L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static final class Fixture {
        private final HullFixtureWorld world = new HullFixtureWorld();
        private final CompartmentTopologySystem system;
        private final ShipHandle handle = new ShipHandle(SHIP, ShipEpoch.INITIAL);

        private Fixture() {
            CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                    CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
            system = new CompartmentTopologySystem(
                    scheduler,
                    ProductionSealCatalog.create(),
                    world,
                    new ComponentRegistry(new ComponentTypeCatalog()));
            world.addStructureListener(system);
            world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
            world.setExtent(SHIP, BlockRegion.between(ORIGIN, new BlockCell(5, 4, 3)));
        }
    }

    @Test
    @DisplayName("the driver admits a ship, spends its budget in P2, and publishes in P4")
    void driverRunsBothPhases() {
        Fixture fixture = new Fixture();
        AtmosphereTickDriver driver = new AtmosphereTickDriver(fixture.system, 64);

        assertTrue(driver.admit(fixture.handle, fixture.world.tick()));
        AtmosphereTickResult first = driver.applyStructureEvents(fixture.world.tick());
        assertTrue(first.sampled() > 0);
        assertTrue(first.sampled() <= 64 + HullFixtureWorld.MAX_SAMPLE_CELLS,
                "the driver honours its budget at batch granularity");
        assertTrue(driver.published(SHIP).orElseThrow().dirty());

        for (int pass = 0; pass < 256 && fixture.system.dirty(SHIP); pass++) {
            fixture.world.advanceTick();
            driver.applyStructureEvents(fixture.world.tick());
            CompartmentTickResult pumped = driver.publishTopology();
            assertTrue(pumped.remaining() >= 0);
        }

        CompartmentPublishedView view = driver.published(SHIP).orElseThrow();
        assertFalse(view.dirty());
        assertEquals(1, view.compartments().size());
        assertEquals(4 * 3 * 2, view.compartments().values().iterator().next().volumeCells());
    }

    @Test
    @DisplayName("the P8 pass puts a breach in the mirror on the tick it was blown")
    void commitPhaseAppliesTheSameWork() {
        Fixture fixture = new Fixture();
        AtmosphereTickDriver driver = new AtmosphereTickDriver(fixture.system, 4_096);
        driver.admit(fixture.handle, fixture.world.tick());
        while (fixture.system.dirty(SHIP)) {
            fixture.world.advanceTick();
            driver.applyStructureEvents(fixture.world.tick());
            driver.publishTopology();
        }

        // Damage's shape: the blocks go without a structure event, and the committed plan is what
        // atmosphere observes — inside P8, after the commit.
        fixture.world.advanceTick();
        BlockCell hole = new BlockCell(0, 2, 2);
        List<BlockMutation> mutations = List.of(new BlockMutation.RemoveBlock(hole));
        fixture.world.silentEdit(SHIP, mutations);
        fixture.system.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        fixture.handle,
                        1L,
                        1L,
                        DamageKind.RAY,
                        "driver",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(4, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        List.of(hole),
                        List.of(),
                        false),
                fixture.world.tick());
        AtmosphereTickResult committed = driver.applyCommittedMutations(fixture.world.tick());

        assertEquals(1, committed.sampled());
        assertEquals(1, committed.writes());
        assertEquals(1, committed.minted(), "the breach is in the mirror before this tick ends");
        assertEquals(
                CellSubstance.BREACH,
                fixture.system.grid(SHIP).orElseThrow().substanceAt(hole));
    }

    @Test
    @DisplayName("an untracked ship has no view, and a non-positive budget is refused")
    void guardsAreExplicit() {
        Fixture fixture = new Fixture();
        AtmosphereTickDriver driver = new AtmosphereTickDriver(fixture.system, 16);

        assertTrue(driver.published(SHIP).isEmpty());
        assertThrows(
                IllegalArgumentException.class,
                () -> new AtmosphereTickDriver(fixture.system, 0));
    }
}

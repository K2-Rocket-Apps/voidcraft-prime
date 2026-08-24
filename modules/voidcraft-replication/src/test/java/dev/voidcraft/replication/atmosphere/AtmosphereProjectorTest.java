package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.AtmosphereShipProjection;
import dev.voidcraft.contract.atmosphere.CompartmentAtmosphereProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0034 D7: an owner sees their own rooms, an enemy sees nothing at all — not even that a
 * breach exists — and an unchanged ship produces no payload.
 */
class AtmosphereProjectorTest {

    private static final ShipKey SHIP = new ShipKey(291L);
    private static final BlockCell HOLE = new BlockCell(0, 2, 2);

    private final AtmosphereProjector projector = new AtmosphereProjector();
    private HullFixtureWorld world;
    private CompartmentTopologySystem topology;
    private CompartmentAtmosphereSystem atmosphere;
    private ShipHandle handle;
    private long tick = 100L;

    @BeforeEach
    void setUp() {
        world = new HullFixtureWorld();
        ComponentRegistry registry = new ComponentRegistry(new ComponentTypeCatalog());
        topology = new CompartmentTopologySystem(
                new CompartmentTopologyScheduler(
                        CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new),
                ProductionSealCatalog.create(),
                world,
                registry);
        PowerNetworkSystem powerTopology = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        atmosphere = new CompartmentAtmosphereSystem(
                topology,
                registry,
                new PowerAllocationSystem(registry, powerTopology, Optional.empty()),
                AtmosphereTuning.defaults(),
                Optional.empty());
        world.addStructureListener(topology);
        world.addLifecycleListener(topology);
        world.addLifecycleListener(atmosphere);
        handle = new ShipHandle(SHIP, ShipEpoch.INITIAL.next());
        world.placeBox(SHIP, new BlockCell(0, 0, 0), 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        world.setExtent(SHIP, BlockRegion.between(
                new BlockCell(0, 0, 0), new BlockCell(5, 4, 3)));
        topology.register(handle, new TickStamp(1L));
        atmosphere.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                handle,
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                new TickStamp(1L)));
        settle();
    }

    @Test
    @DisplayName("an owner sees their own rooms with pressure and oxygen")
    void ownersSeeTheirRooms() {
        AtmosphereShipProjection projection = project(ObserverRelation.OWNER);

        assertTrue(projection.available());
        assertFalse(projection.degraded());
        assertEquals("", projection.degradeReason());
        assertEquals(1, projection.compartments().size());
        CompartmentAtmosphereProjection room = projection.compartments().get(0);
        assertEquals(AtmosphereTuning.SEA_LEVEL_PASCALS, room.pressurePascals(), 1e-6);
        assertEquals(AtmosphereTuning.EARTH_OXYGEN_FRACTION, room.oxygenFraction(), 1e-9);
        assertFalse(room.breached());
    }

    @Test
    @DisplayName("an ally sees the same rooms an owner does")
    void alliesSeeTheSameRooms() {
        assertEquals(project(ObserverRelation.OWNER), project(ObserverRelation.ALLIED));
    }

    @Test
    @DisplayName("an enemy is told nothing at all, breaches included")
    void enemiesAreToldNothing() {
        blowHole();
        settle();
        assertTrue(project(ObserverRelation.OWNER).breachedCount() > 0,
                "the fixture has to actually be breached for this to prove anything");

        AtmosphereShipProjection enemy = project(ObserverRelation.UNAUTHORIZED);

        assertEquals(AtmosphereShipProjection.omitted(), enemy);
        assertFalse(enemy.available());
        assertEquals(0, enemy.breachedCount(),
                "a hull breach is targeting information, so an enemy is not told one exists");
        assertEquals(0L, enemy.topologyVersion());
        assertTrue(enemy.compartments().isEmpty());
    }

    @Test
    @DisplayName("an untracked ship is omitted rather than reported as an empty ship")
    void untrackedShipsAreOmitted() {
        assertEquals(
                AtmosphereShipProjection.omitted(),
                projector.project(atmosphere, new ShipKey(9_999L), ObserverRelation.OWNER));
    }

    @Test
    @DisplayName("ADR-0003: an unchanged ship produces no payload for an observer that has it")
    void unchangedShipsProduceNoPayload() {
        AtmosphereShipProjection first = project(ObserverRelation.OWNER);
        for (int i = 0; i < 20; i++) {
            settle();
        }
        AtmosphereShipProjection second = project(ObserverRelation.OWNER);

        assertEquals(first, second);
        assertFalse(second.changedFrom(first), "a settled ship sends nothing");
        assertTrue(second.changedFrom(null), "an observer with nothing still gets the first one");
    }

    @Test
    @DisplayName("a breach changes the projection, so the observer does get a payload")
    void breachesProduceAPayload() {
        AtmosphereShipProjection before = project(ObserverRelation.OWNER);
        blowHole();
        settle();

        AtmosphereShipProjection after = project(ObserverRelation.OWNER);

        assertTrue(after.changedFrom(before));
        assertEquals(1, after.breachedCount());
        assertTrue(after.compartments().get(0).breached());
        assertNotEquals(before.compartments().get(0).pressurePascals(),
                after.compartments().get(0).pressurePascals(),
                "the room is venting, so the readout moved");
    }

    @Test
    @DisplayName("the compartment list is capped and says how many rooms it left out")
    void oversizedShipsReportTheirOmissions() {
        AtmosphereShipProjection projection =
                projector.project(atmosphere, SHIP, ObserverRelation.OWNER, 0);

        assertTrue(projection.compartments().isEmpty());
        assertEquals(1, projection.omittedCompartmentCount(),
                "a truncated view never claims to be complete");
    }

    private AtmosphereShipProjection project(ObserverRelation relation) {
        return projector.project(atmosphere, SHIP, relation);
    }

    private void settle() {
        for (int pass = 0; pass < 256; pass++) {
            topology.applyStructureEvents(new TickStamp(++tick), 4_096);
            topology.pumpTopology();
            if (!topology.dirty(SHIP)) {
                atmosphere.solve(handle, new TickStamp(++tick));
                return;
            }
        }
        throw new IllegalStateException("topology did not settle");
    }

    private void blowHole() {
        List<BlockMutation> mutations = List.of(new BlockMutation.RemoveBlock(HOLE));
        world.silentEdit(SHIP, mutations);
        topology.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        handle,
                        1L,
                        1L,
                        DamageKind.RAY,
                        "test",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(4, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        List.of(HOLE),
                        List.of(),
                        false),
                new TickStamp(++tick));
    }
}

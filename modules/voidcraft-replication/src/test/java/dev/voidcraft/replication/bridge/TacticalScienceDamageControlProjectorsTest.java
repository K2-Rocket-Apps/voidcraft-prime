package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #135: Tactical/Science/Damage Control station projections are role-gated, never merely
 * relation-gated, mirroring {@link BridgeProjectorsTest}'s Helm/Engineering/alert coverage.
 */
class TacticalScienceDamageControlProjectorsTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry components;
    private ShieldSystem shields;
    private HazardSystem hazards;
    private RepairSystem repairs;
    private ShipKey ship;
    private long tickCounter = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        SensorTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        shields = new ShieldSystem(components);
        hazards = new HazardSystem(HazardTuning.defaults());
        repairs = new RepairSystem(
                RepairTuning.defaults(),
                new NoOpRepairBlocks(),
                components,
                (action, task) -> Optional.empty(),
                new NoOpRepairInventory(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                () -> 1L);

        ship = new ShipKey(1);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, tick());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, tick());
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        hazards.onLifecycleTransition(appear);
        hazards.onLifecycleTransition(activate);
    }

    @Test
    @DisplayName("Tactical station detail is omitted without SHIELDS permission, present with it")
    void tacticalDetailRequiresShieldsPermission() {
        var projector = new TacticalStationProjector();
        assertEquals(TacticalStationProjection.omitted(), projector.project(shields, ship, false));

        ComponentRecord emitter = registerEmitter(cell(1));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        revision = shields.snapshot(ship).orElseThrow().revision();
        ShieldRegionState commanded = shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).withOverchargeTarget(1250);
        shields.replaceRegions(ship, revision, Map.of(ShieldRegion.FORWARD, commanded))
                .orElseThrow();

        TacticalStationProjection granted = projector.project(shields, ship, true);
        assertTrue(granted.present());
        assertEquals(ShieldRegion.values().length, granted.regions().size());
        TacticalStationProjection.ShieldRegionRow forward = granted.regions().stream()
                .filter(row -> row.region() == ShieldRegion.FORWARD)
                .findFirst().orElseThrow();
        assertEquals(1250, forward.overchargeTargetPermille(),
                "a real overcharge command on the bank must reach the projection");
        assertEquals(1000, forward.chargePermille(), "the region is still fully charged");
        assertTrue(forward.enabled());
    }

    @Test
    @DisplayName("Science station detail is omitted without SENSORS permission, present with it")
    void scienceDetailRequiresSensorsPermission() {
        var projector = new ScienceStationProjector();
        assertEquals(
                ScienceStationProjection.omitted(), projector.project(components, ship, false));

        ComponentRecord array = registerSensorArray(cell(2), SensorMode.PASSIVE);

        ScienceStationProjection granted = projector.project(components, ship, true);
        assertTrue(granted.present());
        assertEquals(1, granted.arrays().size());
        assertEquals(array.key(), granted.arrays().get(0).array());
        assertEquals(SensorMode.PASSIVE, granted.arrays().get(0).mode());
    }

    @Test
    @DisplayName(
            "Damage Control station detail is omitted without DAMAGE_CONTROL permission, present with it")
    void damageControlDetailRequiresPermission() {
        var projector = new DamageControlStationProjector();
        assertEquals(
                DamageControlStationProjection.omitted(),
                projector.project(hazards, repairs, ship, false));

        hazards.install(new HazardShipSnapshot(
                ship,
                List.of(new HazardState(HazardKind.FIRE, cell(3), 0.5, "fixture:fire", tick()))));
        hazards.solve(ship, tick());

        DamageControlStationProjection granted = projector.project(hazards, repairs, ship, true);
        assertTrue(granted.present());
        assertEquals(1, granted.tasks().size());
        DamageControlTaskProjection task = granted.tasks().get(0);
        assertEquals("SUPPRESS_HAZARD", task.kind());
        assertEquals(3, task.cellX());
        assertTrue(task.severity() > 0.0 && task.severity() <= 0.5,
                "hazard severity decays a little on the solving tick that reads it");
    }

    private ComponentRecord registerEmitter(BlockCell cell) {
        return components.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                tick()).orElseThrow();
    }

    private ComponentRecord registerSensorArray(BlockCell cell, SensorMode mode) {
        return components.register(
                ship,
                SensorTypes.SEARCH_ARRAY,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, mode)),
                ComponentCause.FIXTURE,
                tick()).orElseThrow();
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private TickStamp tick() {
        return new TickStamp(tickCounter++);
    }

    /** A block port the fixture never reports repair work through. */
    private static final class NoOpRepairBlocks implements ShipBlockPort {

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    /** An inventory port the fixture's untouched {@link RepairSystem} never reserves from. */
    private static final class NoOpRepairInventory implements RepairInventoryPort {

        @Override
        public Optional<RepairReservation> reserve(
                RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void consume(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void refund(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this test");
        }
    }
}

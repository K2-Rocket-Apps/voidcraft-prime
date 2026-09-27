package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.condition.ShipConditionSystem;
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
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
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
import dev.voidcraft.model.shield.ShieldColour;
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
        assertEquals(
                TacticalStationProjection.omitted(), projector.project(shields, Optional.empty(), ship, false));

        ComponentRecord emitter = registerEmitter(cell(1));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        revision = shields.snapshot(ship).orElseThrow().revision();
        ShieldRegionState commanded = shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).withOverchargeTarget(1250);
        shields.replaceRegions(ship, revision, Map.of(ShieldRegion.FORWARD, commanded))
                .orElseThrow();

        TacticalStationProjection granted = projector.project(shields, Optional.empty(), ship, true);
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
    @DisplayName("Tactical sees the ship's bubble colour from the committed bank, blue until the crew chooses")
    void tacticalDetailCarriesTheBubbleColour() {
        var projector = new TacticalStationProjector();
        assertEquals(Optional.of(ShieldColour.BLUE), projector.project(shields, Optional.empty(), ship, true).colour());
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setColour(ship, revision, ShieldColour.GREEN).orElseThrow();
        assertEquals(Optional.of(ShieldColour.GREEN),
                projector.project(shields, Optional.empty(), ship, true).colour());
        assertEquals(Optional.empty(), projector.project(shields, Optional.empty(), ship, false).colour(),
                "a seat without SHIELDS is told nothing about the field, its colour included");
    }

    @Test
    @DisplayName("each shield region reads IDLE, FED, SHORT or UNFED from the tick's committed power view")
    void tacticalRegionFeedFollowsCommittedShieldPower() {
        registerEmitter(cell(1));
        var banks = shields.snapshot(ship).orElseThrow();
        ShieldPowerView power = new ShieldPowerView(ship, banks.revision(), Map.of(
                ShieldRegion.FORWARD, status(banks.region(ShieldRegion.FORWARD), 800, 800),
                ShieldRegion.AFT, status(banks.region(ShieldRegion.AFT), 800, 333),
                ShieldRegion.PORT, status(banks.region(ShieldRegion.PORT), 800, 0),
                ShieldRegion.STARBOARD, status(banks.region(ShieldRegion.STARBOARD), 0, 0)));

        TacticalStationProjection projection =
                new TacticalStationProjector().project(shields, Optional.of(power), ship, true);

        assertEquals(PowerFeed.FED, row(projection, ShieldRegion.FORWARD).feed());
        assertEquals(1000, row(projection, ShieldRegion.FORWARD).feedPermille());
        assertEquals(PowerFeed.SHORT, row(projection, ShieldRegion.AFT).feed());
        assertEquals(400, row(projection, ShieldRegion.AFT).feedPermille(),
                "333 of 800 watts is 416 permille, floored onto the display step");
        assertEquals(PowerFeed.UNFED, row(projection, ShieldRegion.PORT).feed(),
                "a region isolated from every network is unfed: a wiring fault, not an allocation");
        assertEquals(0, row(projection, ShieldRegion.PORT).feedPermille());
        assertEquals(PowerFeed.IDLE, row(projection, ShieldRegion.STARBOARD).feed());
        assertEquals(PowerFeed.IDLE, row(projection, ShieldRegion.DORSAL).feed(),
                "a region the power view carries no status for asked for nothing");
        assertEquals(0, row(projection, ShieldRegion.DORSAL).feedPermille());

        TacticalStationProjection unpowered =
                new TacticalStationProjector().project(shields, Optional.empty(), ship, true);
        for (TacticalStationProjection.ShieldRegionRow region : unpowered.regions()) {
            assertEquals(PowerFeed.IDLE, region.feed(), "no committed power view means no reading");
            assertEquals(0, region.feedPermille());
        }
    }

    @Test
    @DisplayName("feed state separates asked-for-nothing, served, short and unserved")
    void feedOfMapsDemandAndDelivery() {
        assertEquals(PowerFeed.IDLE, TacticalStationProjector.feedOf(0, 0, PowerShedReason.PRIORITY));
        assertEquals(PowerFeed.IDLE, TacticalStationProjector.feedOf(0, 50, PowerShedReason.PRIORITY),
                "delivery with no demand is still a region that asked for nothing");
        assertEquals(PowerFeed.FED, TacticalStationProjector.feedOf(500, 500, PowerShedReason.PRIORITY));
        assertEquals(PowerFeed.FED, TacticalStationProjector.feedOf(500, 900, PowerShedReason.PRIORITY));
        assertEquals(PowerFeed.SHORT, TacticalStationProjector.feedOf(500, 499, PowerShedReason.PRIORITY));
        assertEquals(PowerFeed.SHORT, TacticalStationProjector.feedOf(500, 1, PowerShedReason.PRIORITY));
        assertEquals(PowerFeed.SHORT, TacticalStationProjector.feedOf(500, 0, PowerShedReason.PRIORITY),
                "shed to zero for priority is Engineering's allocation, not a wiring fault");
        assertEquals(PowerFeed.UNFED, TacticalStationProjector.feedOf(500, 0, PowerShedReason.ISOLATED));
    }

    @Test
    @DisplayName("a short feed is floored onto the display step and never rounds up to full")
    void feedPermilleIsQuantised() {
        int step = TacticalReadinessProjection.DISPLAY_STEP_PERMILLE;
        assertEquals(0, TacticalStationProjector.feedPermilleOf(PowerFeed.IDLE, 0, 0));
        assertEquals(0, TacticalStationProjector.feedPermilleOf(PowerFeed.UNFED, 500, 0));
        assertEquals(1000, TacticalStationProjector.feedPermilleOf(PowerFeed.FED, 500, 500));
        assertEquals(500, TacticalStationProjector.feedPermilleOf(PowerFeed.SHORT, 1000, 549));
        assertEquals(550, TacticalStationProjector.feedPermilleOf(PowerFeed.SHORT, 1000, 550));
        assertEquals(1000 - step, TacticalStationProjector.feedPermilleOf(PowerFeed.SHORT, 1000, 999),
                "a region one watt short must not read as fully fed");
        assertEquals(0, TacticalStationProjector.feedPermilleOf(PowerFeed.SHORT, 1000, 10),
                "a trickle floors to zero but stays SHORT, never UNFED");
        for (int delivered = 1; delivered < 1000; delivered += 37) {
            assertEquals(0, TacticalStationProjector.feedPermilleOf(PowerFeed.SHORT, 1000, delivered) % step);
        }
        // Delivered watts large enough to overflow an int product still resolve.
        assertEquals(550, TacticalStationProjector.feedPermilleOf(
                PowerFeed.SHORT, 2_000_000_000, 1_100_000_000));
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

    @Test
    @DisplayName("Damage Control positions are offsets from the seat's console, never shipyard cells")
    void damageControlPositionsAreMeasuredFromTheConsole() {
        var projector = new DamageControlStationProjector();
        BlockCell console = new BlockCell(-28_671_990, 66, 12_290_046);
        BlockCell breach = new BlockCell(-28_671_987, 65, 12_290_058);
        hazards.install(new HazardShipSnapshot(ship, List.of(new HazardState(HazardKind.FIRE,
                new BlockCell(-28_671_991, 66, 12_290_040), 0.5, "fixture:fire", tick()))));
        hazards.solve(ship, tick());
        ShipConditionSystem.BreachCells breaches = new ShipConditionSystem.BreachCells() {
            @Override
            public List<BlockCell> first(ShipKey hull, int limit) {
                return List.of(breach);
            }

            @Override
            public int count(ShipKey hull) {
                return 1;
            }
        };

        DamageControlStationProjection seen = projector.project(hazards, repairs, Optional.empty(), breaches,
                Optional.empty(), ship, console, true);

        DamageControlTaskProjection fire = seen.tasks().get(0);
        assertEquals(List.of(-1, 0, -6), List.of(fire.cellX(), fire.cellY(), fire.cellZ()),
                "one to starboard, six aft of the console");
        DamageControlBreachRow hole = seen.breaches().get(0);
        assertEquals(List.of(3, -1, 12), List.of(hole.cellX(), hole.cellY(), hole.cellZ()),
                "three to port, a deck down, twelve forward");
        assertEquals(new BlockCell(0, 0, 0), DamageControlStationProjector.offset(console, console));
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

    private static TacticalStationProjection.ShieldRegionRow row(
            TacticalStationProjection projection, ShieldRegion region) {
        return projection.regions().stream()
                .filter(row -> row.region() == region)
                .findFirst().orElseThrow();
    }

    private static ShieldQuadrantStatus status(ShieldRegionState state, int demandWatts, int deliveredWatts) {
        return new ShieldQuadrantStatus(
                state.region(), state, 0, 1, demandWatts, deliveredWatts,
                deliveredWatts >= demandWatts ? PowerShedReason.NONE
                        : deliveredWatts == 0 ? PowerShedReason.ISOLATED : PowerShedReason.PRIORITY,
                ThermalAlarmLevel.NOMINAL, ShieldAlarmCause.NONE);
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

package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.4 and 8.10 through the real discovery, power topology and allocation: every survey instrument and the
 * long-range array, placed facing a way, is discovered in its class and asks the allocator for its rated draw.
 */
class SurveyInstrumentPowerIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell INSTRUMENT = new BlockCell(2, 9, 0);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private long nextPlan = 900L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        SensorTypes.registerInto(types);
        SurveyInstrumentTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        SensorDiscoveryRules.registerInto(rules);
        SurveyInstrumentTypes.registerDiscoveryInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("each survey instrument, in each class, is a NORMAL load at its rated draw")
    void instrumentsDrawTheirRating() {
        for (ComponentTypeId type : SurveyInstrumentTypes.TYPES) {
            for (ComponentGrade grade : List.of(ComponentGrade.STANDARD, ComponentGrade.STRATEGIC)) {
                ComponentRecord record = place(GradedBlocks.variant(SurveyInstrumentTypes.blockOf(type), grade),
                        type);
                assertEquals(grade, record.grade());
                var share = allocation.last(ship).orElseThrow().attached().get(record.key());
                int rated = SurveyInstrumentTypes.rowOf(type, grade).orElseThrow().tuning().powerDrawWatts();
                assertEquals(rated, share.demand(), type + " " + grade);
                assertEquals(PowerPriority.NORMAL, share.priority(), type + " sheds with the arrays");
                commit(new BlockMutation.RemoveBlock(INSTRUMENT));
                drainDiscovery();
            }
        }
    }

    @Test
    @DisplayName("the long-range array is discovered from its block and draws 200 W at standard")
    void longRangeArrayDraws() {
        ComponentRecord record = place(SensorTypes.LONG_RANGE_ARRAY_BLOCK, SensorTypes.LONG_RANGE_ARRAY);
        assertEquals(200, allocation.last(ship).orElseThrow().attached().get(record.key()).demand());
    }

    private ComponentRecord place(BlockTypeId block, ComponentTypeId type) {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(INSTRUMENT, block, BlockFacing.NORTH));
        drainDiscovery();
        solvePower();
        List<ComponentRecord> found = registry.recordsOf(ship).stream()
                .filter(record -> record.typeId().equals(type)).toList();
        assertEquals(1, found.size(), () -> type + " was not discovered from " + block);
        return found.get(0);
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "discovery did not converge");
        }
    }

    private void solvePower() {
        for (int attempts = 0; attempts < 1_000; attempts++) {
            if (power.published(ship).isPresent() && !power.dirty(ship)) {
                allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
                return;
            }
            power.pumpTopology();
        }
        throw new AssertionError("power topology did not converge");
    }
}

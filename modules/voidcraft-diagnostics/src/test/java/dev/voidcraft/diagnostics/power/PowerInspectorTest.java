package dev.voidcraft.diagnostics.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The inspector explains networks, bottlenecks, and isolation, and every list is bounded. */
class PowerInspectorTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem system;
    private PowerAllocationSystem allocation;
    private PowerInspector inspector;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        system = new PowerNetworkSystem(registry, new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, system);
        registry.addListener(system);
        registry.addListener(allocation);
        inspector = new PowerInspector(system, allocation);
    }

    @Test
    @DisplayName("a ship never admitted to the power system has no inspection")
    void unknownShipIsEmpty() {
        assertTrue(inspector.inspect(new ShipKey(99)).isEmpty());
    }

    @Test
    @DisplayName("two networks report per-network lines whose bottleneck is the smallest edge")
    void twoNetworksWithDistinctBottlenecks() {
        ShipKey ship = admitTwoClusters();
        drain(ship);

        PowerInspector.ShipPowerInspection inspection = inspector.inspect(ship).orElseThrow();
        assertEquals(2, inspection.networkCount());
        assertEquals(2, inspection.networkLines().size());
        for (String line : inspection.networkLines()) {
            assertTrue(line.contains("nodes="), line);
            assertTrue(line.contains("bottleneck="), line);
        }
        // The three-conduit cluster's weakest edge is min(16, 4) = 4; the pair's is min(16, 16).
        assertTrue(lineWith(inspection.networkLines(), "nodes=3").contains("bottleneck=4"),
                inspection.networkLines().toString());
        assertTrue(lineWith(inspection.networkLines(), "nodes=2").contains("bottleneck=16"),
                inspection.networkLines().toString());
    }

    @Test
    @DisplayName("a consumer starved by a cable's rating is explained, not merely counted")
    void aRatedLinkExplainsTheLoadItRefused() {
        // Without this line the inspector says a thin link exists (bottleneck=4) and that the
        // consumer is not isolated, and nothing connects the two. This is the answer to "why is
        // this consumer dark?" when the answer is the emergency cable someone ran an hour ago.
        ShipKey ship = admit(7);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(2, 0, 0), 4);
        register(ship, PowerTypes.CONDUIT, new BlockCell(3, 0, 0), 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(4, 0, 0), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();

        PowerInspector.ShipPowerInspection inspection = inspector.inspect(ship).orElseThrow();

        assertEquals(2, inspection.ratedLinkLines().size(),
                "both of the cable's own links are rated, and both are cut links");
        String line = inspection.ratedLinkLines().get(0);
        assertTrue(line.contains("rated=4"), line);
        assertTrue(line.contains("carried=4"), line);
        assertTrue(line.contains("needed=8"), line);
        assertTrue(line.contains("overloaded=true"), line);
        assertTrue(line.contains("linkLimitedLoads=1"), line);
    }

    @Test
    @DisplayName("a ship with no under-rated link reports no rated-link lines at all")
    void anUnmeteredShipReportsNoRatedLinkLines() {
        ShipKey ship = admit(8);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(2, 0, 0), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();

        assertTrue(inspector.inspect(ship).orElseThrow().ratedLinkLines().isEmpty());
    }

    @Test
    @DisplayName("a damaged component shows up as an isolation line with its exact cause")
    void damagedComponentIsExplained() {
        ShipKey ship = admit(2);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0), 16);
        ComponentRecord middle = register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(2, 0, 0), 16);
        drain(ship);

        ComponentRecord live = registry.get(middle.key(), ship).orElseThrow();
        registry.update(
                live.key(),
                ship,
                live.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.INOPERATIVE,
                live.extension(),
                ComponentCause.DAMAGE,
                stamp()).orElseThrow();
        drain(ship);

        PowerInspector.ShipPowerInspection inspection = inspector.inspect(ship).orElseThrow();
        assertEquals(1, inspection.isolatedCount());
        assertEquals(1, inspection.isolationLines().size());
        assertTrue(inspection.isolationLines().get(0).contains("isolated=DAMAGED_NODE"),
                inspection.isolationLines().toString());
    }

    @Test
    @DisplayName("an allocated network appends served watts without dropping topology fields")
    void allocatedWattsAreAppended() {
        ShipKey ship = admit(5);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();

        PowerInspector.ShipPowerInspection inspection = inspector.inspect(ship).orElseThrow();
        String line = inspection.networkLines().get(0);
        assertTrue(line.contains("nodes=2"), line);
        assertTrue(line.contains("gen=64"), line);
        assertTrue(line.contains("demand=8"), line);
        assertTrue(line.contains("alloc=g64/c8/ch0/dch0/u56"), line);
    }

    @Test
    @DisplayName("the line cap bounds the payload while the counts report the whole ship")
    void lineLimitIsHonoured() {
        ShipKey ship = admitTwoClusters();
        drain(ship);

        PowerInspector capped = new PowerInspector(system, 1, PowerInspector.DEFAULT_EDGE_LIMIT);
        PowerInspector.ShipPowerInspection inspection = capped.inspect(ship).orElseThrow();
        assertEquals(1, inspection.networkLines().size());
        assertEquals(2, inspection.networkCount(), "the count reports the whole set");
    }

    @Test
    @DisplayName("the backlog phrase turns dirty the moment a mutation lands and clean after pumps")
    void backlogTracksDirtiness() {
        ShipKey ship = admit(4);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0), 16);
        drain(ship);
        assertTrue(inspector.inspect(ship).orElseThrow().backlog().contains("dirty=false"));

        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 16);
        assertTrue(inspector.inspect(ship).orElseThrow().backlog().contains("dirty=true"),
                "an unpumped mutation must be visible as backlog");
    }

    /** Cells 0..2 in a line with a weak final link, plus a detached pair at x = 10. */
    private ShipKey admitTwoClusters() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0), 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(2, 0, 0), 4);
        register(ship, PowerTypes.CONDUIT, new BlockCell(10, 0, 0), 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(11, 0, 0), 16);
        return ship;
    }

    private static String lineWith(List<String> lines, String marker) {
        return lines.stream().filter(line -> line.contains(marker)).findFirst().orElseThrow(
                () -> new AssertionError("no line contains " + marker + ": " + lines));
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return ship;
    }

    private ComponentRecord register(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int link) {
        return register(ship, type, cell, 0, link);
    }

    private ComponentRecord register(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = system.published(ship).orElse(null);
            if (view != null && !view.dirty() && !system.dirty(ship)) {
                return view;
            }
            system.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, system.scheduler().epoch(ship));
    }
}

package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules;
import dev.voidcraft.domain.viewscreen.HullCameraPowerPort;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.viewscreen.ViewscreenCameraResolver;
import dev.voidcraft.domain.viewscreen.ViewscreenFeedMemo;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Real block discovery and allocation must carry viewscreen failures across a ship reload. */
class ViewscreenLifecycleIntegrationTest {

    private static final BlockCell GENERATOR = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CAMERA = new BlockCell(2, 9, 0);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private DamageEngine damage;
    private IncrementalComponentDiscovery discovery;
    private ViewscreenCameraResolver viewscreens;
    private long nextPlan = 900L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        HullCameraTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S),
                ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(32),
                Optional.empty());
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        HullCameraDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        viewscreens = new ViewscreenCameraResolver(registry, HullCameraPowerPort.ofAllocation(allocation));
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("placed, damaged, reloaded, and removed cameras keep their authoritative screen state")
    void cameraLifecycleFlowsThroughDiscoveryAndPower() {
        commit(
                new BlockMutation.SetBlock(GENERATOR, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(CAMERA, HullCameraTypes.HULL_CAMERA_BLOCK));
        drainDiscovery();
        solvePower();

        ComponentRecord camera = camera();
        assertEquals(ViewscreenSignalState.LIVE, viewscreens.feed(ship, ViewerSelection.DEFAULT).signal());
        assertEquals(camera.key().value(), viewscreens.feed(ship, ViewerSelection.DEFAULT)
                .camera().orElseThrow().componentKey());

        world.advanceTick();
        damageCameraThroughPipeline(camera);
        camera = camera();
        assertEquals(new ComponentHealth(49, 100), camera.health());
        assertEquals(ComponentOperatingState.DEGRADED, camera.operatingState());
        assertEquals(
                ViewscreenSignalState.DEGRADED,
                viewscreens.feed(ship, ViewerSelection.DEFAULT).signal());

        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
        solvePower();
        ComponentRecord reloaded = camera();
        assertEquals(camera.key(), reloaded.key());
        assertEquals(ComponentOperatingState.DEGRADED, reloaded.operatingState());
        assertEquals(
                ViewscreenSignalState.DEGRADED,
                viewscreens.feed(ship, ViewerSelection.DEFAULT).signal());

        commit(new BlockMutation.RemoveBlock(CAMERA));
        drainDiscovery();
        var removed = viewscreens.feed(ship, ViewerSelection.DEFAULT);
        assertEquals(ViewscreenSignalState.NO_SIGNAL, removed.signal());
        assertFalse(removed.camera().isPresent());
        assertTrue(registry.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY).isEmpty());
    }

    private ComponentRecord camera() {
        return registry.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY).stream()
                .findFirst()
                .orElseThrow();
    }

    /**
     * Resolves an interior-origin primary blast against the real server damage engine. This is intentionally
     * not a registry health edit: the production material profile, component strike, P7 resolve,
     * and P8 commit decide whether the camera survives damaged.
     */
    @Test
    @DisplayName("a ship moved between two ticks, as a warp moves her, keeps the picture on her screens")
    void aMoveDoesNotBlankTheScreens() {
        commit(
                new BlockMutation.SetBlock(GENERATOR, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(CAMERA, HullCameraTypes.HULL_CAMERA_BLOCK));
        drainDiscovery();
        solvePower();
        ViewscreenFeedMemo screens = new ViewscreenFeedMemo();
        assertEquals(ViewscreenSignalState.LIVE, onScreen(screens, 100));

        world.suspend(ship);
        world.reload(ship);
        assertEquals(ViewscreenSignalState.LIVE, onScreen(screens, 101), "moved, her power not worked out yet");
        assertEquals(ViewscreenSignalState.LIVE, onScreen(screens, 102), "nor in the tick after");
        assertEquals(ViewscreenSignalState.UNPOWERED, onScreen(screens, 100 + ViewscreenFeedMemo.LONGEST_HOLD + 1),
                "a ship whose power never comes back is not shown as if it had");

        solvePower();
        assertEquals(ViewscreenSignalState.LIVE, onScreen(screens, 130));
        commit(new BlockMutation.SetBlock(GENERATOR, PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        solvePower();
        assertEquals(ViewscreenSignalState.UNPOWERED, onScreen(screens, 131), "a plant that is gone is told at once");
    }

    private ViewscreenSignalState onScreen(ViewscreenFeedMemo screens, long tick) {
        return screens.feed(ship, ViewerSelection.DEFAULT, tick, viewscreens.powerKnown(ship),
                () -> viewscreens.feed(ship, ViewerSelection.DEFAULT)).signal();
    }

    private void damageCameraThroughPipeline(ComponentRecord camera) {
        var handle = world.handleOf(ship);
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
        damage.beginTick(world.tick());
        long frameVersion = damage.boundFrameVersion(handle).orElseThrow();
        var queued = damage.submit(DamageOrigin.SERVER, new DamageRequest(
                handle,
                frameVersion,
                world.frameOf(ship).toWorld(CAMERA.centreInModel()),
                world.frameOf(ship).toWorld(CAMERA.centreInModel()),
                Optional.empty(),
                51,
                500,
                DamageKind.SECONDARY_BLAST,
                DamageIngress.PRIMARY,
                1,
                0,
                "test:viewscreen-camera-damage",
                damage.state().nextAttemptSequence(ship)));
        assertTrue(queued.isAvailable(), queued.fault().toString());
        damage.resolveQueued();
        damage.commitResolved();
        assertEquals(camera.key(), camera().key());
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "camera discovery did not converge");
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
        throw new AssertionError("camera power topology did not converge");
    }
}

package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.damage.DamageCommands;
import dev.voidcraft.domain.damage.DamageHull;
import dev.voidcraft.domain.damage.DamageOwnershipTransfer;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.damage.DamageWorkBudget;
import dev.voidcraft.domain.damage.OwnershipMigrationSink;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Proves the ownership-migration seam is a real call into Issue #10's engine, not a test double.
 *
 * <p>{@link OwnershipMigrationSink} is bound to
 * {@code IncrementalComponentDiscovery::enqueueOwnershipMigration} — the same method the Issue #10
 * suite drives — and a committed damage cut with caller-held successor evidence really does queue
 * a bounded migration job on it.
 */
class DamageOwnershipMigrationIntegrationTest {

    private static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");

    @Test
    @DisplayName("a committed cut with successor evidence queues a real Issue #10 migration job")
    void migrationReachesTheDiscoveryEngine() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey source = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(0, 70, 0), 1.0);
        ShipKey target = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(100, 70, 0), 1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog(), 1L, 64);
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog(), world.blocks(), world.lifecycle());
        assertTrue(discovery.scheduleAssembly(world.handleOf(source), world.tick()));
        assertTrue(discovery.scheduleAssembly(world.handleOf(target), world.tick()));
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
        }

        // The production wiring: a method reference, so the signature is checked by the compiler.
        OwnershipMigrationSink sink = discovery::enqueueOwnershipMigration;

        // The damage commit shares the world's tick, so the migration it queues lands on the
        // discovery journal in nondecreasing tick order like any other P8 consequence.
        DamageCommit committed = cutABar(world.handleOf(source), world.tick());
        assertEquals(PartitionVerdict.DISCONNECTED, committed.plan().partition());
        assertTrue(DamageOwnershipTransfer
                .migrate(committed, Optional.of(target), sink).isPresent());
        assertTrue(discovery.hasPendingOwnership(),
                "the damage cut must have queued work on the real discovery engine");
        assertTrue(discovery.ownershipInvalidated(source));
        assertTrue(discovery.ownershipInvalidated(target));

        int guard = 0;
        while (discovery.hasPendingOwnership()) {
            discovery.processOwnership(world.tick(), 8);
            assertTrue(++guard < 64, "bounded ownership work must drain");
        }
    }

    @Test
    @DisplayName("without successor evidence the same cut queues nothing on the engine")
    void safeDeferralQueuesNothing() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey source = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(0, 70, 0), 1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog(), 1L, 64);
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog(), world.blocks(), world.lifecycle());
        assertTrue(discovery.scheduleAssembly(world.handleOf(source), world.tick()));
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
        }
        OwnershipMigrationSink sink = discovery::enqueueOwnershipMigration;

        DamageCommit committed = cutABar(world.handleOf(source), world.tick());
        assertTrue(DamageOwnershipTransfer.migrate(committed, Optional.empty(), sink).isEmpty());
        assertTrue(!discovery.hasPendingOwnership(),
                "the safe deferral must not invent a successor for the engine");
    }

    private static DamageCommit cutABar(ShipHandle handle, TickStamp tick) {
        DamageHull hull = new DamageHull(handle);
        for (int x = 0; x < 3; x++) {
            hull.put(new BlockCell(x, 0, 0), THIN);
        }
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(THIN,
                new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, BlockTypeId.AIR));
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(
                hull, catalog, config, ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        pipeline.beginTick(tick);
        DamageCommands commands = new DamageCommands(pipeline);
        DamagePlan plan = commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(handle, 1L, new WorldPoint(1.5, 0.5, 0.5), Optional.empty(),
                        1, 0, 0, DamageKind.RAY, 0, "integration-cut", 1L)).orElseThrow();
        return commands.commit(DamageOrigin.SERVER, plan, tick).orElseThrow();
    }

    private static ComponentDiscoveryCatalog discoveryCatalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        catalog.register(
                FakeShipWorld.STONE,
                ProbeTypes.MARKER,
                Set.of(InvalidationTopic.COMPONENT_INDEX, InvalidationTopic.POWER_TOPOLOGY),
                sample -> Optional.of(new DiscoveredComponent(
                        ProbeTypes.MARKER,
                        new ComponentPlacement(sample.cell(), new ModelVector(0, 1, 0)),
                        new ComponentHealth(4, 4),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
        return catalog;
    }
}

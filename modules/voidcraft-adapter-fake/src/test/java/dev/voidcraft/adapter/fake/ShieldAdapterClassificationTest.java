package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Golden classification through {@code ShipStatePort.frameOf} on the fake adapter, including a
 * moving ship and a frame-version mismatch after reposition.
 */
class ShieldAdapterClassificationTest {

    @Test
    @DisplayName("fake adapter frames classify the six faces after translation and rotation")
    void fakeAdapterFramesClassify() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey key = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        ShipHandle handle = world.handleOf(key);
        ShipFrame frame = world.state().frameOf(handle).orElseThrow();
        ShieldFieldGeometry geometry = boxAround(frame.modelAnchor());
        ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(new ShieldBankSnapshot(
                key, 0L, geometry, ShieldBankSnapshot.charged(key, 100).regions()));
        long version = world.nextFrameVersion();
        system.bindFrame(handle, version, frame);

        assertEquals(ShieldRegion.FORWARD, classify(system, handle, version, frame, 0, 0, 1));
        assertEquals(ShieldRegion.AFT, classify(system, handle, version, frame, 0, 0, -1));
        assertEquals(ShieldRegion.STARBOARD, classify(system, handle, version, frame, 1, 0, 0));
        assertEquals(ShieldRegion.PORT, classify(system, handle, version, frame, -1, 0, 0));
        assertEquals(ShieldRegion.DORSAL, classify(system, handle, version, frame, 0, 1, 0));
        assertEquals(ShieldRegion.VENTRAL, classify(system, handle, version, frame, 0, -1, 0));
    }

    @Test
    @DisplayName("repositioning the fake ship changes the region of a fixed world point")
    void movingShipAndStaleFrame() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey key = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(0, 64, 0), 1.0);
        ShipHandle handle = world.handleOf(key);
        ShipFrame before = world.state().frameOf(handle).orElseThrow();
        ShieldFieldGeometry geometry = boxAround(before.modelAnchor());
        ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(new ShieldBankSnapshot(
                key, 0L, geometry, ShieldBankSnapshot.charged(key, 100).regions()));
        long v1 = world.nextFrameVersion();
        system.bindFrame(handle, v1, before);
        WorldPoint worldHit = before.toWorld(before.modelAnchor().plus(new ModelVector(0, 0, 1)));
        ShieldRegion first = system.resolve(
                handle, v1, worldHit, Optional.empty(), Optional.empty(),
                ShieldHitCause.FIXTURE, "before").orElseThrow().classification().region();
        assertEquals(ShieldRegion.FORWARD, first);

        world.reposition(
                key,
                before.worldAnchor().plus(before.toWorld(new ModelVector(0, 0, 4))),
                before.rotation());
        ShipFrame after = world.state().frameOf(handle).orElseThrow();
        assertNotEquals(before.worldAnchor(), after.worldAnchor());
        long v2 = world.nextFrameVersion();
        system.bindFrame(handle, v2, after);
        assertEquals(
                "FRAME_VERSION_MISMATCH",
                system.resolve(
                        handle, v1, worldHit, Optional.empty(), Optional.empty(),
                        ShieldHitCause.FIXTURE, "stale").fault().orElseThrow().code().name());
        ShieldRegion second = system.resolve(
                handle, v2, worldHit, Optional.empty(), Optional.empty(),
                ShieldHitCause.FIXTURE, "after").orElseThrow().classification().region();
        assertEquals(ShieldRegion.AFT, second);
        system.commit(handle, system.resolve(
                handle, v2, worldHit, Optional.empty(), Optional.empty(),
                ShieldHitCause.FIXTURE, "after-commit").orElseThrow(), world.tick());
    }

    @Test
    @DisplayName("bindActiveFrames classifies through frameOf and refuses a stale version after move")
    void bindActiveFramesUsesLiveFrameOf() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey key = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(0, 64, 0), 1.0);
        ShipHandle handle = world.handleOf(key);
        ShipFrame before = world.state().frameOf(handle).orElseThrow();
        ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(new ShieldBankSnapshot(
                key, 0L, boxAround(before.modelAnchor()),
                ShieldBankSnapshot.charged(key, 100).regions()));
        world.lifecycle().addLifecycleListener(system);
        system.bindActiveFrames(world.directory(), world.state(), world.tick());
        long v1 = system.boundFrameVersion(handle).orElseThrow();
        WorldPoint worldHit = before.toWorld(before.modelAnchor().plus(new ModelVector(0, 0, 1)));
        assertEquals(
                ShieldRegion.FORWARD,
                system.resolve(
                        handle, v1, worldHit, Optional.empty(), Optional.empty(),
                        ShieldHitCause.FIXTURE, "bound").orElseThrow().classification().region());

        world.reposition(
                key,
                before.worldAnchor().plus(before.toWorld(new ModelVector(0, 0, 4))),
                before.rotation());
        system.bindActiveFrames(world.directory(), world.state(), world.tick());
        assertEquals(
                "FRAME_VERSION_MISMATCH",
                system.resolve(
                        handle, v1, worldHit, Optional.empty(), Optional.empty(),
                        ShieldHitCause.FIXTURE, "stale").fault().orElseThrow().code().name());
        long v2 = system.boundFrameVersion(handle).orElseThrow();
        assertEquals(
                ShieldRegion.AFT,
                system.resolve(
                        handle, v2, worldHit, Optional.empty(), Optional.empty(),
                        ShieldHitCause.FIXTURE, "moved").orElseThrow().classification().region());
    }

    @Test
    @DisplayName("suspend refuses classification the way a missing physics view would")
    void unloadRefuses() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey key = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(8, 64, 8), 1.0);
        ShipHandle handle = world.handleOf(key);
        ShipFrame frame = world.state().frameOf(handle).orElseThrow();
        ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(new ShieldBankSnapshot(
                key, 0L, boxAround(frame.modelAnchor()),
                ShieldBankSnapshot.charged(key, 100).regions()));
        world.lifecycle().addLifecycleListener(system);
        system.bindActiveFrames(world.directory(), world.state(), world.tick());
        long version = system.boundFrameVersion(handle).orElseThrow();
        WorldPoint impact = frame.worldAnchor();
        world.suspend(key);
        ShipResult<ShipFrame> missing = world.state().frameOf(handle);
        assertTrue(missing.fault().isPresent());
        assertEquals(
                "SHIP_NOT_LOADED",
                system.resolve(
                        handle, version, impact, Optional.empty(), Optional.empty(),
                        ShieldHitCause.FIXTURE, "gone").fault().orElseThrow().code().name());
    }

    private static ShieldRegion classify(
            ShieldSystem system,
            ShipHandle handle,
            long version,
            ShipFrame frame,
            double dx,
            double dy,
            double dz) {
        WorldPoint impact = frame.toWorld(frame.modelAnchor().plus(new ModelVector(dx, dy, dz)));
        ShieldHitPlan plan = system.resolve(
                handle, version, impact, Optional.empty(), Optional.empty(),
                ShieldHitCause.FIXTURE, "face").orElseThrow();
        return plan.classification().region();
    }

    private static ShieldFieldGeometry boxAround(ModelPoint origin) {
        return new ShieldFieldGeometry(
                origin,
                new ModelVector(1, 1, 1),
                1.0e-9,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }
}

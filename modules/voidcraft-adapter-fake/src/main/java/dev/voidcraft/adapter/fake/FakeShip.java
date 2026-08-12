package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's state inside the fake world.
 *
 * <p>Mutable and game-thread-owned, exactly like the authoritative state a real adapter reads. What
 * crosses a thread boundary is never this object: it is the immutable snapshot built from it.
 */
final class FakeShip {

    private final ShipKey key;
    private final Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
    private final Map<ActorKey, BlockCell> actors = new LinkedHashMap<>();
    private final ShipPhysicsBridge bridge;

    private ShipHandle handle;
    private ShipLifecycleState state;
    private ShipFrame frame;
    private MassProperties mass;
    private BlockRegion claim;
    private WorldVector linearVelocity = WorldVector.ZERO;
    private WorldVector angularVelocity = WorldVector.ZERO;
    private long physTickIndex;
    private boolean physicsViewAvailable = true;
    private boolean regionResident = true;

    FakeShip(ShipKey key, ShipFrame frame, MassProperties mass, BlockRegion claim, int ringCapacity) {
        this.key = Objects.requireNonNull(key, "key");
        this.frame = Objects.requireNonNull(frame, "frame");
        this.mass = Objects.requireNonNull(mass, "mass");
        this.claim = Objects.requireNonNull(claim, "claim");
        this.handle = new ShipHandle(key, ShipEpoch.INITIAL);
        this.state = ShipLifecycleState.ACTIVE;
        this.bridge = new ShipPhysicsBridge(handle, ringCapacity);
    }

    ShipKey key() {
        return key;
    }

    ShipHandle handle() {
        return handle;
    }

    ShipLifecycleState state() {
        return state;
    }

    ShipFrame frame() {
        return frame;
    }

    MassProperties mass() {
        return mass;
    }

    BlockRegion claim() {
        return claim;
    }

    ShipPhysicsBridge bridge() {
        return bridge;
    }

    Map<BlockCell, BlockTypeId> blocks() {
        return blocks;
    }

    Map<ActorKey, BlockCell> actors() {
        return actors;
    }

    WorldVector linearVelocity() {
        return linearVelocity;
    }

    WorldVector angularVelocity() {
        return angularVelocity;
    }

    long physTickIndex() {
        return physTickIndex;
    }

    boolean physicsViewAvailable() {
        return physicsViewAvailable;
    }

    boolean regionResident() {
        return regionResident;
    }

    Optional<BlockTypeId> blockAt(BlockCell cell) {
        return Optional.ofNullable(blocks.get(cell));
    }

    void advanceTo(ShipHandle nextHandle, ShipLifecycleState nextState) {
        this.handle = nextHandle;
        this.state = nextState;
    }

    void frame(ShipFrame nextFrame) {
        this.frame = Objects.requireNonNull(nextFrame, "nextFrame");
    }

    void mass(MassProperties nextMass) {
        this.mass = Objects.requireNonNull(nextMass, "nextMass");
    }

    void claim(BlockRegion nextClaim) {
        this.claim = Objects.requireNonNull(nextClaim, "nextClaim");
    }

    void velocities(WorldVector linear, WorldVector angular) {
        this.linearVelocity = Objects.requireNonNull(linear, "linear");
        this.angularVelocity = Objects.requireNonNull(angular, "angular");
    }

    void physTickIndex(long index) {
        this.physTickIndex = index;
    }

    void physicsViewAvailable(boolean available) {
        this.physicsViewAvailable = available;
    }

    void regionResident(boolean resident) {
        this.regionResident = resident;
    }
}

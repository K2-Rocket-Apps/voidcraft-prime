package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One ship's state inside the fake world.
 *
 * <p>Mutable and game-thread-owned, exactly like the authoritative state a real adapter reads. What
 * crosses a thread boundary is never this object: it is the immutable snapshot built from it.
 */
final class FakeShip {

    private final ShipKey key;
    private final BlockStore blocks = new BlockStore();
    private final Map<BlockCell, BlockFacing> facings = new LinkedHashMap<>();
    private final Map<BlockCell, BlockProperties> properties = new LinkedHashMap<>();
    private final Map<ActorKey, BlockCell> actors = new LinkedHashMap<>();
    private final ShipPhysicsBridge bridge;

    private ShipHandle handle;
    private ShipLifecycleState state;
    private ShipFrame frame;
    private MassProperties mass;
    private Optional<InertiaTensor> momentOfInertia = Optional.empty();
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

    /**
     * The tensor the fake's physics view reports, on model axes about the centre of mass.
     *
     * <p>The default is the tensor of a uniform one-metre cube of the ship's whole mass —
     * {@code m/6} on each diagonal — because a fake that reported zeros would make every
     * {@code τ = I·α} demand vanish and let an allocator test pass while multiplying by nothing.
     * A fixture that needs a specific tensor sets one.
     */
    InertiaTensor momentOfInertia() {
        return momentOfInertia.orElseGet(() -> {
            double cube = mass.massKg() / 6.0;
            return new InertiaTensor(cube, 0, 0, 0, cube, 0, 0, 0, cube);
        });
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

    /**
     * The bounding box of this ship's blocks, or empty when it has none.
     *
     * <p>Kept between changes rather than recounted on every read: a capital hull of a million
     * blocks is read for its extent by discovery, shields and the harness several times a tick, and
     * Valkyrien Skies answers the same question from the ship's own box without a scan. Any change
     * to the block store invalidates it; the next read recomputes it.
     *
     * @return the extent
     */
    Optional<BlockRegion> extent() {
        if (extentVersion != blocks.version) {
            extent = blocks.isEmpty() ? Optional.empty() : Optional.of(boxOf(blocks.keySet()));
            extentVersion = blocks.version;
        }
        return extent;
    }

    private Optional<BlockRegion> extent = Optional.empty();
    private long extentVersion = -1;

    private static BlockRegion boxOf(Collection<BlockCell> cells) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : cells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /**
     * A ship's blocks, counting every change so what is derived from them can be kept between
     * changes. Every mutator goes through a counted override, and the views are read-only, so no
     * change can bypass the count.
     */
    private static final class BlockStore extends LinkedHashMap<BlockCell, BlockTypeId> {

        private static final long serialVersionUID = 1L;

        private long version;

        @Override
        public BlockTypeId put(BlockCell key, BlockTypeId value) {
            version++;
            return super.put(key, value);
        }

        @Override
        public void putAll(Map<? extends BlockCell, ? extends BlockTypeId> map) {
            version++;
            super.putAll(map);
        }

        @Override
        public BlockTypeId putIfAbsent(BlockCell key, BlockTypeId value) {
            version++;
            return super.putIfAbsent(key, value);
        }

        @Override
        public BlockTypeId remove(Object key) {
            version++;
            return super.remove(key);
        }

        @Override
        public boolean remove(Object key, Object value) {
            version++;
            return super.remove(key, value);
        }

        @Override
        public BlockTypeId replace(BlockCell key, BlockTypeId value) {
            version++;
            return super.replace(key, value);
        }

        @Override
        public boolean replace(BlockCell key, BlockTypeId oldValue, BlockTypeId newValue) {
            version++;
            return super.replace(key, oldValue, newValue);
        }

        @Override
        public void replaceAll(BiFunction<? super BlockCell, ? super BlockTypeId, ? extends BlockTypeId> function) {
            version++;
            super.replaceAll(function);
        }

        @Override
        public BlockTypeId computeIfAbsent(BlockCell key, Function<? super BlockCell, ? extends BlockTypeId> f) {
            version++;
            return super.computeIfAbsent(key, f);
        }

        @Override
        public BlockTypeId computeIfPresent(
                BlockCell key, BiFunction<? super BlockCell, ? super BlockTypeId, ? extends BlockTypeId> f) {
            version++;
            return super.computeIfPresent(key, f);
        }

        @Override
        public BlockTypeId compute(
                BlockCell key, BiFunction<? super BlockCell, ? super BlockTypeId, ? extends BlockTypeId> f) {
            version++;
            return super.compute(key, f);
        }

        @Override
        public BlockTypeId merge(BlockCell key, BlockTypeId value,
                BiFunction<? super BlockTypeId, ? super BlockTypeId, ? extends BlockTypeId> f) {
            version++;
            return super.merge(key, value, f);
        }

        @Override
        public void clear() {
            version++;
            super.clear();
        }

        @Override
        public Set<BlockCell> keySet() {
            return Collections.unmodifiableSet(super.keySet());
        }

        @Override
        public Collection<BlockTypeId> values() {
            return Collections.unmodifiableCollection(super.values());
        }

        @Override
        public Set<Map.Entry<BlockCell, BlockTypeId>> entrySet() {
            return Collections.unmodifiableSet(super.entrySet());
        }
    }

    /**
     * The facing each placed block was put down with, for the cells that have one.
     *
     * <p>A separate map rather than a field on the block value, because the fake's block store is
     * a {@code Map<BlockCell, BlockTypeId>} and a {@code BlockMutationPlan} cannot express a
     * facing — a plan sets a type. A real placement carries both, so
     * {@link FakeShipWorld#placeOriented} is the fake's equivalent of a player putting a
     * directional block down, and a commit that removes or replaces a cell clears its facing so a
     * stale one can never outlive the block it described.
     */
    Map<BlockCell, BlockFacing> facings() {
        return facings;
    }

    /**
     * The state properties other than the facing each placed block was put down with (ADR-0144), for the cells that
     * have any. Cleared with the facing whenever a commit removes or replaces the cell.
     */
    Map<BlockCell, BlockProperties> properties() {
        return properties;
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

    Optional<BlockFacing> facingAt(BlockCell cell) {
        return Optional.ofNullable(facings.get(cell));
    }

    BlockProperties propertiesAt(BlockCell cell) {
        return properties.getOrDefault(cell, BlockProperties.NONE);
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

    void momentOfInertia(InertiaTensor tensor) {
        this.momentOfInertia = Optional.of(tensor);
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

package dev.voidcraft.domain.projectile;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A minimal in-memory {@link ShipDirectory}/{@link ShipStatePort}/{@link ShipLocatorPort}/{@link
 * ShipBlockPort} test double for {@link ProjectileSystemTest}, in the spirit of {@code
 * dev.voidcraft.domain.weapon.WeaponFireTestShipPorts} and {@code WeaponRaycastFixture} combined
 * into one fixture, since {@code ProjectileSystem} needs all four ports at once. Each registered
 * ship has a mutable world position and velocity so a test can simulate a moving target across
 * several ticks; at most one registered ship is ever "solid" (has occupied hull cells), which is
 * enough for every collision scenario this suite needs without a real block store.
 */
final class ProjectileTestWorld implements ShipDirectory, ShipStatePort, ShipLocatorPort, ShipBlockPort {

    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, WorldPoint> positions = new LinkedHashMap<>();
    private final Map<ShipKey, WorldVector> velocities = new LinkedHashMap<>();
    private ShipKey solidShip;
    private int solidHalfExtentCells = 15;
    private final Map<ShipKey, Integer> extraSolidShips = new LinkedHashMap<>();
    private final Map<BlockCell, BlockTypeId> placed = new LinkedHashMap<>();
    private java.util.function.Function<WorldPoint, Optional<ShipKey>> claims;
    private final Map<ShipKey, HullShape> shapes = new LinkedHashMap<>();

    /** A hull that is not a cube: its block extent, and which cells of it are solid. */
    record HullShape(BlockRegion extent, java.util.function.Predicate<BlockCell> solid) {
    }

    /** Gives a registered ship a hull of its own shape, in place of any cube. */
    void setHullShape(ShipKey key, HullShape shape) {
        shapes.put(key, shape);
    }

    /** Puts a block in a cell of every solid ship, a solid sample whatever it is, as the Ship API answers. */
    void place(BlockCell cell, BlockTypeId type) {
        placed.put(cell, type);
    }

    /** Registers an ACTIVE ship at a position with a (possibly zero) velocity. */
    void registerShip(ShipKey key, WorldPoint position, WorldVector velocity) {
        liveHandles.put(key, new ShipHandle(key, ShipEpoch.INITIAL));
        positions.put(key, position);
        velocities.put(key, velocity);
    }

    /** Advances a test ship to its next lifecycle incarnation without changing its pose. */
    ShipHandle advanceEpoch(ShipKey key) {
        ShipHandle current = liveHandles.get(key);
        if (current == null) {
            throw new IllegalArgumentException("unknown ship " + key);
        }
        ShipHandle next = new ShipHandle(key, current.epoch().next());
        liveHandles.put(key, next);
        return next;
    }

    /** Moves an already-registered ship to a new world position, simulating its own motion. */
    void moveShip(ShipKey key, WorldPoint newPosition) {
        positions.put(key, newPosition);
    }

    /** Simulates the ship's destruction: no longer resolvable, no longer active. */
    void retire(ShipKey key) {
        liveHandles.remove(key);
    }

    /**
     * Declares a registered ship as having a solid hull: a cube of side {@code 2 *
     * solidHalfExtentCells} centred on its model-space origin, which — because every fixture ship
     * here uses an identity/unit-scale frame anchored at its own position — is centred on the
     * ship's current world position too. Sized generously above the fastest tuning this suite uses
     * (missile top speed 20 m/tick) so a single tick's position step cannot jump clean over it.
     */
    void makeSolid(ShipKey key) {
        solidShip = key;
    }

    /**
     * Narrows (or widens) the solid-hull half-extent set by {@link #makeSolid}, in cells. A test
     * that wants to isolate a proximity-fuse detonation from an incidental contact hit sets this
     * to {@code 0}, shrinking the "hull" to a single cell essentially never landed on exactly, so
     * only a real proximity-radius check can explain a detonation.
     */
    void setSolidHalfExtentCells(int cells) {
        solidHalfExtentCells = cells;
    }

    /**
     * Makes a further registered ship solid, with its own half-extent. Issue #108's multi-ship
     * cases need two hulls on one path; the single-ship tests never call this.
     */
    void addSolidShip(ShipKey key, int halfExtentCells) {
        extraSolidShips.put(key, halfExtentCells);
    }

    /**
     * Replaces "the solid ship claims every point" with an explicit claim map, so a test can make a
     * ship's claim end short of where a round finishes its tick, or be found first while lying
     * further along the path. A claim is still not occupancy: {@link #sample} decides that.
     */
    void setClaims(java.util.function.Function<WorldPoint, Optional<ShipKey>> claims) {
        this.claims = claims;
    }

    private ShipFrame frameFor(ShipKey key) {
        WorldPoint position = positions.get(key);
        return new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, position, Rotation.IDENTITY, 1.0);
    }

    private boolean isLive(ShipHandle ship) {
        ShipHandle current = liveHandles.get(ship.ship());
        return current != null && current.equals(ship);
    }

    @Override
    public ShipResult<ShipHandle> resolve(ShipKey ship) {
        ShipHandle handle = liveHandles.get(ship);
        return handle != null ? ShipResult.of(handle) : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
    }

    @Override
    public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
        return liveHandles.containsKey(ship)
                ? ShipResult.of(ShipLifecycleState.ACTIVE)
                : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
    }

    @Override
    public Set<ShipHandle> activeShips() {
        return Set.copyOf(liveHandles.values());
    }

    @Override
    public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
        if (!isLive(ship)) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, ship));
        }
        return ShipResult.of(frameFor(ship.ship()));
    }

    @Override
    public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
        if (!isLive(ship)) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, ship));
        }
        ShipFrame frame = frameFor(ship.ship());
        return ShipResult.of(new ShipKinematics(
                ship,
                frame,
                new MassProperties(1000.0, ModelPoint.ORIGIN),
                new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                velocities.get(ship.ship()),
                WorldVector.ZERO,
                new TickStamp(1L),
                1L));
    }

    @Override
    public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
        if (claims != null) {
            return claims.apply(point).map(liveHandles::get);
        }
        if (solidShip == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(liveHandles.get(solidShip));
    }

    @Override
    public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
        throw new UnsupportedOperationException("not needed by ProjectileSystemTest");
    }

    @Override
    public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
        // Every solid ship whose hull cube's world box meets the query box: the same world-bounds
        // answer Valkyrien Skies gives, and the one the swept fuse has asked since Issue #226's
        // review. A claim map set by setClaims does not narrow it, because a bounding-box query
        // never did; the exact walk behind it is what decides occupancy.
        List<ShipHandle> found = new java.util.ArrayList<>();
        for (Map.Entry<ShipKey, ShipHandle> live : liveHandles.entrySet()) {
            HullShape shape = shapes.get(live.getKey());
            if (shape != null) {
                WorldPoint at = positions.get(live.getKey());
                BlockRegion e = shape.extent();
                if (at.x() + e.min().x() <= box.max().x() && at.x() + e.max().x() + 1.0 >= box.min().x()
                        && at.y() + e.min().y() <= box.max().y() && at.y() + e.max().y() + 1.0 >= box.min().y()
                        && at.z() + e.min().z() <= box.max().z() && at.z() + e.max().z() + 1.0 >= box.min().z()) {
                    found.add(live.getValue());
                }
                continue;
            }
            Integer halfExtent = live.getKey().equals(solidShip)
                    ? Integer.valueOf(solidHalfExtentCells)
                    : extraSolidShips.get(live.getKey());
            if (halfExtent == null) {
                continue;
            }
            WorldPoint centre = positions.get(live.getKey());
            double low = -halfExtent;
            double high = halfExtent + 1.0;
            if (centre.x() + low <= box.max().x() && centre.x() + high >= box.min().x()
                    && centre.y() + low <= box.max().y() && centre.y() + high >= box.min().y()
                    && centre.z() + low <= box.max().z() && centre.z() + high >= box.min().z()) {
                found.add(live.getValue());
            }
        }
        return ShipResult.of(List.copyOf(found));
    }

    @Override
    public double maxIntersectionEdgeMetres() {
        return 1_000_000.0;
    }

    @Override
    public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
        if (!isLive(ship)) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, ship));
        }
        if (shapes.containsKey(ship.ship())) {
            return ShipResult.of(shapes.get(ship.ship()).extent());
        }
        Integer halfExtent = ship.ship().equals(solidShip)
                ? Integer.valueOf(solidHalfExtentCells)
                : extraSolidShips.get(ship.ship());
        int h = halfExtent == null ? 0 : halfExtent;
        return ShipResult.of(BlockRegion.between(new BlockCell(-h, -h, -h), new BlockCell(h, h, h)));
    }

    @Override
    public long maxSampleRegionCells() {
        return 32_768L;
    }

    @Override
    public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
        HullShape shape = shapes.get(ship.ship());
        if (shape != null) {
            return ShipResult.of(shape.solid().test(cell)
                    ? new BlockSample(cell, STONE, true)
                    : BlockSample.empty(cell));
        }
        Integer halfExtent = ship.ship().equals(solidShip)
                ? Integer.valueOf(solidHalfExtentCells)
                : extraSolidShips.get(ship.ship());
        if (halfExtent == null) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN, ship));
        }
        boolean solid = Math.abs(cell.x()) <= halfExtent
                && Math.abs(cell.y()) <= halfExtent
                && Math.abs(cell.z()) <= halfExtent;
        BlockTypeId put = placed.get(cell);
        if (put != null) {
            return ShipResult.of(new BlockSample(cell, put, true));
        }
        return ShipResult.of(solid ? new BlockSample(cell, STONE, true) : BlockSample.empty(cell));
    }

    @Override
    public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
        throw new UnsupportedOperationException("not needed by ProjectileSystemTest");
    }

    @Override
    public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
        throw new UnsupportedOperationException("not needed by ProjectileSystemTest");
    }

    @Override
    public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
        throw new UnsupportedOperationException("not needed by ProjectileSystemTest");
    }

    @Override
    public void addStructureListener(ShipStructureListener listener) {
        throw new UnsupportedOperationException("not needed by ProjectileSystemTest");
    }
}

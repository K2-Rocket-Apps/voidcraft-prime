package dev.voidcraft.adapter.vs.client.shield;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * The client-side Valkyrien Skies transform lookups shield presentation needs, and the only place
 * in the feature that names a Valkyrien Skies type.
 *
 * <p>This is exactly the responsibility {@code voidcraft-adapter-vs-client}'s module row already
 * declares — "client-side Valkyrien Skies adapter: render transforms, client load/unload events" —
 * so populating it here rather than reaching for {@code ValkyrienSkies} from a Fabric render hook
 * is what keeps ADR-0002 Decision D1's containment real. Every method returns a JOML value or a
 * primitive: no Valkyrien Skies type appears in a public signature, which the
 * {@code VS_IN_PUBLIC_SIGNATURE} rule requires and which is what stops engine operations leaking
 * to callers that may not perform them.
 *
 * <p><b>Render transform, not tick transform.</b> {@link ClientShip#getRenderTransform()} is the
 * frame-interpolated placement Valkyrien Skies itself renders the ship's blocks with. Using the
 * simulation transform instead would leave every effect lagging the hull it is drawn on by up to
 * a tick, which on a manoeuvring ship reads as the ripple sliding across the hull — the exact
 * failure this feature exists to avoid.
 */
public final class VsClientShipTransforms {

    private VsClientShipTransforms() {
    }

    /**
     * The frame-interpolated model-to-world transform of one client ship.
     *
     * @param level the client level
     * @param shipId the Valkyrien Skies ship id
     * @return the render transform, empty when the id names no loaded client ship
     */
    public static Optional<Matrix4dc> renderShipToWorld(Level level, long shipId) {
        if (level == null) {
            return Optional.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (!(ship instanceof ClientShip clientShip)) {
            return Optional.empty();
        }
        return Optional.of(clientShip.getRenderTransform().getShipToWorld());
    }

    /**
     * The tick-rate model-to-world transform of one client ship: where she is this client tick, the
     * transform a standing player's movement is resolved against (ADR-0079), as opposed to the
     * per-frame render transform a camera is placed with.
     *
     * @param level the client level
     * @param shipId the Valkyrien Skies ship id
     * @return the tick transform, empty when the id names no loaded client ship
     */
    public static Optional<Matrix4dc> tickShipToWorld(Level level, long shipId) {
        if (level == null) {
            return Optional.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (!(ship instanceof ClientShip clientShip)) {
            return Optional.empty();
        }
        return Optional.of(clientShip.getTransform().getShipToWorld());
    }

    /**
     * How fast one point carried by a client ship is moving through the world: the velocity an eye on
     * that ship moves with, which Issue #216's overlay needs for a closing rate and a lead pip.
     *
     * <p>It is the point's own displacement across the last tick, so a turning hull's rotation is
     * included — an eye far from the centre of mass of a spinning ship moves faster than the hull's
     * centre does. The point is carried into the ship's frame by this tick's transform and back out by
     * the previous tick's, and the difference is scaled to a second at the game's 20 ticks per second.
     * This is the observer's own motion, which the crew already knows from the Helm; it says nothing
     * about any other ship.
     *
     * @param level the client level
     * @param shipId the Valkyrien Skies ship id
     * @param worldX the point, metres east
     * @param worldY the point, metres up
     * @param worldZ the point, metres south
     * @return the point's world velocity in metres per second, empty when the id names no loaded ship
     */
    public static Optional<Vector3d> worldVelocityAt(
            Level level, long shipId, double worldX, double worldY, double worldZ) {
        if (level == null) {
            return Optional.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (ship == null) {
            return Optional.empty();
        }
        Vector3d inShip = ship.getTransform().getWorldToShip().transformPosition(new Vector3d(worldX, worldY, worldZ));
        Vector3d before = ship.getPrevTickTransform().getShipToWorld().transformPosition(inShip);
        return Optional.of(new Vector3d(worldX, worldY, worldZ).sub(before).mul(TICKS_PER_SECOND));
    }

    private static final double TICKS_PER_SECOND = 20.0;

    /** World motion at the carrying hull's centre of mass, independent of the rider or chase camera. */
    public static Optional<WorldMotion> carryingMotion(Entity entity) {
        return shipCarrying(entity).flatMap(id -> {
            Ship ship = ValkyrienSkies.getShipById(entity.level(), id);
            return ship == null ? Optional.empty() : Optional.of(new WorldMotion(id,
                    new Vector3d(ship.getTransform().getPositionInWorld()), new Vector3d(ship.getVelocity())));
        });
    }

    public record WorldMotion(long shipId, Vector3dc position, Vector3dc velocity) { }

    /**
     * The block extent of one client ship, in its own model space: the same cells the server fits
     * the ship's shield field box to, so the bubble a client draws stands where the server's field
     * is (ADR-0063 D10).
     *
     * @param level the client level
     * @param shipId the Valkyrien Skies ship id
     * @return the inclusive extent, empty when the id names no loaded ship or it has no blocks yet
     */
    public static Optional<dev.voidcraft.model.space.BlockRegion> blockExtent(Level level, long shipId) {
        if (level == null) {
            return Optional.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (ship == null || ship.getShipAABB() == null) {
            return Optional.empty();
        }
        org.joml.primitives.AABBic box = ship.getShipAABB();
        if (box.maxX() <= box.minX() || box.maxY() <= box.minY() || box.maxZ() <= box.minZ()) {
            return Optional.empty();
        }
        // Valkyrien Skies' ship box is exclusive at its maximum; a block region is inclusive.
        return Optional.of(dev.voidcraft.model.space.BlockRegion.between(
                new dev.voidcraft.model.space.BlockCell(box.minX(), box.minY(), box.minZ()),
                new dev.voidcraft.model.space.BlockCell(box.maxX() - 1, box.maxY() - 1, box.maxZ() - 1)));
    }

    /**
     * The ships this client holds near a place, nearest first, but for those hidden from it.
     *
     * @param level the client level
     * @param x the place
     * @param y the place
     * @param z the place
     * @param within how far off the nearest point of a ship's box may be, metres
     * @return their ids
     */
    public static java.util.List<Long> shipsNear(Level level, double x, double y, double z, double within) {
        var ships = ValkyrienSkies.api().getClientShipWorld(net.minecraft.client.Minecraft.getInstance());
        if (level == null || ships == null) {
            return java.util.List.of();
        }
        String dimension = ValkyrienSkies.api().getDimensionId(level);
        record Near(double off, long id) {
        }
        java.util.List<Near> near = new java.util.ArrayList<>();
        Vector3d here = new Vector3d();
        for (var ship : ships.getLoadedShips()) {
            var box = ship.getShipAABB();
            if (box == null || !ship.getChunkClaimDimension().equals(dimension)
                    || dev.voidcraft.adapter.vs.client.defense.VsShipHide.hides(ship.getId())) {
                continue;
            }
            ship.getRenderTransform().getWorldToShip().transformPosition(here.set(x, y, z));
            double off = Math.hypot(Math.hypot(
                    Math.max(0, Math.max(box.minX() - here.x, here.x - box.maxX())),
                    Math.max(0, Math.max(box.minY() - here.y, here.y - box.maxY()))),
                    Math.max(0, Math.max(box.minZ() - here.z, here.z - box.maxZ())));
            if (off <= within) {
                near.add(new Near(off, ship.getId()));
            }
        }
        near.sort(java.util.Comparator.comparingDouble(Near::off));
        return near.stream().map(Near::id).toList();
    }

    /**
     * Whether a ship with this id is currently loaded on the client.
     *
     * @param level the client level
     * @param shipId the Valkyrien Skies ship id
     * @return true when the id names a loaded ship
     */
    public static boolean isLoaded(Level level, long shipId) {
        return level != null && ValkyrienSkies.getShipById(level, shipId) != null;
    }

    /**
     * Resolves the loaded client ship that owns one level-stored block position.
     *
     * <p>A viewscreen block entity starts with a shipyard/placed-block position, not the rendered
     * world position. This intentionally mirrors the server's placed-block ownership lookup and
     * returns only an engine id, keeping Valkyrien Skies types inside this adapter boundary.
     *
     * @param level client level containing the placed block
     * @param placement level-stored block position
     * @return owning client ship id, or empty for ordinary world and unloaded ships
     */
    public static Optional<Long> shipOwningPlacedBlock(Level level, BlockPos placement) {
        if (level == null || placement == null) {
            return Optional.empty();
        }
        Ship ship = ValkyrienSkies.api().getShipManagingBlock(level, placement);
        return ship instanceof ClientShip ? Optional.of(ship.getId()) : Optional.empty();
    }

    /**
     * The ship an entity is currently riding or standing on.
     *
     * <p>Used only to decide whether <i>interior</i> feedback — shake, flash, status text — applies
     * to this viewer. It is a presentation question about the viewer's own position, not an
     * entitlement question: what a viewer may know is decided by the server before anything is
     * sent, and nothing here can widen it. That is what makes the third branch below acceptable.
     *
     * <p>Three answers, in decreasing confidence. A mounted entity and an entity inside a ship's
     * shipyard chunks are both authoritative. The last is a <b>heuristic</b>: the ship whose world
     * volume contains the entity's position. That is how "standing on the deck" is detected,
     * because Valkyrien Skies moves a standing player in world space rather than mounting them —
     * but it also matches a player who is merely inside a ship's bounding box without touching it,
     * who will then see that ship's interior feedback. The cost of being wrong is a flash on the
     * wrong screen, which is why a heuristic is tolerable here and would not be for anything the
     * server decides.
     *
     * <p>A world bounding box is loose, and a capital hull's is enormous: an Endeavour spawned beside
     * the USS Cosco stands inside the Cosco's world box. So the heuristic asks the same question the
     * server's {@code VsShipAdapter.shipCarrying} asks — the entity, carried into each ship's own
     * frame, inside that ship's voxel bound grown by {@value #ABOARD_MARGIN_METRES} m — and when
     * several ships pass it, it answers the one with the smallest voxel bound: the ship the entity is
     * actually standing in, not the one whose box happens to swallow it.
     *
     * @param entity the viewer
     * @return the ship's id, empty when the entity is not aboard a ship
     */
    public static Optional<Long> shipCarrying(Entity entity) {
        if (entity == null || entity.level() == null) {
            return Optional.empty();
        }
        Ship mounted = ValkyrienSkies.api().getShipMountedTo(entity);
        if (mounted != null) {
            return Optional.of(mounted.getId());
        }
        Ship standing = ValkyrienSkies.getShipManagingEntity(entity);
        if (standing != null) {
            return Optional.of(standing.getId());
        }
        Ship tightest = null;
        double smallest = Double.POSITIVE_INFINITY;
        Vector3d inShip = new Vector3d();
        for (Ship intersecting : ValkyrienSkies.getShipsIntersecting(
                entity.level(), entity.getX(), entity.getY(), entity.getZ())) {
            org.joml.primitives.AABBic voxels = intersecting.getShipAABB();
            if (voxels == null) {
                continue;
            }
            intersecting.getTransform().getWorldToShip()
                    .transformPosition(inShip.set(entity.getX(), entity.getY(), entity.getZ()));
            if (!within(inShip, voxels)) {
                continue;
            }
            double volume = (double) (voxels.maxX() - voxels.minX() + 1) * (voxels.maxY() - voxels.minY() + 1)
                    * (voxels.maxZ() - voxels.minZ() + 1);
            if (volume < smallest) {
                smallest = volume;
                tightest = intersecting;
            }
        }
        return tightest == null ? Optional.empty() : Optional.of(tightest.getId());
    }

    /**
     * The ship whose world bound holds a point, the smallest when several do: the hull a warp event names by where
     * it happened.
     *
     * @param level the client level
     * @param x the point, world
     * @param y the point, world
     * @param z the point, world
     * @return the ship's id, empty when no loaded ship holds the point
     */
    public static Optional<Long> shipAt(Level level, double x, double y, double z) {
        if (level == null) {
            return Optional.empty();
        }
        Ship tightest = null;
        double smallest = Double.POSITIVE_INFINITY;
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(level, x, y, z)) {
            org.joml.primitives.AABBic voxels = ship.getShipAABB();
            if (voxels == null) {
                continue;
            }
            double volume = (double) (voxels.maxX() - voxels.minX()) * (voxels.maxY() - voxels.minY())
                    * (voxels.maxZ() - voxels.minZ());
            if (volume < smallest) {
                smallest = volume;
                tightest = ship;
            }
        }
        return tightest == null ? Optional.empty() : Optional.of(tightest.getId());
    }

    /** How far outside a ship's voxel bound an entity may stand and still be aboard: the server's margin. */
    static final double ABOARD_MARGIN_METRES = 3.0;

    private static boolean within(Vector3d inShip, org.joml.primitives.AABBic voxels) {
        return inShip.x >= voxels.minX() - ABOARD_MARGIN_METRES
                && inShip.x <= voxels.maxX() + 1 + ABOARD_MARGIN_METRES
                && inShip.y >= voxels.minY() - ABOARD_MARGIN_METRES
                && inShip.y <= voxels.maxY() + 1 + ABOARD_MARGIN_METRES
                && inShip.z >= voxels.minZ() - ABOARD_MARGIN_METRES
                && inShip.z <= voxels.maxZ() + 1 + ABOARD_MARGIN_METRES;
    }
}

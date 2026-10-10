package dev.voidcraft.application.space;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A vessel's place and extent, read through the Ship API ports only (ADR-0109 D11, ADR-0006).
 *
 * <p>A ship is found by its stable {@link ShipKey} through the directory, so a binding persisted last week resolves to
 * whatever incarnation exists now, and a ship that is unloaded, destroyed, mid-reload or not addressable is simply
 * <i>absent</i>: no exception, no cached answer. Its place is its frame's world position of the middle of its block
 * extent, and its size is half the extent's diagonal, so the sky's apparent size is the hull's and no coordinate is
 * ever read from the client. This class names no engine type and writes nothing.
 *
 * <p>Legal in the tick phases {@link ShipStatePort} is: P2 to P10. Thread ownership: the server game thread.
 */
public final class VesselPoses {

    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final DimensionKey space;

    /**
     * @param directory resolves a ship's key to the incarnation that exists now
     * @param state reads a ship's frame
     * @param blocks reads a ship's block extent
     * @param space the dimension a vessel is tracked in: a ship anywhere else has no pose
     */
    public VesselPoses(ShipDirectory directory, ShipStatePort state, ShipBlockPort blocks, DimensionKey space) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.space = Objects.requireNonNull(space, "space");
    }

    /**
     * @param ship a ship's key
     * @return whether it exists now: it resolves to an active incarnation, in whatever dimension
     */
    public boolean exists(ShipKey ship) {
        return directory.resolve(Objects.requireNonNull(ship, "ship")).isAvailable();
    }

    /**
     * @param ship a ship's key
     * @return where the ship is and how big, or empty when it does not resolve, its frame is refused (a scaled ship),
     *     it is not in the space dimension, or its extent cannot be read yet
     */
    public Optional<VesselPose> poseOf(ShipKey ship) {
        ShipResult<ShipHandle> handle = directory.resolve(Objects.requireNonNull(ship, "ship"));
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = state.frameOf(handle.orElseThrow());
        if (!frame.isAvailable() || !frame.orElseThrow().dimension().equals(space)) {
            return Optional.empty();
        }
        ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return Optional.empty();
        }
        BlockRegion region = extent.orElseThrow();
        double sizeX = (double) region.max().x() - region.min().x() + 1.0;
        double sizeY = (double) region.max().y() - region.min().y() + 1.0;
        double sizeZ = (double) region.max().z() - region.min().z() + 1.0;
        ModelPoint middle = new ModelPoint((region.min().x() + (double) region.max().x() + 1.0) / 2.0,
                (region.min().y() + (double) region.max().y() + 1.0) / 2.0,
                (region.min().z() + (double) region.max().z() + 1.0) / 2.0);
        double radius = Math.max(1.0, 0.5 * Math.sqrt(sizeX * sizeX + sizeY * sizeY + sizeZ * sizeZ));
        return Optional.of(new VesselPose(frame.orElseThrow().toWorld(middle), radius));
    }

    /**
     * @param ships the ships to read
     * @return the pose of each that has one, in the order asked; the others are absent, never an error
     */
    public Map<ShipKey, VesselPose> poses(Collection<ShipKey> ships) {
        Objects.requireNonNull(ships, "ships");
        Map<ShipKey, VesselPose> found = new LinkedHashMap<>();
        for (ShipKey ship : ships) {
            poseOf(ship).ifPresent(pose -> found.put(ship, pose));
        }
        return found;
    }
}

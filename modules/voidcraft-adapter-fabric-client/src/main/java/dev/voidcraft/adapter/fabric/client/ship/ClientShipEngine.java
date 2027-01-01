package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.client.space.HullBox;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * What the client asks of whichever engine moves and draws ships: where they are, who is aboard, what they touch, and
 * which of them to leave out of the frame.
 *
 * <p>Everything in the client modules reaches it through {@link ClientShips#engine()}, and no type of the engine
 * itself crosses it, so another engine replaces the one that implements this without any renderer, console, camera or
 * sound changing. {@code ClientShipBoundaryTest} fails the build when anything else names the engine.
 *
 * <p>A ship is named by the engine's own id, the one the server's packets carry. Every answer is this client's
 * picture, for presentation and for the player's own movement; it decides nothing the server owns. Client thread only,
 * and cheap: the lookups are asked many times a frame.
 */
public interface ClientShipEngine {

    /**
     * Where a ship is drawn this frame: her model-to-world transform, interpolated between ticks. An effect drawn on a
     * hull uses this one, or it slides across her by up to a tick's travel.
     *
     * @param level the client level
     * @param shipId the ship
     * @return the transform, empty when no such ship is loaded
     */
    Optional<Matrix4dc> renderShipToWorld(Level level, long shipId);

    /**
     * Where a ship is this client tick: the model-to-world transform a standing player's movement is resolved against
     * (ADR-0079), not the one a camera is placed with.
     *
     * @param level the client level
     * @param shipId the ship
     * @return the transform, empty when no such ship is loaded
     */
    Optional<Matrix4dc> tickShipToWorld(Level level, long shipId);

    /**
     * How fast a point carried by a ship moves through the world, her turning included.
     *
     * @param level the client level
     * @param shipId the ship
     * @param worldX the point, metres east
     * @param worldY the point, metres up
     * @param worldZ the point, metres south
     * @return metres per second, empty when no such ship is loaded
     */
    Optional<Vector3d> worldVelocityAt(Level level, long shipId, double worldX, double worldY, double worldZ);

    /**
     * The cells a ship's blocks span, in her own model space.
     *
     * @param level the client level
     * @param shipId the ship
     * @return the inclusive extent, empty when no such ship is loaded or she has no blocks yet
     */
    Optional<BlockRegion> blockExtent(Level level, long shipId);

    /**
     * Whether a ship is loaded on this client.
     *
     * @param level the client level
     * @param shipId the ship
     * @return true when she is
     */
    boolean isLoaded(Level level, long shipId);

    /**
     * The ship a block belongs to, by where the level stores the block rather than where it is drawn.
     *
     * @param level the client level
     * @param placement the block's stored position
     * @return the ship, empty for a block of the world
     */
    Optional<Long> shipOwningPlacedBlock(Level level, BlockPos placement);

    /**
     * The ship an entity rides, stands in or stands on, as well as this client can tell. A viewer beside a hull may be
     * counted aboard her, so it is good enough to choose what to show and never what is allowed.
     *
     * @param entity the entity
     * @return the ship, empty when it is aboard none
     */
    Optional<Long> shipCarrying(Entity entity);

    /**
     * How the ship an entity is aboard moves through the world: what the view ahead of her is planned from.
     *
     * @param entity the entity
     * @return the ship and her motion this client tick, empty when it is aboard none or she is not loaded
     */
    Optional<Motion> carryingMotion(Entity entity);

    /**
     * How one ship moves.
     *
     * @param shipId the ship
     * @param position her centre of mass, metres in the world
     * @param velocity metres per second, her turning left out
     */
    record Motion(long shipId, Vector3dc position, Vector3dc velocity) {
    }

    /**
     * The first ship whose blocks a box in the world touches (ADR-0107's weightless contact probe).
     *
     * @param level the client level
     * @param box the box, already grown by the contact margin
     * @return the ship and how she moves there, empty when the box touches none
     */
    Optional<Touch> touching(Level level, AABB box);

    /**
     * One touched ship.
     *
     * @param shipId the ship
     * @param velocityX her velocity at the touch, metres per tick east
     * @param velocityY metres per tick up
     * @param velocityZ metres per tick south
     */
    record Touch(long shipId, double velocityX, double velocityY, double velocityZ) {
    }

    /**
     * What a box in the world meets of every ship but one: what stops somebody that one's gravity holds (ADR-0079
     * Amendment 6). Told from the ships' blocks and where each ship is this client tick, never from a box kept for a
     * whole ship, which can lag a moving hull. The world's own blocks and entities are not the engine's to answer.
     *
     * @param level the client level
     * @param shipId the ship to leave out
     * @param box the box
     * @return the solid boxes of the other ships' blocks near it, usually none; one may lie a little outside the box
     */
    List<ShipSolid> solidsOfOtherShips(Level level, long shipId, AABB box);

    /**
     * One solid box of a ship's block.
     *
     * @param shipToWorld where the ship is this client tick: model to world
     * @param box the box, in model space
     */
    record ShipSolid(Matrix4dc shipToWorld, AABB box) {
    }

    /**
     * Shows a visitor every ship drawn in a level, where she is drawn this frame, until it has seen enough. A ship
     * kept out of this player's frame ({@link #hides}) is not one: whatever stopped at her would give her away.
     *
     * @param level the client level
     * @param visitor what to show them to
     */
    void visitDrawnShips(Level level, DrawnShipVisitor visitor);

    /** Looks at ships as they are drawn, one at a time. */
    @FunctionalInterface
    interface DrawnShipVisitor {

        /**
         * @param renderShipToWorld where she is drawn: model to world
         * @param modelBounds the box round her blocks, in model space
         * @param visualShapes the shape drawn at a model-space cell, empty where nothing is loaded; never loads a chunk
         * @return true to be shown the next ship
         */
        boolean visit(Matrix4dc renderShipToWorld, AABB modelBounds, Function<BlockPos, VoxelShape> visualShapes);
    }

    /**
     * Starts keeping ships out of this player's frame (ADR-0148 D11): their blocks, and the entities, particles and
     * sounds in them. Called once, at client start.
     *
     * @param hiddenShips whether a ship is kept out now
     * @param anyHiddenNow whether any ship could be: a cheap question asked before every other
     */
    void hideShips(LongPredicate hiddenShips, BooleanSupplier anyHiddenNow);

    /** Has the ship renderers choose again which ships they draw: called when a ship starts or stops being hidden. */
    void refreshHiddenShips();

    /**
     * Whether a ship is kept out of this player's frame.
     *
     * @param shipId the ship
     * @return true when she is
     */
    boolean hides(long shipId);

    /**
     * Whether a block, by where the level stores it, is on a ship kept out of this player's frame.
     *
     * @param level the client level
     * @param pos the block's stored position
     * @return true when it is
     */
    boolean hidesBlock(Level level, BlockPos pos);

    /**
     * Whether an entity is in a ship kept out of this player's frame. Never the player's own body.
     *
     * @param entity the entity
     * @return true when it is
     */
    boolean hidesEntity(Entity entity);

    /**
     * Whether a point, in the world or where a ship's blocks are stored, is on or in a ship kept out of this player's
     * frame.
     *
     * @param level the client level
     * @param x the point
     * @param y the point
     * @param z the point
     * @return true when it is
     */
    boolean hidesPoint(Level level, double x, double y, double z);

    /** @return how ships are kept out of an optional renderer's frame here, for the render diagnostics */
    String hidingDiagnostics();

    /**
     * Stops an entity being carried along by a ship that teleported away from it (ADR-0171 D2): the server has already
     * placed it where it belongs. Asked once a client tick, before entities are carried by the ships they stand on.
     *
     * @param entity the local player
     * @return the ship it was let go of, empty when nothing changed
     */
    OptionalLong releaseFromTeleportedShip(Entity entity);

    /**
     * One diagnostic line per loaded ship: where she is by tick and by frame, beside the player.
     *
     * @param client the client
     * @return the lines, empty when there is no level
     */
    List<String> describeShips(Minecraft client);

    /** Find the ship whose bounds contain a world point. */
    Optional<Long> shipAt(Level level, double x, double y, double z);

    /** Register the hulls already being drawn by the far pass. */
    void installDrawnFar(LongPredicate drawnFar);

    /** Whether a near hull is available for the render handover. */
    boolean nearHullLoaded(Level level, long shipId);

    /** Share of the near hull covered by its loaded columns. */
    double nearHullCoverage(Level level, long shipId);

    /** Snapshot visible hulls within reach for the space mote pass. */
    List<HullBox> nearbyHulls(Level level, Vec3 at, double reach);

    /** Keep the last pre-jump transform to draw a departing hull. */
    void rememberWarpPlace(Level level, long shipId);

    /** Release the saved departure point. */
    void forgetWarpPlace();

    /** Start a render motion, returning whether the engine took it. */
    boolean startWarp(Level level, long shipId, WarpRenderMotion motion);

    /** The clock every motion is read on: one reading a frame, so two ships of one picture never disagree. */
    void warpClock(LongSupplier frame);

    /** Where a ship is this frame without what a render motion does to her; as drawn when she has none. */
    Optional<Matrix4dc> restShipToWorld(Level level, long shipId);

    /** The ships whose nearest point is within so many metres of a place. */
    List<Long> shipsNear(Level level, double x, double y, double z, double within);

    /** The chunk columns of a near hull that hold blocks, as packed chunk positions; empty when she is not loaded. */
    LongSet activeColumns(Level level, long shipId);

    /** Whether the near renderer currently moves this hull. */
    boolean warpMoving(long shipId);

    /** Release completed motions and unloaded ships. */
    void tidyWarpMotions(Level level);

    /** Restore render providers while retaining the departure point for late sightings. */
    void clearWarpMotions(Level level);

    /** Apply the same transform to the far hull that the engine gives the near hull. */
    Matrix4d warpToWorld(Vector3dc position, Vector3dc pivot, Quaterniondc rotation, Vector3dc scale,
            double[] offsets, Matrix4d dest);
}

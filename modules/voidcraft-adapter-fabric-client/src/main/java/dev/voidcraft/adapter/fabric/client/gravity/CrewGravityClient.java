package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.client.camera.CameraCollisionGeometry;
import dev.voidcraft.adapter.fabric.client.camera.ChaseCameraCollision;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.client.gravity.ShipSpaceMotion;
import dev.voidcraft.client.gravity.ShipSpaceObstacles;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.gravity.DeckSupport;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The local player's side of ADR-0079: while the server says a ship's artificial gravity holds
 * them, their movement is resolved in that ship's own frame, and their camera stands on its deck.
 *
 * <p>A ship's blocks sit unrotated in her shipyard, so walking there is ordinary Minecraft walking
 * against exact, axis-aligned blocks, with "down" always the deck. Each tick the result is carried
 * out to the world through her live transform. Because the ship's own motion never enters the
 * simulation, her roll, pitch, turns and accelerations never reach the player: that is the
 * inertial damper. The entity is placed so its eye is where the feet put it along her up, through
 * the tick transform; the camera draws through her render transform, so the two agree to within a
 * tick of her motion, and Valkyrien Skies' own dragging of the entity is overwritten each tick.
 *
 * <p>The server decides membership; this only follows it. When it is withdrawn (the generator
 * lost power, was destroyed, or the player walked out of range) the player is handed back to
 * vanilla physics carrying their real world velocity.
 *
 * <p>Issue #513: every tick it holds them it also tells the server where their feet are in her frame
 * ({@link #reportPose}), because the world point it places them at is computed through this client's view of her
 * transform, which lags the server's, and the server cannot tell from that point alone which deck cell they stand
 * on once she is under way. A transform that goes missing for a few ticks is waited out
 * ({@value #TRANSFORM_GRACE_TICKS} ticks, the player held where they stand) rather than dropping them, and every
 * release is logged on {@code voidcraft/gravity} with its cause.
 *
 * <p>Client-thread confined.
 */
public final class CrewGravityClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/gravity");

    /**
     * The most a held player is carried in one tick, blocks (400 m/s, the fastest a hull drops out of warp). A bigger
     * step is a teleport of her hull, not motion: the owner's playtest (2026-11-22) and its live check saw a warp
     * arrival move her 10,500 km between two client ticks, the hold carry its player that far, keep the step as his
     * velocity, and let him go with it when her transform went missing, so he flew off at thousands of km/s.
     */
    static final double MAX_CARRIED_PER_TICK = 20.0;

    /** How many ticks in a row her transform may be missing before a held player is let go. */
    static final int TRANSFORM_GRACE_TICKS = 10;
    /**
     * How many ticks in a row the shipyard chunk under a held player's feet may be absent from this client before
     * they are let go. Absent is not empty: until it arrives there is no deck to stand on, and simulating against
     * nothing let a walker fall 64 blocks through her (Issue #513's live run, with the server overloaded).
     */
    static final int CHUNK_GRACE_TICKS = 40;

    /** How far a boarding player may be lifted to clear a deck they were standing half inside. */
    static final double BOARDING_LIFT_LIMIT = 1.5;
    /** How far below the deck they last stood on a held player may fall, in ship space, before they are let go. */
    static final double FALL_LIMIT = 64.0;
    /** Minecraft's own walking step, used for stairs and slabs on the deck. */
    static final double STEP_HEIGHT = 0.6;
    /** The most a held player is pushed out of a rock her flight carried them into, blocks a tick. */
    private static final double PUSHED_PER_TICK = 0.5;
    /**
     * How far below the collision footprint a boarding player's deck is looked for: the server's
     * own rule, shared through {@link DeckSupport}. Only actual movement collision counts.
     */
    static final int DECK_SEARCH_CELLS = DeckSupport.SEARCH_CELLS;

    private static final CrewDeckEffects EFFECTS = new CrewDeckEffects();
    /**
     * Sends a held player's pose when it changed and otherwise every {@value CrewGravityPosePacket.Pace#KEEP_TICKS}
     * ticks, inside the server's freshness window: every tick at rest was most of the custom packets the 2026-12-29
     * chase's server received, each one a debug log line taken under the log's lock.
     */
    private static final CrewGravityPosePacket.Pace POSE_PACE = new CrewGravityPosePacket.Pace();

    private static long serverShip;
    private static boolean serverHeld;

    private static boolean active;
    private static long ship;
    private static final Vector3d feet = new Vector3d();
    private static final Vector3d feetOld = new Vector3d();
    private static final Vector3d velocity = new Vector3d();
    /** The ship-space height of the deck they last stood on (or boarded at), which a fall is measured from. */
    private static double groundedY;
    private static double yaw;
    private static double pitch;
    private static boolean onGround;
    private static int jumpCooldown;
    private static boolean cameraPlaced;
    /** Diagnostics for evidence harnesses: server moves seen, and boardings made. */
    private static long serverMoves;
    private static long boardings;
    /** Where the server last put the player's feet in a ship's own frame, until they board there. */
    private static final PlacementBoarding.Pending PLACEMENT = new PlacementBoarding.Pending();
    /** Ticks in a row her transform has been missing while a hold was wanted. */
    private static int transformMissing;
    /** Ticks in a row the shipyard chunk under the held feet has been absent from this client. */
    private static int chunkMissing;
    /** Diagnostics for evidence harnesses: reports of the feet sent, releases, and the last release's cause. */
    private static long posesSent;
    /** Server position packets handled on this connection, named in each report (Issue #513). */
    private static long positionPackets;
    private static long releases;
    private static String lastRelease = "none";

    private CrewGravityClient() {
    }

    /**
     * The server's word on whether a field holds this player.
     *
     * @param payload the state
     */
    public static void onServerState(CrewGravityPacket.Payload payload) {
        serverHeld = payload.held();
        serverShip = payload.shipId();
        if (payload.placedAt().isPresent()) {
            // A turbolift's move packet arrives before this one, so the placement is the latest word.
            dropHold();
        }
        PLACEMENT.onPayload(payload.held(), payload.shipId(), payload.placedAt());
    }

    /**
     * The server moved the local player: a {@code /tp}, a turbolift ride, a respawn. The ship-space
     * feet this client was carrying no longer describe where they are, so the hold is dropped
     * without handing any velocity back, and the next tick re-boards from where the server put
     * them, facing where it faced them, if a field still holds them there.
     */
    public static void onServerPositionPacket() {
        positionPackets++;
        onServerTeleport();
    }

    /**
     * The server moved the local player without a position packet of its own to count (a respawn), or with one
     * {@link #onServerPositionPacket} has counted.
     */
    public static void onServerTeleport() {
        serverMoves++;
        PLACEMENT.onTeleport();
        dropHold();
    }

    private static void dropHold() {
        active = false;
        cameraPlaced = false;
        POSE_PACE.reset();
    }

    /**
     * The server set the local player's velocity (a blow's knockback, a breach's blast of air).
     * Its vector is what they are thrown at relative to where they stand, so a held player takes it
     * in the ship's frame; without this the next tick's placement would overwrite it and a held
     * player could never be knocked back or blown out of a breached room.
     *
     * @param x the velocity, world x, blocks per tick
     * @param y the velocity, world y
     * @param z the velocity, world z
     */
    public static void onServerMotion(LocalPlayer player, double x, double y, double z) {
        worldToShip(player).ifPresent(inverse -> inverse.transformDirection(new Vector3d(x, y, z), velocity));
    }

    /**
     * An explosion's push on the local player, added to what they are doing, in the ship's frame.
     *
     * @param x the push, world x, blocks per tick
     * @param y the push, world y
     * @param z the push, world z
     */
    public static void onServerImpulse(LocalPlayer player, double x, double y, double z) {
        worldToShip(player).ifPresent(inverse -> velocity.add(inverse.transformDirection(new Vector3d(x, y, z))));
    }

    private static Optional<Matrix4d> worldToShip(LocalPlayer player) {
        if (!active || player == null) {
            return Optional.empty();
        }
        return ClientShips.engine().tickShipToWorld(player.level(), ship)
                .map(toWorld -> new Matrix4d(toWorld).invert());
    }

    /** Forgets everything, when a connection ends and when the next one begins. */
    public static void reset() {
        serverHeld = false;
        serverShip = 0L;
        active = false;
        cameraPlaced = false;
        PLACEMENT.forget();
        POSE_PACE.reset();
        positionPackets = 0L;
    }

    /** @return the server position packets handled on this connection, as each report of the feet names them */
    static long positionPackets() {
        return positionPackets;
    }

    /**
     * @param entity an entity
     * @return true when it is the local player and a field is holding them this tick
     */
    public static boolean holds(Entity entity) {
        return active && entity instanceof LocalPlayer;
    }

    /**
     * What the field is doing to the local player, for diagnostics and evidence harnesses.
     *
     * @param ship the ship whose field holds them
     * @param feetX their feet, ship-local x
     * @param feetY their feet, ship-local y
     * @param feetZ their feet, ship-local z
     * @param onGround whether they are standing on the deck
     * @param yawDegrees their look's yaw in the ship's frame
     * @param pitchDegrees their look's pitch in the ship's frame
     */
    public record Status(long ship, double feetX, double feetY, double feetZ, boolean onGround, double yawDegrees,
            double pitchDegrees) {
    }

    /** @return how many times the server has moved the local player since the client started */
    public static long serverMoves() {
        return serverMoves;
    }

    /** @return how many times the local player has been taken into a ship's frame */
    public static long boardings() {
        return boardings;
    }

    /** @return the field's hold on the local player this tick, empty when none holds them */
    public static Optional<Status> status() {
        return active ? Optional.of(new Status(ship, feet.x(), feet.y(), feet.z(), onGround, yaw, pitch))
                : Optional.empty();
    }

    /** @return how many reports of the feet in her frame this client has sent (Issue #513) */
    public static long posesSent() {
        return posesSent;
    }

    /** @return how many times this client has let the local player go out of a ship's frame */
    public static long releases() {
        return releases;
    }

    /** @return why this client last let the local player go */
    public static String lastRelease() {
        return lastRelease;
    }

    /**
     * Issue #513: after the local player's movement packet, a held player reports their feet in her frame.
     *
     * @param player the local player
     */
    public static void reportPose(LocalPlayer player) {
        if (!active || !serverHeld || ship != serverShip || player == null
                || !ClientPlayNetworking.canSend(CrewGravityPosePacket.CHANNEL)) {
            return;
        }
        CrewGravityPosePacket.Pose pose = new CrewGravityPosePacket.Pose(ship, new ModelPoint(feet.x(), feet.y(),
                feet.z()), positionPackets, onGround);
        if (!POSE_PACE.due(pose, player.getX(), player.getY(), player.getZ(), player.tickCount)) {
            return;
        }
        net.minecraft.network.FriendlyByteBuf buf = PacketByteBufs.create();
        CrewGravityPosePacket.write(buf, pose);
        ClientPlayNetworking.send(CrewGravityPosePacket.CHANNEL, buf);
        posesSent++;
    }

    /** @return whether the server last said a field holds the local player */
    public static boolean serverHolds() {
        return serverHeld;
    }

    /**
     * One tick of the local player's movement, in place of {@code Player.travel}.
     *
     * @param player the local player
     * @param input the travel input: strafe, vertical, forward
     * @return true when this handled the tick and vanilla travel must not run
     */
    public static boolean travel(LocalPlayer player, Vec3 input) {
        Level level = player.level();
        boolean wanted = serverHeld && mayBeHeld(player);
        Optional<Matrix4dc> transform = wanted
                ? ClientShips.engine().tickShipToWorld(level, serverShip)
                : Optional.empty();
        if (wanted && !active && transform.isEmpty() && PLACEMENT.waitForShip(serverShip)) {
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            return true;
        }
        if (transform.isEmpty()) {
            if (active && wanted && ship == serverShip && transformMissing < TRANSFORM_GRACE_TICKS) {
                // Her transform is missing this tick: held where they stand until it is back, for a few ticks.
                transformMissing++;
                return true;
            }
            if (active) {
                release(player, !serverHeld ? "SERVER_RELEASED" : !wanted ? "PLAYER_STATE" : "TRANSFORM_MISSING");
            }
            transformMissing = 0;
            return false;
        }
        transformMissing = 0;
        Matrix4dc shipToWorld = transform.get();
        if (!active || ship != serverShip) {
            Boarded boarded = board(player, shipToWorld);
            if (boarded == Boarded.WAITING) {
                // Placed aboard her, but her new transform is not here yet: still where the server put them.
                player.setDeltaMovement(Vec3.ZERO);
                player.resetFallDistance();
                return true;
            }
            if (boarded == Boarded.NO) {
                return false;
            }
        }
        if (!deckChunksPresent(level, feet)) {
            if (chunkMissing++ < CHUNK_GRACE_TICKS) {
                // Held where they stand, carried with her, until her deck's chunk is here again.
                place(player, shipToWorld);
                return true;
            }
            chunkMissing = 0;
            release(player, "CHUNK_MISSING");
            return false;
        }
        chunkMissing = 0;
        simulate(player, level, input);
        if (onGround) {
            groundedY = feet.y();
        }
        if (feet.y() < groundedY - FALL_LIMIT) {
            release(player, "FELL_OFF");
            return false;
        }
        place(player, shipToWorld);
        return true;
    }

    /**
     * Before the level's tick: a player the server put on a ship whose deck is not here yet flies with her. Left
     * where the server's last word put them, they would be out of the chunks it sends them once she has flown on, and
     * a player in no chunk is not ticked at all.
     *
     * @param player the local player, null when there is none
     */
    public static void carryToPlace(LocalPlayer player) {
        if (player == null || active || !serverHeld || !mayBeHeld(player)) {
            return;
        }
        PLACEMENT.carried(serverShip).ifPresent(at -> ClientShips.engine().tickShipToWorld(player.level(), serverShip)
                .ifPresent(shipToWorld -> {
                    Vector3d eye = ShipSpaceMotion.eye(shipToWorld, vector(at), player.getEyeHeight());
                    // The server may have moved them through a warp before the new transform arrived.
                    if (PlacementBoarding.canCarry(eye.distance(player.getX(), player.getEyeY(), player.getZ()))) {
                        player.setPos(eye.x(), eye.y() - player.getEyeHeight(), eye.z());
                    }
                }));
    }

    /** The server's own gates (CrewGravityHook.mayBeHeld), as far as this client knows them. */
    private static boolean mayBeHeld(LocalPlayer player) {
        return !player.isPassenger() && !player.isSpectator() && !player.isFallFlying() && !player.isSleeping();
    }

    private static Vector3d vector(ModelPoint at) {
        return new Vector3d(at.x(), at.y(), at.z());
    }

    /**
     * A mouse turn, applied to the look in the ship's frame rather than the world's.
     *
     * @param entity the turning entity
     * @param yawDelta the raw yaw input
     * @param pitchDelta the raw pitch input
     * @return true when this handled the turn
     */
    public static boolean turn(Entity entity, double yawDelta, double pitchDelta) {
        if (!holds(entity)) {
            return false;
        }
        yaw += yawDelta * 0.15;
        pitch = Mth.clamp(pitch + pitchDelta * 0.15, -90.0, 90.0);
        Optional<Matrix4dc> render = ClientShips.engine().renderShipToWorld(entity.level(), ship);
        if (render.isPresent()) {
            faceWorld(entity, render.get());
        }
        return true;
    }

    /**
     * Where the camera stands this frame, when a field holds the player.
     *
     * @param entity the camera entity
     * @param partialTick the frame's partial tick
     * @param detached whether to place the rear third-person camera instead of the first-person eye
     * @return the eye position and orientation, empty when vanilla should place the camera
     */
    public static Optional<CameraPose> camera(Entity entity, float partialTick, boolean detached) {
        return camera(entity, partialTick, detached, false);
    }

    /** Selects first person or either F5 view; the interaction ray remains {@link #heldCamera}. */
    public static Optional<CameraPose> camera(Entity entity, float partialTick, boolean detached, boolean mirrored) {
        cameraPlaced = false;
        Optional<CameraPose> first = heldCamera(entity, partialTick);
        if (first.isEmpty()) {
            return Optional.empty();
        }
        CameraPose pose = first.get();
        if (detached) {
            var local = ShipSpaceMotion.viewLook(new ShipSpaceMotion.YawPitch(pose.localYaw(), pose.localPitch()),
                    mirrored);
            Quaterniond rotation = ShipSpaceMotion.cameraRotation(pose.shipRotation(), local);
            Vector3d wanted = ShipSpaceMotion.cameraOffset(pose.eye(), rotation, 4);
            Vec3 anchor = new Vec3(pose.eye().x, pose.eye().y, pose.eye().z);
            Vec3 eye = new Vec3(wanted.x, wanted.y, wanted.z);
            double radius = CameraCollisionGeometry.nearPlaneRadius(RenderSystem.getProjectionMatrix());
            double clear = ChaseCameraCollision.clearFraction(entity.level(), anchor, eye, radius);
            // Retract immediately, including initial overlap. Keep a centimetre off an obstructing visual shape.
            double distance = clear == 1 ? 4 : Math.max(0, 4 * clear - 0.01);
            Vector3d resolved = new Vector3d(pose.eye()).lerp(wanted, distance / 4);
            pose = new CameraPose(resolved, (float) local.yawDegrees(), (float) local.pitchDegrees(), rotation,
                    pose.shipRotation());
        }
        cameraPlaced = true;
        return Optional.of(pose);
    }

    /**
     * Side-effect-free first-person pose shared by rendering and targeting before Camera.setup.
     * Perspective selection must not move the interaction ray onto the F5 boom.
     */
    public static Optional<CameraPose> heldCamera(Entity entity, float partialTick) {
        if (!renders(entity)) {
            return Optional.empty();
        }
        Optional<Matrix4dc> render = ClientShips.engine().renderShipToWorld(entity.level(), ship);
        if (render.isEmpty()) {
            return Optional.empty();
        }
        Vector3d localFeet = new Vector3d(feetOld).lerp(feet, partialTick);
        Vector3d eye = ShipSpaceMotion.eye(render.get(), localFeet, entity.getEyeHeight());
        ShipSpaceMotion.YawPitch look = new ShipSpaceMotion.YawPitch(yaw, pitch);
        Quaterniond rotation = ShipSpaceMotion.cameraRotation(render.get(), look);
        Quaterniond shipRotation = render.get().getNormalizedRotation(new Quaterniond());
        return Optional.of(new CameraPose(eye, (float) yaw, (float) pitch, rotation, shipRotation));
    }

    /** Rendering stops on the release packet, even before the next travel tick hands velocity back. */
    private static boolean renders(Entity entity) {
        return holds(entity) && serverHeld && ship == serverShip && !entity.isPassenger()
                && !((LocalPlayer) entity).isSleeping();
    }

    /** The local avatar's real feet and orientation; never changes the simulated entity pose. */
    public static Optional<AvatarPose> avatar(Entity entity, float partialTick) {
        if (!renders(entity)) {
            return Optional.empty();
        }
        return ClientShips.engine().renderShipToWorld(entity.level(), ship).map(render -> new AvatarPose(
                ShipSpaceMotion.toWorldPoint(render, new Vector3d(feetOld).lerp(feet, partialTick)),
                render.getNormalizedRotation(new Quaterniond()), (float) yaw, (float) pitch));
    }

    /** A world-space draw origin with deck-relative model angles. */
    public record AvatarPose(Vector3d feet, Quaterniond rotation, float yaw, float pitch) {
    }

    /**
     * The ship rotation the view matrix has to be turned by this frame, when the camera was placed
     * by {@link #camera}.
     *
     * @param entity the camera entity
     * @return the ship's render rotation, empty when vanilla placed the camera
     */
    public static Optional<Quaterniond> viewShipRotation(Entity entity) {
        if (!cameraPlaced || !renders(entity)) {
            return Optional.empty();
        }
        return ClientShips.engine().renderShipToWorld(entity.level(), ship)
                .map(render -> render.getNormalizedRotation(new Quaterniond()));
    }

    /**
     * A selected camera placement (the eye or a collision-shortened F5 boom).
     *
     * @param eye the eye, in the world
     * @param localYaw the look's yaw in the ship's frame
     * @param localPitch the look's pitch in the ship's frame
     * @param rotation the camera's world orientation
     * @param shipRotation the ship's render rotation
     */
    public record CameraPose(Vector3d eye, float localYaw, float localPitch, Quaterniond rotation,
            Quaterniond shipRotation) {
    }

    /**
     * Takes the player into the ship's frame, if they are standing over her deck. The server holds
     * a player only over her deck; right after the server moves them (a {@code /tp} off her, say)
     * its word can be a tick or two behind, and boarding somewhere with no deck under them would
     * drop them through her shipyard until it caught up.
     *
     * <p>When the server named the point in her own frame (a turbolift arrival), that point is
     * where they board. The world point the move carried was hers on the tick the server decided
     * it; a ship under way has since carried her deck on past it.
     */
    private static Boarded board(LocalPlayer player, Matrix4dc shipToWorld) {
        Vector3d boarding;
        Optional<ModelPoint> placedAt = PLACEMENT.on(serverShip);
        if (placedAt.isPresent()) {
            ModelPoint placed = placedAt.get();
            boarding = new Vector3d(placed.x(), placed.y(), placed.z());
            Vector3d eye = ShipSpaceMotion.eye(shipToWorld, boarding, player.getEyeHeight());
            switch (PLACEMENT.tick(eye.distance(player.getX(), player.getEyeY(), player.getZ()))) {
                case WAIT -> {
                    return Boarded.WAITING;
                }
                case GIVE_UP -> {
                    LOGGER.info("Issue #513: a placement on ship {} waited {} ticks for her transform and was"
                            + " dropped", serverShip, PlacementBoarding.WAIT_TICKS);
                    return Boarded.NO;
                }
                case BOARD -> {
                    // Check the whole footprint below, including attempts without a placement.
                }
            }
        } else {
            Vector3d worldEye = new Vector3d(player.getX(), player.getEyeY(), player.getZ());
            Vector3d localEye = ShipSpaceMotion.toLocalPoint(shipToWorld, worldEye);
            boarding = new Vector3d(localEye.x(), localEye.y() - player.getEyeHeight(), localEye.z());
        }
        Level level = player.level();
        switch (PLACEMENT.deck(serverShip, deckChunksPresent(level, boarding))) {
            case WAIT -> {
                return Boarded.WAITING;
            }
            case GIVE_UP -> {
                PLACEMENT.spent();
                return Boarded.NO;
            }
            case BOARD -> PLACEMENT.spent();
        }
        for (double lift = 0; lift <= BOARDING_LIFT_LIMIT; lift += 0.125) {
            if (level.noCollision(box(player, boarding.x(), boarding.y() + lift, boarding.z()))) {
                boarding.y += lift;
                break;
            }
        }
        // The server decides who is caught, and close over her; once it holds them, a drop back onto her is still hers.
        if (!overDeck(level, boarding, DeckSupport.reach(true, player.getAbilities().flying, false))) {
            active = false;
            return Boarded.NO;
        }
        ship = serverShip;
        feet.set(boarding);
        feetOld.set(feet);
        groundedY = feet.y();
        Matrix4d worldToShip = new Matrix4d(shipToWorld).invert();
        Vec3 delta = player.getDeltaMovement();
        worldToShip.transformDirection(new Vector3d(delta.x, delta.y, delta.z), velocity);
        ShipSpaceMotion.YawPitch local = ShipSpaceMotion.toLocal(shipToWorld,
                new ShipSpaceMotion.YawPitch(player.getYRot(), player.getXRot()));
        yaw = local.yawDegrees();
        pitch = local.pitchDegrees();
        onGround = false;
        EFFECTS.reset();
        jumpCooldown = 0;
        active = true;
        PLACEMENT.forget();
        boardings++;
        return Boarded.YES;
    }

    /** What one boarding attempt did. */
    private enum Boarded { YES, NO, WAITING }

    private static boolean overDeck(Level level, Vector3d localFeet, double reach) {
        ModelPoint point = new ModelPoint(localFeet.x(), localFeet.y(), localFeet.z());
        BlockRegion region = DeckSupport.searchRegion(point, reach);
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int z = region.min().z(); z <= region.max().z(); z++) {
                if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
                    continue;
                }
                for (int y = region.max().y(); y >= region.min().y(); y--) {
                    BlockCell cell = new BlockCell(x, y, z);
                    BlockPos pos = new BlockPos(x, y, z);
                    // Same empty-context native query as the server adapter; no server adapter dependency.
                    for (AABB box : level.getBlockState(pos).getCollisionShape(level, pos).toAabbs()) {
                        BlockCollisionBox shape = new BlockCollisionBox(box.minX, box.minY, box.minZ,
                                box.maxX, box.maxY, box.maxZ);
                        if (DeckSupport.supports(point, cell, shape, reach)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean deckChunksPresent(Level level, Vector3d localFeet) {
        BlockRegion region = DeckSupport.searchRegion(new ModelPoint(localFeet.x(), localFeet.y(), localFeet.z()));
        for (int x = region.min().x() >> 4; x <= region.max().x() >> 4; x++) {
            for (int z = region.min().z() >> 4; z <= region.max().z() >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void release(LocalPlayer player, String cause) {
        active = false;
        cameraPlaced = false;
        POSE_PACE.reset();
        releases++;
        lastRelease = String.format(java.util.Locale.ROOT, "%s from ship %d at feet (%.2f, %.2f, %.2f)", cause, ship,
                feet.x(), feet.y(), feet.z());
        LOGGER.info("Issue #513: the local player was let go: {}", lastRelease);
        Optional<Matrix4dc> transform = ClientShips.engine().tickShipToWorld(player.level(), ship);
        if (transform.isEmpty()) {
            // No hull to read a velocity from: they leave with what they had, never with a teleport's step.
            if (player.getDeltaMovement().length() > MAX_CARRIED_PER_TICK) {
                player.setDeltaMovement(0, 0, 0);
            }
            return;
        }
        Vector3d world = transform.get().transformDirection(new Vector3d(velocity), new Vector3d());
        // Over her deck, Valkyrien Skies goes on carrying them with her hull, so the hull's own
        // velocity is not theirs to keep as well: handing it over too would count her motion twice and
        // fling them along the deck at her speed. Only off her deck do they leave with it.
        if (!overDeck(player.level(), feet, DECK_SEARCH_CELLS)) {
            Optional<Vector3d> carried = ClientShips.engine().worldVelocityAt(player.level(), ship,
                    player.getX(), player.getEyeY(), player.getZ());
            carried.ifPresent(perSecond -> world.add(perSecond.x() / 20.0, perSecond.y() / 20.0,
                    perSecond.z() / 20.0));
        }
        player.setDeltaMovement(world.x(), world.y(), world.z());
    }

    private static void simulate(LocalPlayer player, Level level, Vec3 input) {
        feetOld.set(feet);
        boolean flying = player.getAbilities().flying;
        BlockState below = level.getBlockState(BlockPos.containing(feet.x(), feet.y() - 0.5000001, feet.z()));
        float slipperiness = onGround ? below.getBlock().getFriction() : 1.0f;
        // Vanilla's split: the block's own friction sets the walking speed, and that times 0.91 damps.
        float friction = slipperiness * (float) ShipSpaceMotion.GROUND_DAMPING;
        float walk = (float) player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        float speed;
        if (onGround && !flying) {
            speed = (float) ShipSpaceMotion.groundImpulse(walk, slipperiness);
        } else if (flying) {
            speed = player.getAbilities().getFlyingSpeed() * (player.isSprinting() ? 2.0f : 1.0f);
        } else {
            speed = player.isSprinting() ? 0.025999999f : 0.02f;
        }
        velocity.add(ShipSpaceMotion.inputVector(input.x, input.z, speed, yaw));
        if (!player.input.jumping) {
            // Vanilla zeroes its jump delay whenever jump is let go; only a held key repeats slowly.
            jumpCooldown = 0;
        } else if (jumpCooldown > 0) {
            jumpCooldown--;
        }
        if (flying) {
            int climb = (player.input.jumping ? 1 : 0) - (player.input.shiftKeyDown ? 1 : 0);
            velocity.y += climb * player.getAbilities().getFlyingSpeed() * 3.0;
        } else if (player.input.jumping && onGround && jumpCooldown == 0) {
            double jump = 0.42 * EFFECTS.jumpFactor(player, box(player, feet.x(), feet.y(), feet.z()));
            if (player.hasEffect(MobEffects.JUMP)) {
                jump += 0.1 * (player.getEffect(MobEffects.JUMP).getAmplifier() + 1);
            }
            velocity.y = jump;
            if (player.isSprinting()) {
                double radians = Math.toRadians(yaw);
                velocity.add(-Math.sin(radians) * 0.2, 0, Math.cos(radians) * 0.2);
            }
            jumpCooldown = 10;
        }
        boolean climbing = !flying && level.getBlockState(BlockPos.containing(feet.x(), feet.y(), feet.z()))
                .is(BlockTags.CLIMBABLE);
        if (climbing) {
            velocity.x = Mth.clamp(velocity.x, -0.15, 0.15);
            velocity.z = Mth.clamp(velocity.z, -0.15, 0.15);
            velocity.y = Math.max(velocity.y, player.isShiftKeyDown() ? 0.0 : -0.15);
        }
        Vec3 wanted = new Vec3(velocity.x, velocity.y, velocity.z);
        Optional<Vec3> caught = CrewDeckEffects.caught(player);
        if (caught.isPresent()) {
            wanted = wanted.multiply(caught.get());
            velocity.zero();
        }
        AABB box = box(player, feet.x(), feet.y(), feet.z());
        ShipSpaceObstacles obstacles = CrewDeckCollision.around(player, ship, box, obstacleReach(wanted.length()));
        if (!obstacles.isEmpty()) {
            // Her flight may have carried them into a rock since the last tick: her own blocks still hold.
            Vector3d out = obstacles.pushOut(CrewDeckCollision.body(box), PUSHED_PER_TICK);
            Vec3 pushed = collide(level, box, new Vec3(out.x, out.y, out.z), false);
            feet.add(pushed.x, pushed.y, pushed.z);
            box = box.move(pushed);
        }
        if (!flying && wanted.y <= 0.0 && onGround && player.isShiftKeyDown()) {
            wanted = backOffFromEdge(level, box, wanted, obstacles);
        }
        CrewDeckCollision.Moved result = CrewDeckCollision.move(level, box, wanted, onGround, obstacles);
        Vec3 moved = result.step();
        boolean blockedX = !Mth.equal(wanted.x, moved.x);
        boolean blockedZ = !Mth.equal(wanted.z, moved.z);
        boolean blockedY = wanted.y != moved.y;
        feet.add(moved.x, moved.y, moved.z);
        onGround = result.grounded();
        player.horizontalCollision = blockedX || blockedZ;
        player.verticalCollision = blockedY;
        player.verticalCollisionBelow = onGround;
        if (result.turnedAside()) {
            // A face at any angle stops only the motion into it, as Valkyrien Skies has it for the crew it carries.
            Vector3d back = new Vector3d(moved.x - wanted.x, 0, moved.z - wanted.z);
            if (back.lengthSquared() > 1e-6) {
                back.normalize();
                velocity.fma(-back.dot(velocity), back);
            }
        } else {
            if (blockedX) {
                velocity.x = 0;
            }
            if (blockedZ) {
                velocity.z = 0;
            }
        }
        Vec3 after = EFFECTS.afterStep(player, box.move(moved), new Vec3(velocity.x, velocity.y, velocity.z), moved,
                blockedY, onGround);
        velocity.set(after.x, after.y, after.z);
        if (climbing && (player.horizontalCollision || player.input.jumping)) {
            velocity.y = 0.2;
        }
        if (flying) {
            velocity.y *= 0.6;
            velocity.x *= 0.91;
            velocity.z *= 0.91;
        } else {
            double gravity = player.hasEffect(MobEffects.SLOW_FALLING) && velocity.y <= 0 ? 0.01 : 0.08;
            velocity.y = (velocity.y - gravity) * 0.98;
            velocity.x *= friction;
            velocity.z *= friction;
        }
    }

    /**
     * Vanilla's sneak at an edge ({@code Player.maybeBackOffFromEdge}), in the ship's frame: a
     * crouching player's step is cut back, 0.05 at a time, until a step's worth below it is not
     * empty. On an open hull in vacuum, a step off is fatal.
     */
    static Vec3 backOffFromEdge(Level level, AABB box, Vec3 movement, ShipSpaceObstacles obstacles) {
        double step = 0.05;
        double x = movement.x;
        double z = movement.z;
        while (x != 0.0 && CrewDeckCollision.clear(level, box.move(x, -STEP_HEIGHT, 0.0), obstacles)) {
            x = x < step && x >= -step ? 0.0 : x > 0.0 ? x - step : x + step;
        }
        while (z != 0.0 && CrewDeckCollision.clear(level, box.move(0.0, -STEP_HEIGHT, z), obstacles)) {
            z = z < step && z >= -step ? 0.0 : z > 0.0 ? z - step : z + step;
        }
        while (x != 0.0 && z != 0.0
                && CrewDeckCollision.clear(level, box.move(x, -STEP_HEIGHT, z), obstacles)) {
            x = x < step && x >= -step ? 0.0 : x > 0.0 ? x - step : x + step;
            z = z < step && z >= -step ? 0.0 : z > 0.0 ? z - step : z + step;
        }
        return new Vec3(x, movement.y, z);
    }

    /**
     * Minecraft's own collision, including its step up onto a stair or slab, run against the ship's
     * blocks where they are stored: unrotated, in her shipyard. What is not hers is {@link CrewDeckCollision}'s.
     */
    static Vec3 collide(Level level, AABB box, Vec3 movement, boolean grounded) {
        Vec3 moved = movement.lengthSqr() == 0.0
                ? movement
                : Entity.collideBoundingBox(null, movement, box, level, List.of());
        boolean blockedX = movement.x != moved.x;
        boolean blockedZ = movement.z != moved.z;
        boolean landing = grounded || (movement.y != moved.y && movement.y < 0.0);
        if (!landing || !(blockedX || blockedZ)) {
            return moved;
        }
        Vec3 stepped = Entity.collideBoundingBox(null, new Vec3(movement.x, STEP_HEIGHT, movement.z), box, level,
                List.of());
        Vec3 lifted = Entity.collideBoundingBox(null, new Vec3(0.0, STEP_HEIGHT, 0.0),
                box.expandTowards(movement.x, 0.0, movement.z), level, List.of());
        if (lifted.y < STEP_HEIGHT) {
            Vec3 across = Entity.collideBoundingBox(null, new Vec3(movement.x, 0.0, movement.z), box.move(lifted),
                    level, List.of()).add(lifted);
            if (across.horizontalDistanceSqr() > stepped.horizontalDistanceSqr()) {
                stepped = across;
            }
        }
        if (stepped.horizontalDistanceSqr() > moved.horizontalDistanceSqr()) {
            return stepped.add(Entity.collideBoundingBox(null, new Vec3(0.0, -stepped.y + movement.y, 0.0),
                    box.move(stepped), level, List.of()));
        }
        return moved;
    }

    static double obstacleReach(double distance) {
        // One obstacle query covers the initial push out of a rock and the following step.
        return distance + PUSHED_PER_TICK + STEP_HEIGHT;
    }

    private static AABB box(LocalPlayer player, double x, double y, double z) {
        double half = player.getBbWidth() / 2.0;
        return new AABB(x - half, y, z - half, x + half, y + player.getBbHeight(), z + half);
    }

    /**
     * Puts the entity where the held player really is: its eye on the ship's up from their feet,
     * its position the world point below that eye, and its look the world direction of theirs.
     */
    private static void place(LocalPlayer player, Matrix4dc shipToWorld) {
        Vector3d eye = ShipSpaceMotion.eye(shipToWorld, feet, player.getEyeHeight());
        double x = eye.x();
        double y = eye.y() - player.getEyeHeight();
        double z = eye.z();
        Vec3 before = player.position();
        player.setPos(x, y, z);
        Vec3 step = new Vec3(x - before.x, y - before.y, z - before.z);
        // A step longer than a hull can fly in a tick is her teleport (a warp move): not motion to keep.
        player.setDeltaMovement(step.length() > MAX_CARRIED_PER_TICK ? Vec3.ZERO : step);
        player.setOnGround(onGround);
        player.resetFallDistance();
        faceWorld(player, shipToWorld);
        player.calculateEntityAnimation(false);
    }

    private static void faceWorld(Entity entity, Matrix4dc shipToWorld) {
        ShipSpaceMotion.YawPitch world = ShipSpaceMotion.toWorld(shipToWorld,
                new ShipSpaceMotion.YawPitch(yaw, pitch));
        float oldYaw = entity.getYRot();
        float oldPitch = entity.getXRot();
        float newYaw = (float) ShipSpaceMotion.unwrapNear(oldYaw, world.yawDegrees());
        float newPitch = (float) Mth.clamp(world.pitchDegrees(), -90.0, 90.0);
        entity.setYRot(newYaw);
        entity.setXRot(newPitch);
        entity.yRotO += newYaw - oldYaw;
        entity.xRotO += newPitch - oldPitch;
        entity.setYHeadRot(newYaw);
    }

}

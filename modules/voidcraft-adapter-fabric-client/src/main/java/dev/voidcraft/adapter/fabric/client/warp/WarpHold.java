package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient.CameraPose;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Keeps her crew's view in her room while a jump moves them. The server moves her and them on one tick, but their new
 * place and hers reach the client some frames apart, and for those frames the camera would stand in empty space
 * thousands of metres from her: no room about them, and a viewscreen with nobody near enough to draw its picture for.
 * So the last place they looked from, kept in her own frame, is held until the two agree again.
 *
 * <p>Only the picture is held, only round a warp, and never for longer than {@link #LONGEST_NANOS}. Render thread only.
 */
public final class WarpHold {

    private static final long LONGEST_NANOS = 2_000_000_000L;
    /** How long after her last tick under way a move still counts as the warp's. */
    private static final long WARP_NANOS = 3_000_000_000L;

    private static long ship = -1;
    private static Vector3d eye;
    private static Quaterniond look;
    private static float yaw;
    private static float pitch;
    private static boolean turned;
    private static long seen;
    private static long warped;
    /** When she last went into the corridor or out of it. */
    private static long moved;
    private static boolean corridor;
    private static final long BLINK_NANOS = 1_500_000_000L;
    private static final int MOST_SCREENS = 256;
    /** When each viewscreen, by its place, last had its picture. */
    private static final java.util.Map<dev.voidcraft.model.space.BlockCell, Long> PICTURED = new java.util.HashMap<>();
    private static Vec3 held;
    private static long rides = -1;
    private static long rode;
    private static Quaterniond heldTurn;

    private WarpHold() {
    }

    /** Forgets everything: a new world, or none. */
    static void forget() {
        ship = -1;
        rides = -1;
        held = null;
        heldTurn = null;
        warped = 0;
        moved = 0;
        PICTURED.clear();
        corridor = false;
    }

    /**
     * Remembers where this frame's camera stands in her, or gives back where it last stood when a jump has parted them.
     *
     * @param entity the camera entity
     * @param at the camera's place this frame
     * @param localYaw its yaw
     * @param localPitch its pitch
     * @param rotation its world orientation
     * @param shipTurn her rotation, when the camera was placed in her frame
     * @return the place to hold, empty when the camera is where it should be
     */
    public static Optional<CameraPose> frame(Entity entity, Vec3 at, float localYaw, float localPitch,
            Quaterniond rotation, Optional<Quaterniond> shipTurn) {
        held = null;
        heldTurn = null;
        Level level = entity.level();
        if (!level.dimension().equals(SpaceDimension.LEVEL)) {
            ship = -1;
            return Optional.empty();
        }
        long now = System.nanoTime();
        boolean warping = warping(now);
        Optional<Long> carrying = VsClientShipTransforms.shipCarrying(entity);
        if (carrying.isPresent()) {
            Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(level, carrying.get());
            if (toWorld.isPresent() && !parted(toWorld.get(), carrying.get(), level, at)) {
                ship = carrying.get();
                eye = toWorld.get().invert(new Matrix4d()).transformPosition(new Vector3d(at.x, at.y, at.z));
                look = turn(toWorld.get()).conjugate().mul(rotation);
                yaw = localYaw;
                pitch = localPitch;
                turned = shipTurn.isPresent();
                seen = now;
                return Optional.empty();
            }
        }
        if (ship < 0 || now - seen > LONGEST_NANOS || !warping) {
            return Optional.empty();
        }
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(level, ship);
        if (toWorld.isEmpty() || !parted(toWorld.get(), ship, level, at)) {
            return Optional.empty();
        }
        Vector3d back = toWorld.get().transformPosition(new Vector3d(eye));
        Quaterniond hers = turn(toWorld.get());
        held = new Vec3(back.x, back.y, back.z);
        heldTurn = turned ? hers : null;
        return Optional.of(new CameraPose(back, yaw, pitch, new Quaterniond(hers).mul(look), hers));
    }

    /** Whether a move now can be the warp's: she is under way, or was a moment ago. */
    private static boolean warping(long now) {
        Warp.State state = WarpClient.visuals().current().state();
        if (state == Warp.State.ENGAGING || state == Warp.State.TRANSIT || state == Warp.State.DROPPING_OUT
                || state == Warp.State.ARRIVING) {
            warped = now;
        }
        if (corridor != (state == Warp.State.TRANSIT)) {
            corridor = !corridor;
            moved = now;
        }
        return warped != 0 && now - warped <= WARP_NANOS;
    }

    private static boolean parted(Matrix4dc toWorld, long id, Level level, Vec3 at) {
        return VsClientShipTransforms.blockExtent(level, id).map(box -> {
            Vector3d middle = toWorld.transformPosition(new Vector3d((box.min().x() + box.max().x() + 1) / 2.0,
                    (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0));
            return middle.distance(at.x, at.y, at.z) > VsClientDragGuard.TELEPORT_METRES;
        }).orElse(false);
    }

    private static Quaterniond turn(Matrix4dc toWorld) {
        return toWorld.getNormalizedRotation(new Quaterniond());
    }

    /** @return where the camera is held this frame, empty when it is not */
    public static Optional<Vec3> place() {
        return Optional.ofNullable(held);
    }

    /** @return her rotation, which the view must be turned by while it is held in her frame */
    public static Optional<Quaterniond> viewShipRotation() {
        return Optional.ofNullable(heldTurn);
    }

    /**
     * A viewscreen's signal, without the blink a jump gives it. Her power is solved afresh where she comes out, and for
     * a few ticks no solve has served her cameras yet, so the server says they have none. A screen that had its picture
     * a moment before the jump keeps it over that moment; one that was dark already stays dark.
     *
     * @param screen which viewscreen, by its place
     * @param said what the server says
     * @return what the screen shows
     */
    public static ViewscreenSignalState signal(dev.voidcraft.model.space.BlockCell screen, ViewscreenSignalState said) {
        long now = System.nanoTime();
        if (said == ViewscreenSignalState.LIVE || said == ViewscreenSignalState.DEGRADED) {
            if (PICTURED.size() > MOST_SCREENS) {
                PICTURED.clear();
            }
            PICTURED.put(screen, now);
            return said;
        }
        warping(now);
        Long pictured = PICTURED.get(screen);
        return said == ViewscreenSignalState.UNPOWERED && moved != 0 && now - moved < BLINK_NANOS && pictured != null
                && now - pictured < BLINK_NANOS ? ViewscreenSignalState.LIVE : said;
    }

    /** The camera is somewhere else this frame (the Warp camera, a chase view): nothing is held. */
    public static void elsewhere() {
        held = null;
        heldTurn = null;
    }

    /**
     * @param player the local player
     * @return the ship they are aboard: the one the Warp camera watches while it is open (it belongs to her until it
     *     closes, live finding 2026-12-29); else the one carrying them, which is still the last one while a jump has
     *     parted them from her, and while they are in her bubble from her arming to her arrival
     */
    static Optional<Long> aboard(Entity player) {
        long now = System.nanoTime();
        Optional<Long> carrying = VsClientShipTransforms.shipCarrying(player);
        if (carrying.isPresent()) {
            rides = carrying.get();
            rode = now;
        }
        long watched = WarpCamera.ship();
        if (watched >= 0) {
            return Optional.of(watched);
        }
        if (carrying.isPresent()) {
            return carrying;
        }
        boolean warping = warping(now);
        boolean parted = rides >= 0 && now - rode <= LONGEST_NANOS && warping
                && VsClientShipTransforms.renderShipToWorld(player.level(), rides)
                        .map(toWorld -> parted(toWorld, rides, player.level(), player.position())).orElse(false);
        // A player off her deck in her bubble (jumping, flying over her, her gravity let go) goes with her: aboard from
        // her arming, not only once she is under way, or the Warp camera and her picture blink while she charges.
        return parted || rides >= 0 && (warping || spinningUp()) && inBubble(player) ? Optional.of(rides)
                : Optional.empty();
    }

    /** Whether her drive is arming, charging or ready: the server takes whoever is in her bubble when she goes. */
    private static boolean spinningUp() {
        Warp.State state = WarpClient.visuals().current().state();
        return state == Warp.State.VALIDATING || state == Warp.State.CHARGING || state == Warp.State.READY;
    }

    /** How far past her hull the server's bubble takes people along, metres; twice it over her. */
    private static final int BUBBLE_MARGIN = 4;

    /**
     * Whether they are still inside her bubble, though nothing carries them: jumping, flying about over her decks, or
     * where her gravity has failed. The same bounds as the server's, which decides who goes with her.
     */
    private static boolean inBubble(Entity player) {
        return pastBubble(player) <= 0;
    }

    /**
     * @param player the local player
     * @return how far past the bubble of the ship they ride or last rode they are, metres, in her frame: 0 inside it,
     *     unbounded when the client cannot tell (no such ship, or she is not loaded here)
     */
    static double pastBubble(Entity player) {
        return pastBubble(player, rides);
    }

    /**
     * @param player the local player
     * @param ship a ship's client id, -1 for none
     * @return how far past her bubble they are, metres, in her frame: 0 inside it, unbounded when the client cannot
     *     tell (no such ship, or she is not loaded here)
     */
    static double pastBubble(Entity player, long ship) {
        if (ship < 0) {
            return Double.POSITIVE_INFINITY;
        }
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.tickShipToWorld(player.level(), ship);
        var extent = VsClientShipTransforms.blockExtent(player.level(), ship);
        if (toWorld.isEmpty() || extent.isEmpty()) {
            return Double.POSITIVE_INFINITY;
        }
        Vector3d p = toWorld.get().invert(new Matrix4d()).transformPosition(new Vector3d(player.getX(), player.getY(),
                player.getZ()));
        var min = extent.get().min();
        var max = extent.get().max();
        double dx = Math.max(0, Math.max(min.x() - BUBBLE_MARGIN - p.x, p.x - (max.x() + 1 + BUBBLE_MARGIN)));
        double dy = Math.max(0, Math.max(min.y() - BUBBLE_MARGIN - p.y, p.y - (max.y() + 1 + 2 * BUBBLE_MARGIN)));
        double dz = Math.max(0, Math.max(min.z() - BUBBLE_MARGIN - p.z, p.z - (max.z() + 1 + BUBBLE_MARGIN)));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** @return the hull they are aboard, or were last aboard, where she is now; empty when she is not loaded */
    static Optional<WarpHull> ridden(Level level) {
        return level == null || rides < 0 ? Optional.empty() : WarpHull.of(level, rides, true);
    }

    /** @return the ship they were last aboard, -1 for none */
    static long riddenShip() {
        return rides;
    }
}

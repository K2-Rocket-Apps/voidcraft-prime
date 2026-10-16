package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * Carries each drawn body smoothly from one sky to the next (ADR-0126 D5). Presentation only.
 *
 * <p>The server sends a new sky every couple of seconds, or after 32 m of travel. A planet the size
 * Voidcraft now draws it, moving at orbital speed, would visibly jump at each one. Rather than ask the
 * server for velocities, which would disclose motion, the client glides each body from where it is
 * drawn now to where the new sky puts it over {@link #GLIDE_SECONDS}. Nothing reads these values back:
 * they decide where a picture is drawn, never where anything is.
 *
 * <p>A body seen for the first time, or after it has been gone longer than {@link #FORGET_SECONDS},
 * appears where the sky says, without gliding in from somewhere stale.
 */
public final class SkySmoother {

    /** How long a glide takes: about the server's refresh interval, so motion looks continuous. */
    public static final double GLIDE_SECONDS = 2.0;

    /** A body unseen this long is forgotten. */
    public static final double FORGET_SECONDS = 6.0;

    /** A change of direction this large (about 17 degrees) is a jump, not motion: it is not glided. */
    public static final double SNAP_RADIANS = 0.3;

    /**
     * Where a body is drawn now.
     *
     * @param direction the unit direction
     * @param angularRadius the apparent radius
     */
    public record Pose(WorldVector direction, double angularRadius) {
    }

    private static final class Track {
        WorldVector fromDirection;
        double fromRadius;
        WorldVector toDirection;
        double toRadius;
        double startedAt;
        double lastSeen;
    }

    private final Map<CelestialKey, Track> tracks = new HashMap<>();

    /**
     * @param key the body
     * @param target where the latest sky puts it
     * @param targetRadius how big the latest sky says it looks
     * @param now the client's clock, in seconds
     * @return where to draw it
     */
    public Pose pose(CelestialKey key, WorldVector target, double targetRadius, double now) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(target, "target");
        Track track = tracks.get(key);
        if (track == null || now - track.lastSeen > FORGET_SECONDS || now < track.startedAt) {
            track = new Track();
            track.fromDirection = target;
            track.toDirection = target;
            track.fromRadius = targetRadius;
            track.toRadius = targetRadius;
            track.startedAt = now;
            tracks.put(key, track);
        } else if (!target.equals(track.toDirection) || targetRadius != track.toRadius) {
            Pose current = blend(track, now);
            double jump = Math.acos(Math.max(-1.0, Math.min(1.0, current.direction().dot(target))));
            boolean snap = jump > SNAP_RADIANS || targetRadius > current.angularRadius() * 1.5
                    || targetRadius < current.angularRadius() / 1.5;
            track.fromDirection = snap ? target : current.direction();
            track.fromRadius = snap ? targetRadius : current.angularRadius();
            track.toDirection = target;
            track.toRadius = targetRadius;
            track.startedAt = now;
        }
        track.lastSeen = now;
        return blend(track, now);
    }

    /**
     * Forget bodies not asked about recently.
     *
     * @param now the client's clock, in seconds
     */
    public void prune(double now) {
        Iterator<Track> each = tracks.values().iterator();
        while (each.hasNext()) {
            if (now - each.next().lastSeen > FORGET_SECONDS) {
                each.remove();
            }
        }
    }

    /** Forget everything: a new world, a new dimension. */
    public void clear() {
        tracks.clear();
    }

    /** @return how many bodies are being tracked */
    public int size() {
        return tracks.size();
    }

    private static Pose blend(Track track, double now) {
        double t = Math.max(0.0, Math.min(1.0, (now - track.startedAt) / GLIDE_SECONDS));
        // Smoothstep: no kink where one glide hands over to the next.
        double s = t * t * (3.0 - 2.0 * t);
        WorldVector a = track.fromDirection;
        WorldVector b = track.toDirection;
        double x = a.x() + (b.x() - a.x()) * s;
        double y = a.y() + (b.y() - a.y()) * s;
        double z = a.z() + (b.z() - a.z()) * s;
        double length = Math.sqrt(x * x + y * y + z * z);
        WorldVector direction = length > 1.0e-9 ? new WorldVector(x / length, y / length, z / length) : b;
        double radius = track.fromRadius + (track.toRadius - track.fromRadius) * s;
        return new Pose(direction, radius);
    }
}

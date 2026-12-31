package dev.voidcraft.bootstrap.farhull;

import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #999's far-ship gallery: an Endeavour at 1 km and 4 km, a Tempest at 3 km and 10 km and a Cosco at 8 km along
 * the player's heading, each a little to one side so none hides another, built one after another by the ordinary
 * ship spawn ({@code /voidcraftdev ship spawned} lists them, {@code ship despawn all} takes them away). It is a
 * developer fixture for judging the far hulls by eye; it decides nothing the far-hull service does.
 *
 * <p>Once every ship has stood or failed it logs one plain line, {@code far-ship gallery: done, 5 of 5 stand}, naming
 * each ship that does not stand and why ({@link #finished}), so a live script waits for that and not for a fixed time.
 */
public final class FarHullGallery {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/far-hull");
    /** How long one ship may wait for the one before it to finish building, in ticks (ten minutes). */
    static final int WAIT_TICKS = 12_000;

    /** One ship of the gallery. */
    record Place(String kind, double metres, double sideways) { }

    /** The gallery, nearest first so the first to stand is the first to judge. */
    static final List<Place> PLACES = List.of(
            new Place("endeavour", 1_000, 80),
            new Place("tempest", 3_000, -300),
            new Place("endeavour", 4_000, 400),
            new Place("cosco", 8_000, -900),
            new Place("tempest", 10_000, 1_200));

    /** What the gallery asks of the ship spawn service. */
    public interface Spawns {
        /**
         * Starts one ship.
         *
         * @return her spawn number
         * @throws DevCommandException when it refuses, for instance because the one before is still being built
         */
        int start(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player);

        /**
         * What became of one spawn.
         *
         * @param number her spawn number
         * @return empty while she is still being built; then whether she stands and, when she does not, why
         */
        Optional<Standing> standing(int number);
    }

    /**
     * How one spawn ended.
     *
     * @param stands whether she stands, built
     * @param why why not, as the spawn service said it; empty when she stands
     */
    public record Standing(boolean stands, String why) { }

    private record Pending(Place place, DimensionKey dimension, WorldPoint origin, float yaw, UUID player) { }

    /** A ship the gallery started, and her spawn number. */
    private record Started(Place place, int number) { }

    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private final List<Started> started = new ArrayList<>();
    private final List<String> neverStarted = new ArrayList<>();
    private int queued;
    private long waited;
    private String last = "none";
    private Optional<String> finished = Optional.empty();

    /**
     * Where each ship of the gallery stands.
     *
     * @param eye where the player stands
     * @param yawDegrees the player's heading, Minecraft's yaw (0 faces +z, 90 faces -x)
     * (each at the player's height: in space that is where she stands, on a planet the spawn's survey finds ground)
     * @return the gallery's origins, in {@link #PLACES}' order
     */
    static List<WorldPoint> origins(WorldPoint eye, float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        List<WorldPoint> origins = new ArrayList<>();
        for (Place place : PLACES) {
            double x = eye.x() + fx * place.metres() - fz * place.sideways();
            double z = eye.z() + fz * place.metres() + fx * place.sideways();
            origins.add(new WorldPoint(x, eye.y(), z));
        }
        return origins;
    }

    /**
     * Queues the gallery.
     *
     * @param dimension the player's dimension
     * @param eye where the player stands
     * @param yawDegrees the player's heading
     * @param player the player
     * @return what to tell them
     */
    public List<String> start(DimensionKey dimension, WorldPoint eye, float yawDegrees, UUID player) {
        if (building()) {
            return List.of("the far-ship gallery is still being built: " + pending.size() + " to start, "
                    + started.size() + " started, last: " + last);
        }
        started.clear();
        neverStarted.clear();
        finished = Optional.empty();
        queued = PLACES.size();
        List<WorldPoint> origins = origins(eye, yawDegrees);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < PLACES.size(); i++) {
            Place place = PLACES.get(i);
            WorldPoint origin = origins.get(i);
            pending.add(new Pending(place, dimension, origin, yawDegrees, player));
            lines.add(String.format(Locale.ROOT, "  %s at %.0f m (%.0f, %.0f, %.0f)", place.kind(), place.metres(),
                    origin.x(), origin.y(), origin.z()));
        }
        lines.add(0, "far-ship gallery queued in " + dimension + ", built one at a time (a Cosco takes minutes);"
                + " /voidcraftdev farhull shows what is sent, /voidcraftdev ship despawn all clears it:");
        waited = 0;
        return lines;
    }

    /**
     * Starts the next ship when the spawn service will take it, and once every ship has been started and none is
     * still being built, says how the gallery ended ({@link #finished}).
     *
     * @param spawns the spawn service
     */
    public void tick(Spawns spawns) {
        if (!building() || ++waited % 20 != 0) {
            return;
        }
        Pending next = pending.peek();
        if (next == null) {
            settle(spawns);
            return;
        }
        try {
            int number = spawns.start(next.place().kind(), next.dimension(), next.origin(), next.yaw(),
                    Optional.of(next.player()));
            started.add(new Started(next.place(), number));
            last = next.place().kind() + ": spawned ship " + number;
            LOGGER.info("far-ship gallery: {}", last);
            pending.poll();
            waited = 0;
        } catch (DevCommandException busy) {
            last = next.place().kind() + " waiting: " + busy.getMessage();
            if (waited > WAIT_TICKS) {
                LOGGER.warn("far-ship gallery stopped: {}", last);
                pending.forEach(left -> neverStarted.add(name(left.place()) + " (never started: "
                        + busy.getMessage() + ")"));
                pending.clear();
            }
        }
    }

    /**
     * Once every ship has been started (or the gallery gave up starting the rest) and none is still being built, logs
     * and keeps the one line a live script waits for: how many of the gallery stand, and every one that does not, by
     * name, with what the spawn service said of it.
     */
    private void settle(Spawns spawns) {
        List<String> failed = new ArrayList<>();
        int standing = 0;
        for (Started each : started) {
            Optional<Standing> state = spawns.standing(each.number());
            if (state.isEmpty()) {
                return;
            }
            if (state.orElseThrow().stands()) {
                standing++;
            } else {
                failed.add(name(each.place()) + " (" + state.orElseThrow().why() + ")");
            }
        }
        failed.addAll(neverStarted);
        String line = "far-ship gallery: done, " + standing + " of " + queued + " stand"
                + (failed.isEmpty() ? "" : "; failed: " + String.join("; ", failed));
        finished = Optional.of(line);
        if (failed.isEmpty()) {
            LOGGER.info(line);
        } else {
            LOGGER.warn(line);
        }
    }

    /** @return whether the gallery has ships still to start or still being built */
    public boolean building() {
        return queued > 0 && finished.isEmpty();
    }

    /**
     * @return the one line the gallery logged when every ship it started had stood or failed, such as
     *     {@code far-ship gallery: done, 5 of 5 stand}; empty before then
     */
    public Optional<String> finished() {
        return finished;
    }

    /** @return how many ships are still to be started */
    public int remaining() {
        return pending.size();
    }

    private static String name(Place place) {
        return String.format(Locale.ROOT, "%s at %.0f m", place.kind(), place.metres());
    }
}

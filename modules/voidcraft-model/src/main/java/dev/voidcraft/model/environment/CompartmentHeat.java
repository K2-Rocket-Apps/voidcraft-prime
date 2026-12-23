package dev.voidcraft.model.environment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * One ship's room temperatures, stepped on the existing compartment topology rather than by block.
 *
 * <p>Each room approaches the temperature behind the hull with a time constant scaled by its volume
 * per boundary face, so a closet on the skin heats before a great hall; a breached room is exposed
 * to the hull's own temperature, uncooled, and four times quicker. Open connections then share heat
 * between their rooms. At most {@link #MAX_ROOMS} of the largest rooms and {@link #MAX_DOORS}
 * connections are stepped. Nothing is saved: after a restart rooms start from the ship's interior
 * temperature.
 */
public final class CompartmentHeat {

    /** Rooms kept per ship. */
    public static final int MAX_ROOMS = 64;
    /** Open connections stepped per ship. */
    public static final int MAX_DOORS = 256;

    /**
     * @param id the compartment
     * @param volume cells
     * @param boundaryFaces faces of its boundary
     * @param breached whether it is open to the outside
     */
    public record Room(long id, int volume, int boundaryFaces, boolean breached) {
    }

    /**
     * An open connection between two rooms.
     *
     * @param first one room
     * @param second the other
     */
    public record Door(long first, long second) {
    }

    private final Map<Long, Double> celsius = new HashMap<>();
    private double mean = Double.NaN;

    /**
     * Steps every room.
     *
     * @param rooms the published rooms
     * @param doors open connections between them
     * @param start the temperature a room not seen before starts at
     * @param target the temperature behind the hull
     * @param seconds the interval
     * @param timeConstant seconds for a room with one cell of volume per face
     */
    public void step(List<Room> rooms, List<Door> doors, double start, double target, double seconds,
            double timeConstant) {
        step(rooms, doors, start, target, target, seconds, timeConstant);
    }

    /**
     * As {@link #step(List, List, double, double, double, double)}, where the cooling loops hold sealed rooms
     * below what a breached room, open to the outside, settles to.
     *
     * @param rooms the published rooms
     * @param doors open connections between them
     * @param start the temperature a room not seen before starts at
     * @param target the temperature a sealed room settles to
     * @param exposed the temperature a breached room settles to
     * @param seconds the interval
     * @param timeConstant seconds for a room with one cell of volume per face
     */
    public void step(List<Room> rooms, List<Door> doors, double start, double target, double exposed,
            double seconds, double timeConstant) {
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(doors, "doors");
        List<Room> kept = new ArrayList<>(rooms);
        kept.sort(Comparator.comparingInt(Room::volume).reversed().thenComparingLong(Room::id));
        if (kept.size() > MAX_ROOMS) {
            kept = kept.subList(0, MAX_ROOMS);
        }
        Map<Long, Double> next = new HashMap<>();
        for (Room room : kept) {
            double now = celsius.getOrDefault(room.id(), start);
            double ratio = Math.max(0.25, Math.min(4.0, (double) room.volume() / Math.max(1, room.boundaryFaces())));
            double tau = timeConstant * ratio / (room.breached() ? 4.0 : 1.0);
            double settles = room.breached() ? exposed : target;
            next.put(room.id(), now + (settles - now) * (1.0 - Math.exp(-seconds / tau)));
        }
        double share = 1.0 - Math.exp(-seconds / timeConstant);
        int stepped = 0;
        for (Door door : doors) {
            Double a = next.get(door.first());
            Double b = next.get(door.second());
            if (a == null || b == null || stepped++ >= MAX_DOORS) {
                continue;
            }
            double toward = (b - a) / 2.0 * share;
            next.put(door.first(), a + toward);
            next.put(door.second(), b - toward);
        }
        celsius.clear();
        celsius.putAll(next);
        double heated = 0.0;
        long cells = 0;
        for (Room room : kept) {
            long volume = Math.max(1, room.volume());
            heated += next.get(room.id()) * volume;
            cells += volume;
        }
        mean = cells == 0 ? Double.NaN : heated / cells;
    }

    /** The volume-weighted temperature of the stepped rooms, which is the ship's interior; empty with no rooms. */
    public OptionalDouble meanRoom() {
        return Double.isNaN(mean) ? OptionalDouble.empty() : OptionalDouble.of(mean);
    }

    /**
     * @param id a compartment
     * @return its temperature, NaN when unknown
     */
    public double celsius(long id) {
        return celsius.getOrDefault(id, Double.NaN);
    }

    /** The hottest room, zero when there are none. */
    public double hottest() {
        return hottestRoom().orElse(0.0);
    }

    /** The hottest room, empty when there are none. */
    public OptionalDouble hottestRoom() {
        return celsius.values().stream().mapToDouble(Double::doubleValue).max();
    }

    /** How many rooms are held. */
    public int size() {
        return celsius.size();
    }
}

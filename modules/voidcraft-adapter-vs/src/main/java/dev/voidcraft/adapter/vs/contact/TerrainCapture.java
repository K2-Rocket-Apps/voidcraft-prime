package dev.voidcraft.adapter.vs.contact;

import java.util.List;
import java.util.function.BooleanSupplier;
import org.joml.Vector3dc;

/**
 * One half-open survey. The caller supplies the world and geometry generation
 * and enters advance only from its server tick. No world reference is retained.
 */
public final class TerrainCapture {
    public record Footprint(int minX, int minZ, int maxX, int maxZ) { }

    /**
     * Choose which columns to prefetch for a descending body above a known elevation.
     * This is only a scheduling hint. Drag, steering or rotation can carry the wreck
     * elsewhere. Recheck coverage of the actual sweep before every owned interval.
     */
    public static Footprint descent(Vector3dc position, Vector3dc velocity, double elevation,
            double downwardAcceleration, int radius) {
        double height = position.y() - elevation;
        if (!(position.isFinite() && velocity.isFinite() && velocity.y() < 0 && height > 0
                && Double.isFinite(height) && downwardAcceleration >= 0
                && Double.isFinite(downwardAcceleration) && radius > 0))
            throw new IllegalArgumentException("invalid descent");
        // Rationalize the positive root to avoid cancellation at high speed.
        double speed = Math.hypot(velocity.y(), Math.sqrt(downwardAcceleration) * Math.sqrt(height) * Math.sqrt(2));
        double time = height / (.5 * speed - .5 * velocity.y());
        if (!(time > 0 && Double.isFinite(time))) throw new IllegalArgumentException("invalid flight time");
        int x = column(position.x() + time * velocity.x());
        int z = column(position.z() + time * velocity.z());
        return new Footprint(Math.subtractExact(x, radius), Math.subtractExact(z, radius),
                Math.addExact(x, radius), Math.addExact(z, radius));
    }

    private static int column(double projected) {
        double coordinate = Math.floor(projected);
        if (!(coordinate >= Integer.MIN_VALUE && coordinate <= Integer.MAX_VALUE))
            throw new IllegalArgumentException("invalid projected column");
        return (int) coordinate;
    }

    public interface Source {
        /** Acquire a resident column without loading it. Rechecked on every resume. */
        boolean resident(int x, int z);

        /** True only for a resident, verified all-air 16-block section containing this cell. */
        default boolean emptySection(int x, int y, int z) { return false; }

        /** A null cell means verified empty space, never an unavailable measurement. */
        ContactMaterial.Cell read(int x, int y, int z);
    }

    private final int minX, minY, maxX, maxY, maxZ;
    private final long generation;
    private Thread owner;
    private TerrainBuild.Stock stock;
    private int x, y, z;
    private boolean closed, active;

    public TerrainCapture(int x, int y, int z, int maxX, int maxY, int maxZ, long generation) {
        if (maxX <= x || maxY <= y || maxZ <= z) throw new IllegalArgumentException("empty survey");
        Math.multiplyExact(Math.multiplyExact(Math.subtractExact(maxX, x), Math.subtractExact(maxY, y)),
                Math.subtractExact(maxZ, z));
        this.minX = this.x = x;
        this.minY = this.y = y;
        this.z = z;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.generation = generation;
    }

    private void check(long current) {
        if (active || closed || owner != Thread.currentThread()) throw new IllegalStateException("inactive survey");
        if (current != generation) {
            closed = true;
            stock = null;
            throw new IllegalStateException("stale survey");
        }
    }

    /** Air and empty columns also consume the caller's allowance. */
    public boolean advance(long current, Source source, BooleanSupplier permits) {
        if (owner == null) {
            owner = Thread.currentThread();
            stock = new TerrainBuild.Stock();
        }
        check(current);
        active = true;
        boolean acquired = false;
        int sectionEnd = y;
        try {
            while (z < maxZ) {
                if (!permits.getAsBoolean()) return false;
                if (!acquired && !source.resident(x, z)) return false;
                acquired = true;
                if (y == sectionEnd) {
                    sectionEnd = (int) Math.min(maxY, (long) (y | 15) + 1);
                    if (source.emptySection(x, y, z)) {
                        // A skipped range still consumes this budget check.
                        y = sectionEnd;
                    }
                }
                if (y < sectionEnd) {
                    var cell = source.read(x, y, z);
                    if (cell != null) {
                        if (cell.side() != 1 || cell.x() != x || cell.y() != y || cell.z() != z)
                            throw new IllegalStateException("wrong terrain measurement");
                        stock.add(cell);
                    }
                    y++;
                }
                if (y == maxY) {
                    sectionEnd = minY;
                    acquired = false;
                    y = minY;
                    if (++x == maxX) {
                        x = minX;
                        z++;
                    }
                }
            }
            return true;
        } finally {
            active = false;
        }
    }

    /** Transfer once to the server's build submission, without copying the region. */
    public List<ContactMaterial.Cell> take(long current) {
        check(current);
        if (z != maxZ) throw new IllegalStateException("incomplete survey");
        closed = true;
        var result = stock;
        stock = null;
        return result;
    }
}

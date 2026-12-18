package dev.voidcraft.adapter.vs.contact;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * One half-open survey. The caller supplies the world and geometry generation
 * and enters advance only from its server tick. No world reference is retained.
 */
public final class TerrainCapture {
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

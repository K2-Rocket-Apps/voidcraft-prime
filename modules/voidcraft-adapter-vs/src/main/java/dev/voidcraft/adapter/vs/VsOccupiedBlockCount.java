package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;

/** Bounded resident-section count, shared by the exact Ship API read and early capital qualification. */
final class VsOccupiedBlockCount {
    static final int MAX_SECTIONS = 512;

    record Result(int occupied, boolean complete) { }

    @FunctionalInterface
    interface Reader {
        /** Occupied cells clipped to the ship bound in this section, or -1 when it is not resident. */
        int occupied(int sectionX, int sectionY, int sectionZ);
    }

    private VsOccupiedBlockCount() { }

    static boolean valid(AABBic box) {
        return box != null && box.maxX() > box.minX() && box.maxY() > box.minY() && box.maxZ() > box.minZ();
    }

    static boolean fits(AABBic box) {
        if (!valid(box)) { return false; }
        long x = (long) ((box.maxX() - 1) >> 4) - (box.minX() >> 4) + 1;
        long y = (long) ((box.maxY() - 1) >> 4) - (box.minY() >> 4) + 1;
        long z = (long) ((box.maxZ() - 1) >> 4) - (box.minZ() >> 4) + 1;
        return x <= MAX_SECTIONS && y <= MAX_SECTIONS && z <= MAX_SECTIONS && x * y * z <= MAX_SECTIONS;
    }

    /**
     * Missing sections retain a lower bound, never a complete count. A workload threshold may stop the read
     * early; the exact read uses Integer.MAX_VALUE. At most 512 sections are read even for corrupt bounds.
     */
    static Result read(AABBic box, boolean allActiveColumnsResident, int stopAt, Reader reader) {
        if (!valid(box)) { return new Result(0, false); }
        int occupied = 0;
        int visited = 0;
        boolean complete = allActiveColumnsResident;
        for (int x = box.minX() >> 4; x <= (box.maxX() - 1) >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= (box.maxZ() - 1) >> 4; z++) {
                for (int y = box.minY() >> 4; y <= (box.maxY() - 1) >> 4; y++) {
                    if (visited++ == MAX_SECTIONS) { return new Result(occupied, false); }
                    int cells = reader.occupied(x, y, z);
                    if (cells < 0) {
                        complete = false;
                    } else {
                        if (cells > 4_096) { throw new IllegalArgumentException("section count exceeds 4096"); }
                        occupied += cells;
                        if (occupied >= stopAt) { return new Result(occupied, false); }
                    }
                }
            }
        }
        return new Result(occupied, complete);
    }

    /**
     * A completed small-hull count stays cached until structure/bounds change. An incomplete read retries
     * when resident chunk identities change; unchanged missing chunks never cause a whole-hull read per tick.
     */
    static final class Cache {
        private AABBi bound;
        private List<?> residents;
        private boolean allResident;
        private boolean complete;
        private boolean changed = true;

        void changed() { changed = true; }

        /** Release resident chunk references on unload; the separate capital qualification is unchanged. */
        void forget() {
            bound = null;
            residents = null;
            complete = false;
            changed = true;
        }

        boolean needsRead(AABBic current) {
            return changed || !complete || !Objects.equals(bound, current);
        }

        boolean begin(AABBic current, List<?> chunks, boolean whole) {
            if (!changed && Objects.equals(bound, current) && Objects.equals(residents, chunks)
                    && allResident == whole) { return false; }
            bound = new AABBi(current);
            residents = Collections.unmodifiableList(new ArrayList<>(chunks));
            allResident = whole;
            changed = false;
            complete = false;
            return true;
        }

        void finish(Result result) { complete = result.complete(); }
    }
}

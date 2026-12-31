package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the pieces that came loose from a body when some of its blocks went. Two blocks hold each other when they share
 * a face.
 *
 * <p>A piece that came loose had a block beside one that went. So the search starts at every block beside a lost one,
 * and all those searches take turns, one block each. Two that meet are one from then on. Lost blocks that lay side by
 * side form a hole, and only the searches round one hole can tell something about each other: once one of them is left
 * and has found more than any other found in all, it is the body, and nobody has to look at the rest of it. A part that
 * was already loose lies round no hole, so it is left alone.
 */
final class LoosePieces {

    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Bits for x and for z in a packed cell. A body is at most 4096 blocks long and wide, and a hole a little more. */
    private static final int BITS = 14;
    private static final int MASK = (1 << BITS) - 1;

    private final EngineBody body;
    /** The lowest cell of the body and of its holes. Packed cells are counted from here. */
    private final int[] low = new int[3];
    private final int[] end = new int[3];
    /** The plane whose joints are torn: below this layer along this axis. */
    private int cutAxis = -1;
    private int cutPlane;
    private int sectionsX;
    private int sectionsZ;
    /** For each block that was found the number of the search that did, from 1, section by section. */
    private int[][] finders;
    /** Every search by its number, those that still search, and those that found the end of their piece. */
    private final List<Search> all = new ArrayList<>();
    private final List<Search> searches = new ArrayList<>();
    private final List<Search> ended = new ArrayList<>();
    /** How many blocks had their sides looked at, to see that a small hole in a big hull costs little. */
    int looked;

    /** Packed cells in a row that grows. */
    private static final class Cells {

        private long[] cells = new long[16];
        private int count;

        void add(long cell) {
            if (count == cells.length) {
                cells = Arrays.copyOf(cells, 2 * count);
            }
            cells[count++] = cell;
        }

        void add(Cells other, int from) {
            int more = other.count - from;
            if (count + more > cells.length) {
                cells = Arrays.copyOf(cells, Math.max(count + more, 2 * cells.length));
            }
            System.arraycopy(other.cells, from, cells, count, more);
            count += more;
        }
    }

    /** The searches that started round one hole, or round holes that share a piece. */
    private static final class Family {

        private Family joined;
        private int searching;
        /** The size of the biggest piece whose end was found. */
        private int biggest;

        Family now() {
            Family family = this;
            while (family.joined != null) {
                family = family.joined;
            }
            return family;
        }
    }

    private static final class Search {

        private final int number;
        private Search joined;
        private Family family;
        private Cells done = new Cells();
        /** Blocks that were found and whose sides were not looked at yet, from {@link #next} on. */
        private Cells found = new Cells();
        private int next;
        private boolean ended;

        Search(int number, Family family) {
            this.number = number;
            this.family = family;
        }

        Search now() {
            Search search = this;
            while (search.joined != null) {
                search = search.joined;
            }
            return search;
        }

        int size() {
            return done.count + found.count - next;
        }
    }

    LoosePieces(EngineBody body) {
        this.body = body;
    }

    /**
     * The pieces that hang on nothing any more, without the biggest one, which is still the body. The cells of a piece
     * are in cell order, and the pieces in the order of their first cells.
     *
     * @param lost cells the body had before and has no more
     */
    List<List<BlockCell>> find(Collection<BlockCell> lost) {
        start(lost);
        return search();
    }

    /**
     * The pieces the body is in when all joints of a whole plane are torn, without the biggest one, which is still the
     * body.
     *
     * @param axis  0 for x, 1 for y, 2 for z
     * @param plane the plane lies below the layer with this cell number
     */
    List<List<BlockCell>> across(int axis, int plane) {
        room(List.of());
        cutAxis = axis;
        cutPlane = plane;
        Family family = new Family();
        int[] cell = new int[3];
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        for (cell[u] = low[u]; cell[u] < end[u]; cell[u]++) {
            for (cell[v] = low[v]; cell[v] < end[v]; cell[v]++) {
                cell[axis] = plane;
                boolean above = there(cell[0], cell[1], cell[2]);
                cell[axis] = plane - 1;
                if (above && there(cell[0], cell[1], cell[2])) {
                    begin(family, cell[0], cell[1], cell[2]);
                    cell[axis] = plane;
                    begin(family, cell[0], cell[1], cell[2]);
                }
            }
        }
        return search();
    }

    private List<List<BlockCell>> search() {
        boolean any = true;
        while (any) {
            any = false;
            int kept = 0;
            for (int at = 0; at < searches.size(); at++) {
                Search search = searches.get(at);
                if (search.joined != null || search.ended) {
                    continue;
                }
                searches.set(kept++, search);
                Family family = search.family.now();
                if (family.searching > 1 || search.size() <= family.biggest) {
                    look(search);
                    any = true;
                }
            }
            searches.subList(kept, searches.size()).clear();
        }
        return loose();
    }

    /** Makes room for the body and its holes. */
    private void room(Collection<BlockCell> lost) {
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = body.low(axis);
            end[axis] = body.end(axis);
        }
        for (BlockCell cell : lost) {
            int[] at = {cell.x(), cell.y(), cell.z()};
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], at[axis]);
                end[axis] = Math.max(end[axis], at[axis] + 1);
            }
        }
        sectionsX = (end[0] - low[0] >> 4) + 1;
        sectionsZ = (end[2] - low[2] >> 4) + 1;
        finders = new int[sectionsX * sectionsZ * ((end[1] - low[1] >> 4) + 1)][];
    }

    /** Every search begins at a block beside a lost one. */
    private void start(Collection<BlockCell> lost) {
        room(lost);
        Map<Long, Boolean> holes = new HashMap<>();
        for (BlockCell cell : lost) {
            if (!there(cell.x(), cell.y(), cell.z())) {
                holes.put(pack(cell.x(), cell.y(), cell.z()), true);
            }
        }
        // It makes no difference where a hole is begun: the answer does not depend on the order of the searches.
        for (BlockCell cell : lost) {
            if (holes.remove(pack(cell.x(), cell.y(), cell.z())) != null) {
                hole(holes, cell);
            }
        }
    }

    /** Goes through the lost blocks that hang together, and begins a search at each block round them. */
    private void hole(Map<Long, Boolean> holes, BlockCell first) {
        Family family = new Family();
        Deque<int[]> next = new ArrayDeque<>();
        next.add(new int[] {first.x(), first.y(), first.z()});
        while (!next.isEmpty()) {
            int[] cell = next.poll();
            for (int[] side : SIDES) {
                int x = cell[0] + side[0];
                int y = cell[1] + side[1];
                int z = cell[2] + side[2];
                if (outside(x, y, z)) {
                    continue;
                }
                if (holes.remove(pack(x, y, z)) != null) {
                    next.add(new int[] {x, y, z});
                } else if (there(x, y, z)) {
                    int finder = finder(x, y, z);
                    if (finder == 0) {
                        begin(family.now(), x, y, z);
                    } else {
                        unite(all.get(finder - 1).family.now(), family.now());
                    }
                }
            }
        }
    }

    private void begin(Family family, int x, int y, int z) {
        Search search = new Search(all.size() + 1, family);
        all.add(search);
        searches.add(search);
        family.searching++;
        find(search, x, y, z);
    }

    private static void unite(Family one, Family other) {
        if (one != other) {
            other.joined = one;
            one.searching += other.searching;
            one.biggest = Math.max(one.biggest, other.biggest);
        }
    }

    /** Looks at the six sides of the next block of a search. */
    private void look(Search start) {
        Search search = start;
        long cell = search.found.cells[search.next++];
        search.done.add(cell);
        looked++;
        int x = (int) (cell & MASK) + low[0];
        int y = (int) (cell >> 2 * BITS) + low[1];
        int z = (int) (cell >> BITS & MASK) + low[2];
        for (int[] side : SIDES) {
            int sx = x + side[0];
            int sy = y + side[1];
            int sz = z + side[2];
            if (outside(sx, sy, sz) || !there(sx, sy, sz) || cutAxis >= 0 && side[cutAxis] != 0
                    && Math.max(cutAxis == 0 ? x : cutAxis == 1 ? y : z, cutAxis == 0 ? sx : cutAxis == 1 ? sy : sz)
                            == cutPlane) {
                continue;
            }
            int finder = finder(sx, sy, sz);
            if (finder == 0) {
                find(search, sx, sy, sz);
            } else if (finder != search.number) {
                search = meet(search, all.get(finder - 1).now());
            }
        }
        if (search.next == search.found.count) {
            Family family = search.family.now();
            search.ended = true;
            ended.add(search);
            family.searching--;
            family.biggest = Math.max(family.biggest, search.size());
        }
    }

    /** Two searches found the same piece. The one that found more takes over what the other found. */
    private static Search meet(Search one, Search other) {
        if (one == other) {
            return one;
        }
        Search more = one.size() >= other.size() ? one : other;
        Search less = more == one ? other : one;
        more.done.add(less.done, 0);
        more.found.add(less.found, less.next);
        less.joined = more;
        less.done = null;
        less.found = null;
        Family family = more.family.now();
        unite(family, less.family.now());
        family.searching--;
        return more;
    }

    private void find(Search search, int x, int y, int z) {
        int section = section(x, y, z);
        if (finders[section] == null) {
            finders[section] = new int[4096];
        }
        finders[section][index(x, y, z)] = search.number;
        search.found.add(pack(x, y, z));
    }

    /** What is loose: round every hole each piece whose end was found, but for the biggest if it is among them. */
    private List<List<BlockCell>> loose() {
        for (Search search : ended) {
            Arrays.sort(search.done.cells, 0, search.done.count);
        }
        Map<Family, Search> stays = new HashMap<>();
        for (Search search : ended) {
            Family family = search.family.now();
            if (family.searching == 0) {
                stays.merge(family, search, (one, other) -> one.done.count > other.done.count
                        || one.done.count == other.done.count && one.done.cells[0] < other.done.cells[0] ? one : other);
            }
        }
        ended.removeIf(search -> stays.get(search.family.now()) == search);
        ended.sort(Comparator.comparingLong(search -> search.done.cells[0]));
        List<List<BlockCell>> loose = new ArrayList<>();
        for (Search search : ended) {
            List<BlockCell> cells = new ArrayList<>(search.done.count);
            for (int at = 0; at < search.done.count; at++) {
                long cell = search.done.cells[at];
                cells.add(new BlockCell((int) (cell & MASK) + low[0], (int) (cell >> 2 * BITS) + low[1],
                        (int) (cell >> BITS & MASK) + low[2]));
            }
            loose.add(cells);
        }
        return loose;
    }

    private boolean outside(int x, int y, int z) {
        return x < low[0] || y < low[1] || z < low[2] || x >= end[0] || y >= end[1] || z >= end[2];
    }

    private boolean there(int x, int y, int z) {
        return body.materialAt(x, y, z) != 0;
    }

    /** A cell in one number. Those numbers are in cell order. */
    private long pack(int x, int y, int z) {
        return (long) (y - low[1]) << 2 * BITS | (long) (z - low[2]) << BITS | x - low[0];
    }

    private int section(int x, int y, int z) {
        return ((y - low[1] >> 4) * sectionsZ + (z - low[2] >> 4)) * sectionsX + (x - low[0] >> 4);
    }

    private int index(int x, int y, int z) {
        return (y - low[1] & 15) << 8 | (z - low[2] & 15) << 4 | x - low[0] & 15;
    }

    private int finder(int x, int y, int z) {
        int[] section = finders[section(x, y, z)];
        return section == null ? 0 : section[index(x, y, z)];
    }
}

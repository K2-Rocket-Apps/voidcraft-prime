package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;

/** Finds the empty cells of a body that are shut in by her blocks. What is open to the outside is no room any more. */
final class Rooms {

    private final EngineBody body;
    private final int x0;
    private final int y0;
    private final int z0;
    /** The size of the box of the body with one empty cell more on every side; along x in words of 64 cells. */
    private final int wide;
    private final int high;
    private final int deep;
    private final int words;
    /** One bit for each cell: whether something can be bumped into there, and whether the outside gets there. */
    private final long[] shut;
    private final long[] open;

    private Rooms(EngineBody body) {
        this.body = body;
        this.x0 = body.low(0) - 1;
        this.y0 = body.low(1) - 1;
        this.z0 = body.low(2) - 1;
        this.wide = body.end(0) + 1 - x0;
        this.high = body.end(1) + 1 - y0;
        this.deep = body.end(2) + 1 - z0;
        this.words = wide + 63 >> 6;
        this.shut = new long[words * high * deep];
        this.open = new long[shut.length];
    }

    static CellMask shutIn(EngineBody body) {
        Rooms rooms = new Rooms(body);
        rooms.read();
        rooms.fill();
        return rooms.left();
    }

    private void read() {
        for (int y = 0; y < high; y++) {
            for (int z = 0; z < deep; z++) {
                int row = (y * deep + z) * words;
                for (int x = 0; x < wide; ) {
                    int cell = x + x0;
                    int many = Math.min(wide - x, 16 - (cell & 15));
                    CellSection section = body.section(cell >> 4, y + y0 >> 4, z + z0 >> 4);
                    if (section != null) {
                        long bits = section.solid((y + y0 & 15) << 4 | z + z0 & 15) >> (cell & 15) & (1L << many) - 1;
                        shut[row + (x >> 6)] |= bits << (x & 63);
                        if ((x & 63) + many > 64) {
                            shut[row + (x >> 6) + 1] |= bits >> 64 - (x & 63);
                        }
                    }
                    x += many;
                }
                // Past the end of a row nothing is open.
                if ((wide & 63) != 0) {
                    shut[row + words - 1] |= -1L << (wide & 63);
                }
            }
        }
    }

    /** Lets the outside in from every side of the box, row by row, until nothing changes any more. */
    private void fill() {
        for (int at = 0; at < words; at++) {
            open[at] = ~shut[at];
        }
        boolean any = true;
        while (any) {
            any = false;
            for (int row = 0; row < high * deep; row++) {
                any |= row(row);
            }
            for (int row = high * deep - 1; row >= 0; row--) {
                any |= row(row);
            }
        }
    }

    private boolean row(int row) {
        int y = row / deep;
        int z = row % deep;
        boolean any = false;
        boolean again = true;
        while (again) {
            again = false;
            for (int at = 0; at < words; at++) {
                int word = row * words + at;
                long free = ~shut[word];
                long now = open[word];
                if (now == free) {
                    continue;
                }
                long from = now;
                if (!any) {
                    from |= y > 0 ? open[word - deep * words] : -1L;
                    from |= y < high - 1 ? open[word + deep * words] : -1L;
                    from |= z > 0 ? open[word - words] : -1L;
                    from |= z < deep - 1 ? open[word + words] : -1L;
                }
                from |= at > 0 ? open[word - 1] >>> 63 : 0L;
                from |= at < words - 1 ? open[word + 1] << 63 : 0L;
                from &= free;
                long more = from;
                do {
                    from = more;
                    more = (from | from << 1 | from >>> 1) & free;
                } while (more != from);
                if (more != now) {
                    open[word] = more;
                    again = true;
                }
            }
            any |= again;
        }
        return any;
    }

    private CellMask left() {
        List<BlockCell> cells = new ArrayList<>();
        for (int word = 0; word < shut.length; word++) {
            long bits = ~(shut[word] | open[word]);
            while (bits != 0) {
                int x = (word % words << 6) + Long.numberOfTrailingZeros(bits) + x0;
                bits &= bits - 1;
                int y = word / words / deep + y0;
                int z = word / words % deep + z0;
                if (body.materialAt(x, y, z) == 0) {
                    cells.add(new BlockCell(x, y, z));
                }
            }
        }
        return cells.isEmpty() ? CellMask.EMPTY : CellMask.of(cells);
    }
}

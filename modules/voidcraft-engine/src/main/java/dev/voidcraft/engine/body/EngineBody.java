package dev.voidcraft.engine.body;

import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * One body while a region works on it: a hull, a wreck or a fixed shape. Its cells lie in sections of 16 x 16 x 16.
 * Only its region may change it, and nobody outside gets hold of it; other code reads {@link BodyView}.
 *
 * <p>Weights are whole sixteenths of a kilogram, so the sums below are whole numbers. Weight, centre and inertia are
 * therefore the same to the last bit whatever the order in which cells were lost.
 */
public final class EngineBody {

    /** One kilogram in the units the sums are kept in. */
    private static final double UNITS = 16.0;
    /** The most cells a body may span along x, y and z. */
    private static final int[] MOST = {4096, 512, 4096};

    private final BodyId id;
    private final BodyKind kind;
    private final MaterialTable table;
    private final SortedMap<Long, CellSection> sections;
    private final SortedMap<String, CarriedLoad> loads = new TreeMap<>();
    private final List<GivenSpeed> given = new ArrayList<>();
    private BodyMotion motion;
    private Activity activity = Activity.AWAKE;
    private long finishedSteps;
    private int cellCount;
    /** Weight; weight times twice the place of the centre (x, y, z); and the six products of those doubled places. */
    private final long[] sums = new long[10];
    private BodyMass mass;

    public EngineBody(BodyStart start, MaterialTable table) {
        this.id = start.id();
        this.kind = start.kind();
        this.table = table;
        this.sections = start.cells().copyOfSections();
        this.motion = start.motion();
        this.cellCount = start.cells().count();
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        start.cells().forEach((x, y, z, material) -> {
            count(x, y, z, material, 1);
            int[] at = {x, y, z};
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], at[axis]);
                high[axis] = Math.max(high[axis], at[axis]);
            }
        });
        for (int axis = 0; axis < 3; axis++) {
            if (high[axis] - low[axis] >= MOST[axis]) {
                throw new IllegalArgumentException(id + " spans " + (high[axis] - low[axis] + 1)
                        + " cells along axis " + axis + ", the most is " + MOST[axis]);
            }
        }
        start.loads().forEach(load -> loads.put(load.id(), load));
    }

    /** The same body once more, to be changed without changing this one. */
    public EngineBody fork() {
        return this;
    }

    public BodyId id() {
        return id;
    }

    public BodyKind kind() {
        return kind;
    }

    /** The table the body was built with. Its name and version go with everything the body reports. */
    public MaterialTable table() {
        return table;
    }

    public boolean fixed() {
        return kind == BodyKind.FIXED;
    }

    public BodyMotion motion() {
        return motion;
    }

    public void motion(BodyMotion next) {
        this.motion = next;
    }

    public Activity activity() {
        return activity;
    }

    public void activity(Activity next) {
        this.activity = next;
    }

    /** How many steps this body has finished. In slow motion bodies differ in this. */
    public long finishedSteps() {
        return finishedSteps;
    }

    public void stepFinished() {
        finishedSteps++;
    }

    public int cellCount() {
        return cellCount;
    }

    /** The part of her speed that came from others. It stays empty until contacts can push. */
    public List<GivenSpeed> given() {
        return List.copyOf(given);
    }

    /** The loads she carries, in the order of their names. They are not yet counted in the weight. */
    public List<CarriedLoad> loads() {
        return List.copyOf(loads.values());
    }

    /** The material row of a cell, or 0 when the cell is empty. */
    public int materialAt(int x, int y, int z) {
        CellSection section = sections.get(CellSection.key(x, y, z));
        return section == null ? 0 : section.material[CellSection.index(x, y, z)] & 0xFFFF;
    }

    /** The share of a cell's breaking work that is used up, 0 to 1. */
    public double wearAt(int x, int y, int z) {
        CellSection section = sections.get(CellSection.key(x, y, z));
        return section == null || section.wear == null ? 0.0 : section.wear[CellSection.index(x, y, z)];
    }

    /** Which face of a cell is pushed in and how far. */
    public CellDepth depthAt(int x, int y, int z) {
        CellSection section = sections.get(CellSection.key(x, y, z));
        return section == null || section.depth == null ? CellDepth.NONE
                : CellDepth.unpacked(section.depth[CellSection.index(x, y, z)]);
    }

    /** Sets both damage numbers of a cell that is there. */
    public void damage(BlockCell cell, double wear, CellDepth depth) {
        if (materialAt(cell.x(), cell.y(), cell.z()) == 0) {
            throw new IllegalArgumentException(id + " has no block at " + cell);
        }
        if (!(wear >= 0.0 && wear <= 1.0)) {
            throw new IllegalArgumentException("wear goes from 0 to 1, got " + wear);
        }
        sections.get(CellSection.key(cell.x(), cell.y(), cell.z()))
                .damage(CellSection.index(cell.x(), cell.y(), cell.z()), (float) wear, depth.packed());
    }

    /** Puts a whole block in an empty cell. Returns false, and changes nothing, when a block is there already. */
    public boolean place(BlockCell cell, int material) {
        if (materialAt(cell.x(), cell.y(), cell.z()) != 0) {
            return false;
        }
        sections.computeIfAbsent(CellSection.key(cell.x(), cell.y(), cell.z()), key -> new CellSection())
                .put(CellSection.index(cell.x(), cell.y(), cell.z()), material);
        cellCount++;
        count(cell.x(), cell.y(), cell.z(), material, 1);
        return true;
    }

    /** Takes a block away. Returns false, and changes nothing, when the cell is empty already. */
    public boolean remove(BlockCell cell) {
        int material = materialAt(cell.x(), cell.y(), cell.z());
        if (material == 0) {
            return false;
        }
        long key = CellSection.key(cell.x(), cell.y(), cell.z());
        CellSection section = sections.get(key);
        section.clear(CellSection.index(cell.x(), cell.y(), cell.z()));
        if (section.count == 0) {
            sections.remove(key);
        }
        cellCount--;
        count(cell.x(), cell.y(), cell.z(), material, -1);
        return true;
    }

    /** Every cell in cell order. */
    public void forEachCell(CellVisitor visitor) {
        BodyCells.visit(sections, visitor);
    }

    /** Weight, centre and inertia of the cells that are left. */
    public BodyMass mass() {
        if (mass == null) {
            mass = weigh();
        }
        return mass;
    }

    private void count(int x, int y, int z, int material, int sign) {
        long weight = sign * Math.round(table.row(material).kilograms() * UNITS);
        long dx = 2L * x + 1;
        long dy = 2L * y + 1;
        long dz = 2L * z + 1;
        sums[0] += weight;
        sums[1] += weight * dx;
        sums[2] += weight * dy;
        sums[3] += weight * dz;
        sums[4] += weight * dx * dx;
        sums[5] += weight * dy * dy;
        sums[6] += weight * dz * dz;
        sums[7] += weight * dx * dy;
        sums[8] += weight * dy * dz;
        sums[9] += weight * dx * dz;
        mass = null;
    }

    private BodyMass weigh() {
        double m = sums[0] / UNITS;
        double x = sums[1] / UNITS / 2.0 / m;
        double y = sums[2] / UNITS / 2.0 / m;
        double z = sums[3] / UNITS / 2.0 / m;
        double xx = sums[4] / UNITS / 4.0 - m * x * x;
        double yy = sums[5] / UNITS / 4.0 - m * y * y;
        double zz = sums[6] / UNITS / 4.0 - m * z * z;
        double xy = sums[7] / UNITS / 4.0 - m * x * y;
        double yz = sums[8] / UNITS / 4.0 - m * y * z;
        double xz = sums[9] / UNITS / 4.0 - m * x * z;
        double own = m / 6.0;
        return new BodyMass(m, new ModelPoint(x, y, z), InertiaTensor.rowMajor(
                yy + zz + own, -xy, -xz,
                -xy, xx + zz + own, -yz,
                -xz, -yz, xx + yy + own));
    }

    /** What another thread may read of this body once a step is finished. */
    public BodyView view(List<ContactSpeedChange> fromContacts, List<OutsideTotal> outside) {
        return new BodyView(id, kind, motion, mass(), cellCount, activity, finishedSteps, given(), fromContacts,
                outside, HeldReason.NONE);
    }
}

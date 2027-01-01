package dev.voidcraft.engine.body;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;

/**
 * One body while a region works on it: a hull, a wreck or a fixed shape. Its cells lie in sections of 16 x 16 x 16.
 * Only its region may change it, and nobody outside gets hold of it; other code reads {@link BodyView}.
 *
 * <p>Weights are whole sixteenths of a kilogram, so the sums below are whole numbers. Weight, centre and inertia are
 * therefore the same to the last bit whatever the order in which cells were lost.
 *
 * <p>The speed of a body is that of her centre of mass. When cells or loads come or go the centre moves, and the speed
 * is then told for the new centre, so that no block changes its speed by it.
 */
public final class EngineBody implements CellGrid {

    /** One kilogram in the units the sums are kept in. */
    private static final double UNITS = 16.0;
    /** The most cells a body may span along x, y and z. */
    private static final int[] MOST = {4096, 512, 4096};
    /** When more than one block in so many goes at once, the sums of the planes are added up anew. */
    private static final int MUCH = 8;

    private final BodyId id;
    private final BodyKind kind;
    private final MaterialTable table;
    /** Who may write to the sections that carry this mark. A section with another mark is copied before a write. */
    private Object owner = new Object();
    /** The sections in a box of sections, y first, then z, then x. An empty section is null. */
    private CellSection[] grid;
    private int gridX;
    private int gridY;
    private int gridZ;
    private int sizeX;
    private int sizeY;
    private int sizeZ;
    private final PlaneCounts[] planes;
    /** What the planes across her hold, or null as long as nobody asked. A copy is made before it is written to. */
    private HullSums hull;
    /** What her blocks weighed when she was whole, in the units of the sums. A piece says what its ship weighed. */
    private long whole;
    private List<Overload> overloads = List.of();
    private SortedMap<String, CarriedLoad> loads = new TreeMap<>();
    private SortedMap<BodyId, GivenSpeed> given = new TreeMap<>();
    /** A fork or a reader owns the same map until this body's next change, then one copy serves all pads. */
    private Map<BlockCell, Foot> feet = new HashMap<>();
    private boolean sharedFeet;
    private BodyMotion motion;
    private Activity activity = Activity.AWAKE;
    /** How she coasts, or null while she does not. */
    private Coast coast;
    /** For how many steps in a row she has hardly moved, and how far her farthest corner came in them, in metres. */
    private int calmSteps;
    private double crept;
    private long finishedSteps;
    private double left = 1.0;
    private int cellCount;
    /** Weight; weight times twice the place of the centre (x, y, z); and the six products of those doubled places. */
    private final long[] sums;
    private BodyMass mass;

    public EngineBody(BodyStart start, MaterialTable table) {
        this.id = start.id();
        this.kind = start.kind();
        this.table = table;
        this.motion = start.motion();
        this.cellCount = start.cells().count();
        this.sums = new long[10];
        this.planes = new PlaneCounts[] {new PlaneCounts(), new PlaneCounts(), new PlaneCounts()};
        start.cells().sections().forEach((key, shared) -> {
            CellSection section = shared.copy();
            section.owner = owner;
            for (int index = 0; index < CellSection.CELLS; index++) {
                int material = section.material(index);
                section.touch(index, material != 0 && table.row(material).touches());
            }
            put(CellSection.firstX(key) >> 4, CellSection.firstY(key) >> 4, CellSection.firstZ(key) >> 4, section);
        });
        start.cells().forEach((x, y, z, material) -> count(x, y, z, material, 1));
        whole = sums[0];
        for (int axis = 0; axis < 3; axis++) {
            int span = planes[axis].end() - planes[axis].first();
            if (span > MOST[axis]) {
                throw new IllegalArgumentException(id + " spans " + span + " cells along axis " + axis
                        + ", the most is " + MOST[axis]);
            }
        }
        start.loads().forEach(load -> loads.put(load.id(), load));
        for (Strut strut : start.struts()) {
            if (materialAt(strut.cell().x(), strut.cell().y(), strut.cell().z()) == 0) {
                throw new IllegalArgumentException(id + " has no block for the foot at " + strut.cell());
            }
            feet.put(strut.cell(), new Foot(strut, 0.0));
        }
    }

    private EngineBody(EngineBody from, BodyId id) {
        this.id = id;
        this.kind = from.kind;
        this.table = from.table;
        this.grid = from.grid.clone();
        this.gridX = from.gridX;
        this.gridY = from.gridY;
        this.gridZ = from.gridZ;
        this.sizeX = from.sizeX;
        this.sizeY = from.sizeY;
        this.sizeZ = from.sizeZ;
        this.planes = new PlaneCounts[] {new PlaneCounts(from.planes[0]), new PlaneCounts(from.planes[1]),
            new PlaneCounts(from.planes[2])};
        this.loads = from.loads;
        this.given = from.given;
        this.feet = from.feet;
        this.sharedFeet = true;
        from.sharedFeet = true;
        this.motion = from.motion;
        this.activity = from.activity;
        this.coast = from.coast;
        this.calmSteps = from.calmSteps;
        this.crept = from.crept;
        this.finishedSteps = from.finishedSteps;
        this.left = from.left;
        this.cellCount = from.cellCount;
        this.sums = from.sums.clone();
        this.hull = from.hull;
        this.whole = from.whole;
        this.overloads = from.overloads;
        this.mass = from.mass;
    }

    /**
     * The same body once more, to be changed without changing this one. The two share every section until one of them
     * writes to it, so a step can be worked out on a fork and thrown away.
     */
    public EngineBody fork() {
        owner = new Object();
        return new EngineBody(this, id);
    }

    /** A wreck without blocks yet, that lies and moves as the body it comes off. */
    private EngineBody(EngineBody parent) {
        this.id = parent.id;
        this.kind = BodyKind.WRECK;
        this.table = parent.table;
        this.motion = parent.motion;
        this.finishedSteps = parent.finishedSteps;
        this.left = parent.left;
        this.sums = new long[10];
        this.whole = parent.whole;
        this.planes = new PlaneCounts[] {new PlaneCounts(), new PlaneCounts(), new PlaneCounts()};
    }

    /** This body under another number. This one must not be used any more. */
    public EngineBody named(BodyId number) {
        return new EngineBody(fork(), number);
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

    /** Wakes her, or puts back how she was saved. */
    public void activity(Activity next) {
        this.activity = next;
        this.coast = null;
        restless();
    }

    /** How she coasts, when she does. */
    public Optional<Coast> coast() {
        return Optional.ofNullable(coast);
    }

    /** She flies on by a formula from now on, until something wakes her. */
    public void coast(Coast how) {
        activity(Activity.COASTING);
        coast = how;
    }

    /** Whoever coasts has come so far, and what comes next is known by the caller. */
    public void coasted(BodyMotion now, Coast next) {
        motion = now;
        coast = next;
    }

    /** Puts back what was counted of her when she was saved. */
    public void lived(long steps, double leftOfStep, int stillFor, double creptThen) {
        finishedSteps = steps;
        left = leftOfStep;
        calmSteps = stillFor;
        crept = creptThen;
    }

    /** How far her farthest corner came in those steps, in metres. */
    public double crept() {
        return crept;
    }

    /** For how many steps in a row she has hardly moved. */
    public int calmSteps() {
        return calmSteps;
    }

    /** She may not go to rest before she has lain still for the whole time once more. */
    public void restless() {
        calmSteps = 0;
        crept = 0.0;
    }

    /**
     * Counts a step in which her farthest corner moved so far. Once it has come further than the most in all, she has
     * not been still, and the count starts again.
     */
    public void moved(double metres, double most) {
        calmSteps++;
        crept += metres;
        if (crept > most) {
            restless();
        }
    }

    /** She lies still from now on, and nothing works on her until something wakes her. */
    public void rest() {
        motion = BodyMotion.still(motion.pivot(), motion.rotation());
        given = new TreeMap<>();
        overloads = List.of();
        activity = Activity.RESTING;
    }

    /** How many steps this body has finished. In slow motion bodies differ in this. */
    public long finishedSteps() {
        return finishedSteps;
    }

    /** How much of her present step is still to be done. It is 1 unless a crash had to stop in the middle of one. */
    public double left() {
        return left;
    }

    /** Says how much of her present step is left now. With nothing left it is finished and the next one begins. */
    public void left(double share) {
        left = share > 0.0 ? share : 1.0;
        finishedSteps += share > 0.0 ? 0 : 1;
    }

    public int cellCount() {
        return cellCount;
    }

    /** The part of her speed that came from others, and from whom. */
    public SortedMap<BodyId, GivenSpeed> given() {
        return Collections.unmodifiableSortedMap(given);
    }

    public void given(SortedMap<BodyId, GivenSpeed> speeds) {
        this.given = new TreeMap<>(speeds);
    }

    /** Her landing feet and pads, by their cells. */
    public Map<BlockCell, Foot> feet() {
        sharedFeet = true;
        return Collections.unmodifiableMap(feet);
    }

    /** The foot in a cell, or null. */
    public Foot foot(int x, int y, int z) {
        return feet.isEmpty() ? null : feet.get(new BlockCell(x, y, z));
    }

    /** Sets how far the foot in a cell has given way, or takes the foot away for null. */
    public void foot(BlockCell cell, Foot next) {
        if (!Objects.equals(feet.get(cell), next)) {
            if (sharedFeet) {
                feet = new HashMap<>(feet);
                sharedFeet = false;
            }
            if (next == null) {
                feet.remove(cell);
            } else {
                feet.put(cell, next);
            }
        }
    }

    /**
     * Lets her feet come out again for a while. They follow what goes away from them and do not push it.
     *
     * @param against how far what stands against a foot is in its cell, in blocks
     * @return the feet that look different now
     */
    public List<BlockCell> feetOut(double seconds, ToDoubleFunction<BlockCell> against) {
        List<BlockCell> changed = new ArrayList<>();
        for (Map.Entry<BlockCell, Foot> entry : feet().entrySet()) {
            Foot foot = entry.getValue();
            BlockCell cell = entry.getKey();
            if (foot.in() > 0.0) {
                double out = Math.max(against.applyAsDouble(cell),
                        foot.in() - foot.strut().returnSpeed() * seconds);
                if (out < foot.in() && footIn(cell, out)) {
                    changed.add(cell);
                }
            }
        }
        return changed;
    }

    /** Sets how far a foot has given way. Returns whether it looks different now. */
    public boolean footIn(BlockCell cell, double in) {
        Foot foot = new Foot(feet.get(cell).strut(), in);
        foot(cell, foot);
        int before = depthAt(cell.x(), cell.y(), cell.z()).packed();
        double wear = wearAt(cell.x(), cell.y(), cell.z());
        int dent = foot.dent(wear);
        // A crash may have pushed in another side of it. Then that is what one sees.
        if (dent == before || before != 0 && before >> 3 != foot.strut().toward().ordinal()) {
            return false;
        }
        damage(cell.x(), cell.y(), cell.z(), wear, dent);
        return true;
    }

    /** The loads she carries, in the order of their names. */
    public List<CarriedLoad> loads() {
        return List.copyOf(loads.values());
    }

    /** Sets the loads she carries. */
    public void loads(List<CarriedLoad> carried) {
        BodyMass before = mass();
        SortedMap<String, CarriedLoad> next = new TreeMap<>();
        carried.forEach(load -> next.put(load.id(), load));
        loads = next;
        mass = null;
        recentre(before);
    }

    @Override
    public CellSection section(int sectionX, int sectionY, int sectionZ) {
        int x = sectionX - gridX;
        int y = sectionY - gridY;
        int z = sectionZ - gridZ;
        return x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ ? null
                : grid[(y * sizeZ + z) * sizeX + x];
    }

    /** The first cell of the box her blocks lie in: 0 for x, 1 for y, 2 for z. */
    public int low(int axis) {
        return planes[axis].first();
    }

    /** One past the last cell of the box her blocks lie in: 0 for x, 1 for y, 2 for z. */
    public int end(int axis) {
        return planes[axis].end();
    }

    /** How many blocks each whole plane across an axis has, from the first plane that has any to the last. */
    public List<Integer> planes(int axis) {
        return planes[axis].counts();
    }

    /** What the planes across her weigh and hold. It is added up when it is asked for first, and kept from then on. */
    public HullSums hull() {
        if (hull == null) {
            hull = new HullSums(this);
            hull.owner = owner;
        }
        return hull;
    }

    /** Keeps the sums of the planes, when there are any, for a block that came (1) or went (-1). */
    private void keep(int x, int y, int z, int material, int sign) {
        if (hull == null) {
            return;
        }
        if (!hull.has(x, y, z)) {
            hull = null;
            return;
        }
        if (hull.owner != owner) {
            hull = hull.copy();
            hull.owner = owner;
        }
        hull.count(this, x, y, z, material, sign);
    }

    /** What her blocks weighed when she was whole, in kilograms. For a piece of a ship that is the whole ship. */
    public double whole() {
        return whole / UNITS;
    }

    /** Puts back what she weighed when she was whole. */
    public void whole(double kilograms) {
        whole = Math.round(kilograms * UNITS);
    }

    /**
     * What it takes to tear the weakest plane across her that leaves at least a quarter of the whole ship on both
     * sides, in joules. It is infinite when there is none: then nothing can snap her.
     */
    public double weakestPlane() {
        return hull().weakest(whole);
    }

    /** Whether blocks of hers are at least a quarter of the whole ship. */
    public boolean half(List<BlockCell> cells) {
        long part = 0;
        for (BlockCell cell : cells) {
            part += Math.round(table.row(materialAt(cell.x(), cell.y(), cell.z())).kilograms() * UNITS);
        }
        return HullSums.half(part, whole);
    }

    /** What her planes could not pass on so far in the crash she is in, by axis and then by plane. */
    public List<Overload> overloads() {
        return overloads;
    }

    public void overloads(List<Overload> next) {
        overloads = List.copyOf(next);
    }

    /** Sets both damage numbers of a cell that is there. */
    public void damage(BlockCell cell, double wear, CellDepth depth) {
        if (materialAt(cell.x(), cell.y(), cell.z()) == 0) {
            throw new IllegalArgumentException(id + " has no block at " + cell);
        }
        if (!(wear >= 0.0 && wear <= 1.0)) {
            throw new IllegalArgumentException("wear goes from 0 to 1, got " + wear);
        }
        damage(cell.x(), cell.y(), cell.z(), wear, depth.packed());
    }

    /** Sets both damage numbers of a cell that is there; the depth as {@link CellDepth#packed()} gives it. */
    public void damage(int x, int y, int z, double wear, int packedDepth) {
        own(x >> 4, y >> 4, z >> 4).damage(CellSection.index(x, y, z), wear, (byte) packedDepth);
    }

    /** Puts a whole block in an empty cell. Returns false, and changes nothing, when a block is there already. */
    public boolean place(BlockCell cell, int material) {
        if (materialAt(cell.x(), cell.y(), cell.z()) != 0) {
            return false;
        }
        BodyMass before = mass();
        int x = cell.x() >> 4;
        int y = cell.y() >> 4;
        int z = cell.z() >> 4;
        if (section(x, y, z) == null) {
            CellSection section = new CellSection();
            section.owner = owner;
            put(x, y, z, section);
        }
        own(x, y, z).put(CellSection.index(cell.x(), cell.y(), cell.z()), material, table.row(material).touches());
        cellCount++;
        count(cell.x(), cell.y(), cell.z(), material, 1);
        keep(cell.x(), cell.y(), cell.z(), material, 1);
        whole = Math.max(whole, sums[0]);
        recentre(before);
        return true;
    }

    /**
     * Takes a block away. The block had the speed of the ship at its place and takes that along. Returns false, and
     * changes nothing, when the cell is empty already.
     */
    public boolean remove(BlockCell cell) {
        int material = materialAt(cell.x(), cell.y(), cell.z());
        if (material == 0) {
            return false;
        }
        BodyMass before = mass();
        foot(cell, null);
        CellSection section = own(cell.x() >> 4, cell.y() >> 4, cell.z() >> 4);
        section.clear(CellSection.index(cell.x(), cell.y(), cell.z()));
        if (section.count == 0) {
            put(cell.x() >> 4, cell.y() >> 4, cell.z() >> 4, null);
        }
        cellCount--;
        count(cell.x(), cell.y(), cell.z(), material, -1);
        keep(cell.x(), cell.y(), cell.z(), material, -1);
        if (cellCount > 0) {
            recentre(before);
        }
        return true;
    }

    /**
     * Takes a piece out as a body of its own. The piece keeps the cell numbers and the pivot, and each of its blocks
     * keeps its wear, its depth and its speed. So the two together have the weight, the momentum and the spin that
     * this body had. The piece has the number of this body until it is {@link #named}.
     *
     * @param cells   blocks of this body, and not all of them
     * @param carried the names of the loads that go with the piece
     */
    public EngineBody split(List<BlockCell> cells, Set<String> carried) {
        BodyMass before = mass();
        EngineBody piece = new EngineBody(this);
        if (cells.size() > cellCount / MUCH) {
            // To add it up anew is less work than to take so much away.
            hull = null;
        }
        for (BlockCell cell : cells) {
            int x = cell.x() >> 4;
            int y = cell.y() >> 4;
            int z = cell.z() >> 4;
            int index = CellSection.index(cell.x(), cell.y(), cell.z());
            CellSection from = own(x, y, z);
            int material = from.material(index);
            if (material == 0) {
                throw new IllegalArgumentException(id + " has no block at " + cell);
            }
            CellSection to = piece.section(x, y, z);
            if (to == null) {
                to = new CellSection();
                to.owner = piece.owner;
                piece.put(x, y, z, to);
            }
            to.put(index, material, table.row(material).touches());
            if (from.wear(index) != 0.0 || from.depth(index) != 0) {
                to.damage(index, from.wear(index), (byte) from.depth(index));
            }
            piece.foot(cell, feet.get(cell));
            foot(cell, null);
            from.clear(index);
            if (from.count == 0) {
                put(x, y, z, null);
            }
            piece.count(cell.x(), cell.y(), cell.z(), material, 1);
            count(cell.x(), cell.y(), cell.z(), material, -1);
            keep(cell.x(), cell.y(), cell.z(), material, -1);
        }
        cellCount -= cells.size();
        piece.cellCount = cells.size();
        SortedMap<String, CarriedLoad> kept = new TreeMap<>(loads);
        for (String name : carried) {
            piece.loads.put(name, kept.remove(name));
        }
        loads = kept;
        mass = null;
        // Each half starts with the same shares of motion at the original centre.
        piece.given = given;
        piece.recentre(before);
        recentre(before);
        return piece;
    }

    /** The block whose middle is nearest to a point in her axes. Of two as near it is the first in cell order. */
    public BlockCell nearest(ModelPoint point) {
        int[] from = {(int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z())};
        BlockCell best = null;
        double least = Double.POSITIVE_INFINITY;
        // The middle of a block that is so many blocks off is at least half a block less away.
        for (int ring = 0; ring - 0.5 <= least; ring++) {
            for (int y = Math.max(low(1), from[1] - ring); y <= Math.min(end(1) - 1, from[1] + ring); y++) {
                for (int z = Math.max(low(2), from[2] - ring); z <= Math.min(end(2) - 1, from[2] + ring); z++) {
                    boolean side = Math.abs(y - from[1]) == ring || Math.abs(z - from[2]) == ring;
                    for (int x = from[0] - ring; x <= from[0] + ring; x += side || ring == 0 ? 1 : 2 * ring) {
                        if (materialAt(x, y, z) != 0) {
                            double away = new ModelVector(x + 0.5 - point.x(), y + 0.5 - point.y(),
                                    z + 0.5 - point.z()).length();
                            if (away < least) {
                                least = away;
                                best = new BlockCell(x, y, z);
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Every cell in cell order. */
    public void forEachCell(CellVisitor visitor) {
        for (int at = 0; at < grid.length; at++) {
            if (grid[at] != null) {
                BodyCells.visit(grid[at], gridX + at % sizeX << 4, gridY + at / sizeX / sizeZ << 4,
                        gridZ + at / sizeX % sizeZ << 4, visitor);
            }
        }
    }

    /** She as she is now, as if she were new. Her landing feet are all the way out. */
    public BodyStart start() {
        BodyCells.Builder cells = BodyCells.builder();
        forEachCell(cells::put);
        List<Strut> struts = new ArrayList<>(feet.values().stream().map(Foot::strut).toList());
        struts.sort(Comparator.comparing(Strut::cell, Comparator.comparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z).thenComparingInt(BlockCell::x)));
        return new BodyStart(id, kind, cells.build(), motion, loads(), struts);
    }

    /** Weight, centre and inertia of the cells that are left and of what she carries. */
    public BodyMass mass() {
        if (mass == null) {
            mass = withLoads(weigh());
        }
        return mass;
    }

    /** Joules of motion, straight and turning. */
    public double energy() {
        BodyMass now = mass();
        ModelVector spin = motion.rotation().unrotate(motion.spin());
        ModelVector turning = now.inertia().times(spin);
        return 0.5 * now.kilograms() * motion.velocity().dot(motion.velocity())
                + 0.5 * (spin.x() * turning.x() + spin.y() * turning.y() + spin.z() * turning.z());
    }

    /** Newton seconds. */
    public WorldVector momentum() {
        return motion.velocity().scaled(mass().kilograms());
    }

    /**
     * Transfer the actual motion and every contributor to the new centre. A change of mass alone
     * must never turn a push from another body into speed under this body's own power.
     */
    private void recentre(BodyMass before) {
        ModelPoint from = before.centre();
        ModelPoint to = mass().centre();
        WorldVector arm = motion.rotation().rotate(new ModelVector(to.x() - from.x(), to.y() - from.y(),
                to.z() - from.z()));
        motion = motion.moving(motion.velocity().plus(motion.spin().cross(arm)));
        if (!given.isEmpty() && (arm.x() != 0 || arm.y() != 0 || arm.z() != 0)) {
            // A fork can still be reading this map at the previous centre.
            var shifted = new TreeMap<BodyId, GivenSpeed>();
            given.forEach((source, part) -> shifted.put(source, new GivenSpeed(source,
                    part.velocity().plus(part.spin().cross(arm)), part.spin())));
            given = shifted;
        }
    }

    /** The section with this number, ready to be written to. */
    private CellSection own(int sectionX, int sectionY, int sectionZ) {
        CellSection section = section(sectionX, sectionY, sectionZ);
        if (section.owner != owner) {
            section = section.copy();
            section.owner = owner;
            put(sectionX, sectionY, sectionZ, section);
        }
        return section;
    }

    /** Puts a section in the box of sections, and makes the box bigger when it lies outside. */
    private void put(int x, int y, int z, CellSection section) {
        if (grid == null) {
            grid = new CellSection[1];
            gridX = x;
            gridY = y;
            gridZ = z;
            sizeX = 1;
            sizeY = 1;
            sizeZ = 1;
        } else if (x < gridX || y < gridY || z < gridZ || x >= gridX + sizeX || y >= gridY + sizeY
                || z >= gridZ + sizeZ) {
            int x0 = Math.min(x, gridX);
            int y0 = Math.min(y, gridY);
            int z0 = Math.min(z, gridZ);
            int nx = Math.max(x + 1, gridX + sizeX) - x0;
            int ny = Math.max(y + 1, gridY + sizeY) - y0;
            int nz = Math.max(z + 1, gridZ + sizeZ) - z0;
            CellSection[] bigger = new CellSection[nx * ny * nz];
            for (int sy = 0; sy < sizeY; sy++) {
                for (int sz = 0; sz < sizeZ; sz++) {
                    System.arraycopy(grid, (sy * sizeZ + sz) * sizeX, bigger,
                            ((sy + gridY - y0) * nz + sz + gridZ - z0) * nx + gridX - x0, sizeX);
                }
            }
            grid = bigger;
            gridX = x0;
            gridY = y0;
            gridZ = z0;
            sizeX = nx;
            sizeY = ny;
            sizeZ = nz;
        }
        grid[((y - gridY) * sizeZ + z - gridZ) * sizeX + x - gridX] = section;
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
        planes[0].add(x, sign);
        planes[1].add(y, sign);
        planes[2].add(z, sign);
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

    /** Adds what she carries, one load after the other in the order of their names. */
    private BodyMass withLoads(BodyMass cells) {
        BodyMass sum = cells;
        for (CarriedLoad load : loads.values()) {
            sum = combined(sum, load.kilograms(), load.centre(), load.inertia());
        }
        return sum;
    }

    private static BodyMass combined(BodyMass sum, double kilograms, ModelPoint centre, InertiaTensor b) {
        double m = sum.kilograms() + kilograms;
        double share = kilograms / m;
        double x = centre.x() - sum.centre().x();
        double y = centre.y() - sum.centre().y();
        double z = centre.z() - sum.centre().z();
        double both = sum.kilograms() * share;
        InertiaTensor a = sum.inertia();
        return new BodyMass(m, new ModelPoint(sum.centre().x() + share * x, sum.centre().y() + share * y,
                sum.centre().z() + share * z), InertiaTensor.rowMajor(
                a.ixx() + b.ixx() + both * (y * y + z * z), a.ixy() + b.ixy() - both * x * y,
                a.ixz() + b.ixz() - both * x * z,
                a.iyx() + b.iyx() - both * x * y, a.iyy() + b.iyy() + both * (x * x + z * z),
                a.iyz() + b.iyz() - both * y * z,
                a.izx() + b.izx() - both * x * z, a.izy() + b.izy() - both * y * z,
                a.izz() + b.izz() + both * (x * x + y * y)));
    }

    /** Reconcile an intermediate view after a world denies a loss. The pose and the speed at each point stay put. */
    public static BodyView withRestoredCell(BodyView view, BlockCell cell, double kilograms) {
        double mass = Math.round(kilograms * UNITS) / UNITS;
        double own = mass / 6.0;
        var centre = new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        var after = combined(view.mass(), mass, centre, InertiaTensor.rowMajor(own, 0, 0, 0, own, 0, 0, 0, own));
        var before = view.mass().centre();
        var to = after.centre();
        var motion = view.motion();
        var arm = motion.rotation().rotate(new ModelVector(to.x() - before.x(), to.y() - before.y(),
                to.z() - before.z()));
        var moved = motion.moving(motion.velocity().plus(motion.spin().cross(arm)));
        return new BodyView(view.id(), view.kind(), moved, after, view.cells() + 1, view.activity(),
                view.finishedSteps(), view.given(), view.fromContacts(), view.outside(), view.held());
    }

    /** What another thread may read of this body once a step is finished. */
    public BodyView view(List<ContactSpeedChange> fromContacts, List<OutsideTotal> outside, HeldReason held) {
        return new BodyView(id, kind, motion, mass(), cellCount, activity, finishedSteps,
                List.copyOf(given.values()), fromContacts,
                outside, held);
    }
}

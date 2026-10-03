package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The USS Cosco as a {@link HullSource}: her whole hull, produced a 16-cube at a time.
 *
 * <p>For each section the generator works out, with a halo, how deep every cell is inside the hull;
 * paints the shell — capital plate outside, armour belts over the bridge, plants and magazines, spall
 * liner inside, lit windows along her rim and flanks, her name and registry, the red bussard
 * collectors, the blue warp grilles and the glowing deflector dish; lays each part's deck plan over
 * the interior; paints the plan's features in order (special rooms, then stairwells and shafts, then
 * furniture); puts a bulkhead wherever two pressure zones meet, with a blast door where a corridor
 * crosses; sets the airlocks and hull doors into the skin; and last lays the systems pass
 * ({@link CoscoSystems}) over all of it — every system block and the conduit grid that feeds them. It
 * holds the plan ({@link CoscoLayout}, a few numbers per feature), the systems' placed cells (a few tens
 * of thousands) and one section buffer, and the same section always yields the same blocks.
 *
 * <p>Built in two passes: the plan's own blocks are painted once into a one-byte-a-cell raster the
 * systems pass routes its grid through, and dropped once the grid is planned.
 */
public final class CoscoHull implements HullSource {

    /**
     * One block the systems pass placed.
     *
     * @param cell where, hull-relative
     * @param block what
     * @param facing which way it was placed facing, if it has a facing
     */
    public record SystemBlock(BlockCell cell, CoscoBlocks.Block block, Optional<BlockFacing> facing) {
    }

    /**
     * A cell a drydock pylon can rise to: the world block directly beneath her hull there.
     *
     * @param top the pylon's top cell, hull-relative: the hull cell above it is the lowest at that column
     * @param bearing what it bears: the saucer, or the keel
     */
    public record SupportColumn(BlockCell top, String bearing) {
    }

    private final HullProfile profile;
    private final CoscoShape shape;
    private final CoscoLayout layout;
    private final BlockRegion bounds;
    private final List<SectionKey> sections;
    private final long blockCount;
    private final double massKg;
    private final double[] centre;
    private final Map<CoscoBlocks.Block, Long> counts = new EnumMap<>(CoscoBlocks.Block.class);
    private final Map<BlockCell, CoscoLayout.Reservation> exteriorSites = new HashMap<>();
    /**
     * Exterior mounts by 8-cube bucket. No window is cut within {@link #MOUNT_CLEAR} cells of one (and
     * {@link #MOUNT_CLEAR_UP} up or down), so the plate and liner round a mount run unbroken to the structure
     * behind it and the systems pass can feed it.
     */
    private final Map<Long, List<BlockCell>> mountBuckets = new HashMap<>();
    private static final int MOUNT_CLEAR = 3;
    private static final int MOUNT_CLEAR_UP = 5;
    private final Map<SectionKey, List<BlockCell>> clearCells = new HashMap<>();
    private final Map<SectionKey, List<CoscoLayout.Reservation>> padCells = new HashMap<>();
    private final List<SupportColumn> supports;
    private CoscoSystems systems;

    /**
     * The Cosco at her design length ({@link CoscoSpec#LENGTH}).
     */
    public CoscoHull() {
        this(CoscoSpec.LENGTH);
    }

    /**
     * The Cosco at a length.
     *
     * @param length bow to stern, at least {@link CoscoSpec#MIN_LENGTH}
     */
    public CoscoHull(int length) {
        this(length, HullProfile.COSCO);
    }

    /**
     * A capital hull at her own design length.
     *
     * @param profile which hull
     */
    public CoscoHull(HullProfile profile) {
        this(profile.length(), profile);
    }

    /**
     * A capital hull at a length, wearing a profile's name.
     *
     * @param length bow to stern, at least {@link CoscoSpec#MIN_LENGTH}
     * @param profile whose name and registry the hull carries
     */
    public CoscoHull(int length, HullProfile profile) {
        this.profile = profile;
        this.shape = new CoscoShape(length, profile.tuning());
        this.layout = new CoscoLayout(shape, profile);
        for (CoscoLayout.Reservation r : layout.reservations()) {
            BlockCell cell = r.cell();
            boolean interior = layout.interiorAt(cell.x(), cell.y(), cell.z());
            if (r.kind() == CoscoLayout.ReservationKind.TURBOLIFT_PAD) {
                padCells.computeIfAbsent(SectionKey.containing(cell.x(), cell.y(), cell.z()), k -> new ArrayList<>())
                        .add(r);
            } else if (interior) {
                clearCells.computeIfAbsent(SectionKey.containing(cell.x(), cell.y(), cell.z()), k -> new ArrayList<>())
                        .add(cell);
            } else {
                exteriorSites.put(cell, r);
                mountBuckets.computeIfAbsent(bucket(cell.x() >> 3, cell.y() >> 3, cell.z() >> 3),
                        k -> new ArrayList<>()).add(cell);
            }
        }
        BlockRegion hull = shape.bounds();
        int minX = hull.min().x();
        int minY = hull.min().y();
        int minZ = hull.min().z();
        int maxX = hull.max().x();
        int maxY = hull.max().y();
        int maxZ = hull.max().z();
        for (CoscoFeature feature : layout.features()) {
            BlockRegion box = feature.box();
            minX = Math.min(minX, box.min().x());
            minY = Math.min(minY, box.min().y());
            minZ = Math.min(minZ, box.min().z());
            maxX = Math.max(maxX, box.max().x());
            maxY = Math.max(maxY, box.max().y());
            maxZ = Math.max(maxZ, box.max().z());
        }
        BlockRegion candidate = BlockRegion.between(new BlockCell(minX, Math.max(0, minY), minZ),
                new BlockCell(maxX, maxY, maxZ));
        // Pass one: the plan's own blocks, section by section, into a one-byte-a-cell raster the systems
        // pass routes its grid through. Pass two is every later fillSection, which lays the systems over.
        CoscoSystems.Base base = new CoscoSystems.Base(candidate);
        for (int sy = Math.floorDiv(candidate.min().y(), SECTION); sy <= Math.floorDiv(candidate.max().y(), SECTION);
                sy++) {
            for (int sz = Math.floorDiv(candidate.min().z(), SECTION);
                    sz <= Math.floorDiv(candidate.max().z(), SECTION); sz++) {
                for (int sx = Math.floorDiv(candidate.min().x(), SECTION);
                        sx <= Math.floorDiv(candidate.max().x(), SECTION); sx++) {
                    fillSection(new SectionKey(sx, sy, sz), (x, y, z, type, facing) -> {
                        CoscoBlocks.Block block = CoscoBlocks.of(type);
                        if (block == null) {
                            throw new IllegalStateException("the generator placed " + type + " outside its palette");
                        }
                        base.put(x, y, z, block);
                    });
                }
            }
        }
        this.systems = CoscoSystems.plan(layout, base);
        for (CoscoSystems.Placed p : systems.placed()) {
            base.put(p.x(), p.y(), p.z(), p.block());
        }
        long count = 0;
        double[] mass = new double[4];
        int[] extent = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
            Integer.MIN_VALUE};
        java.util.Set<SectionKey> occupied = new java.util.TreeSet<>();
        for (int index = 0; index < base.codes.length; index++) {
            byte code = base.codes[index];
            if (code == 0) {
                continue;
            }
            CoscoBlocks.Block block = CoscoBlocks.Block.ofCode(code);
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            count++;
            double m = block.massKg();
            mass[0] += m;
            mass[1] += m * (x + 0.5);
            mass[2] += m * (y + 0.5);
            mass[3] += m * (z + 0.5);
            counts.merge(block, 1L, Long::sum);
            extent[0] = Math.min(extent[0], x);
            extent[1] = Math.min(extent[1], y);
            extent[2] = Math.min(extent[2], z);
            extent[3] = Math.max(extent[3], x);
            extent[4] = Math.max(extent[4], y);
            extent[5] = Math.max(extent[5], z);
            occupied.add(SectionKey.containing(x, y, z));
        }
        this.sections = List.copyOf(occupied);
        this.blockCount = count;
        this.massKg = mass[0];
        this.centre = new double[] {mass[1] / mass[0], mass[2] / mass[0], mass[3] / mass[0]};
        this.bounds = BlockRegion.between(new BlockCell(extent[0], extent[1], extent[2]),
                new BlockCell(extent[3], extent[4], extent[5]));
        this.supports = planSupports();
    }

    /** @return the silhouette */
    public CoscoShape shape() {
        return shape;
    }

    /** @return whose name and registry she carries */
    public HullProfile profile() {
        return profile;
    }

    /** @return the deck plan and every reservation */
    public CoscoLayout layout() {
        return layout;
    }

    /** @return the systems pass: every system block and the power grid laid through her */
    CoscoSystems systems() {
        return systems;
    }

    @Override
    public BlockRegion bounds() {
        return bounds;
    }

    @Override
    public List<SectionKey> sections() {
        return sections;
    }

    @Override
    public long blockCount() {
        return blockCount;
    }

    /** @return her mass as Valkyrien Skies will weigh it, in kilograms */
    public double massKg() {
        return massKg;
    }

    /** @return her centre of mass, hull-relative {x, y, z} */
    public double[] centreOfMass() {
        return centre.clone();
    }

    /** @return how many of each block she is built of */
    public Map<CoscoBlocks.Block, Long> blockCounts() {
        return Map.copyOf(counts);
    }

    /**
     * How many components of each type the production discovery rules will author from her blocks
     * ({@link CoscoBlocks#componentOf}): what a scenario that streams her in may wait for discovery to
     * bring up.
     *
     * @return the counts, by component type
     */
    public Map<ComponentTypeId, Long> componentCounts() {
        Map<ComponentTypeId, Long> byType = new LinkedHashMap<>();
        for (CoscoBlocks.Block block : CoscoBlocks.Block.values()) {
            long n = counts.getOrDefault(block, 0L);
            if (n > 0) {
                CoscoBlocks.componentOf(block).ifPresent(type -> byType.merge(type, n, Long::sum));
            }
        }
        return byType;
    }

    /**
     * Every block of one kind the systems pass placed: consoles, mounts, engines, the grid.
     *
     * @param block the kind
     * @return where each one is, in the order the pass placed them
     */
    public List<SystemBlock> systemBlocks(CoscoBlocks.Block block) {
        List<SystemBlock> found = new ArrayList<>();
        for (CoscoSystems.Placed p : systems.placed()) {
            if (p.block() == block) {
                found.add(new SystemBlock(new BlockCell(p.x(), p.y(), p.z()), p.block(),
                        Optional.ofNullable(p.facing())));
            }
        }
        return found;
    }

    /**
     * Where a scenario can raise world-block drydock pylons so she stands level: under the saucer
     * round her centre of mass, which sits far forward of and above the keel, and under the keel.
     *
     * @return the columns
     */
    public List<SupportColumn> supportColumns() {
        return supports;
    }

    private List<SupportColumn> planSupports() {
        List<SupportColumn> list = new ArrayList<>();
        double d = 0.28 * shape.saucer().radius();
        for (double[] offset : new double[][] {{d, d}, {-d, d}, {d, -d}, {-d, -d}}) {
            int x = (int) Math.floor(centre[0] + offset[0]);
            int z = (int) Math.floor(centre[2] + offset[1]);
            lowest(x, z).ifPresent(cell -> list.add(new SupportColumn(cell.offset(0, -1, 0), "saucer")));
        }
        CoscoShape.Ellipsoid hull = shape.secondary();
        for (double pz : new double[] {-0.1, 0.5}) {
            int z = (int) Math.floor(hull.cz() + pz * hull.rz());
            for (int x : new int[] {-6, 5}) {
                lowest(x, z).ifPresent(cell -> list.add(new SupportColumn(cell.offset(0, -1, 0), "keel")));
            }
        }
        if (shape.tuning().compactPlan()) {
            addCompactSupports(list);
        }
        return List.copyOf(list);
    }

    /**
     * A smaller hull's drydock takes more columns than the Cosco's six (Issue #337). Her saucer pair stands
     * barely wider than her keel pair, and let go on them she slid, yawed and came to rest 7° nose-down; the
     * Cosco, on the same arrangement, settles level. A wider base under the saucer, a square of four on its
     * own centre, and a second pair under the keel, give her the base her weight needs. The Cosco's own
     * columns are not touched.
     */
    private void addCompactSupports(List<SupportColumn> list) {
        CoscoShape.Saucer saucer = shape.saucer();
        double q = 0.38 * saucer.radius();
        for (double[] offset : new double[][] {{q, q}, {-q, q}, {q, -q}, {-q, -q}}) {
            int x = (int) Math.floor(saucer.cx() + offset[0]);
            int z = (int) Math.floor(saucer.cz() + offset[1]);
            lowest(x, z).ifPresent(cell -> list.add(new SupportColumn(cell.offset(0, -1, 0), "saucer")));
        }
        CoscoShape.Ellipsoid hull = shape.secondary();
        for (double pz : new double[] {-0.55, 0.8}) {
            int z = (int) Math.floor(hull.cz() + pz * hull.rz());
            for (int x : new int[] {-6, 5}) {
                lowest(x, z).ifPresent(cell -> list.add(new SupportColumn(cell.offset(0, -1, 0), "keel")));
            }
        }
    }

    private Optional<BlockCell> lowest(int x, int z) {
        for (int y = 1; y <= bounds.max().y(); y++) {
            if (shape.inside(x, y, z)) {
                return Optional.of(new BlockCell(x, y, z));
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ one section

    @Override
    public void fillSection(SectionKey key, Sink sink) {
        SectionCanvas c = new SectionCanvas(key);
        int h = SectionCanvas.DEPTH_HALO;
        BlockRegion halo = BlockRegion.between(new BlockCell(c.x0 - h, c.y0 - h, c.z0 - h),
                new BlockCell(c.x0 + SECTION - 1 + h, c.y0 + SECTION - 1 + h, c.z0 + SECTION - 1 + h));
        List<CoscoShape.Part> parts = shape.partsMeeting(halo);
        boolean hullFeature = false;
        for (CoscoFeature feature : layout.features()) {
            if (feature.phase() == CoscoFeature.Phase.HULL && c.meets(feature.box())) {
                hullFeature = true;
                break;
            }
        }
        if (parts.isEmpty() && !hullFeature) {
            return;
        }
        boolean any = computeDepth(c, parts);
        if (any) {
            computeZones(c);
            paintBase(c);
            for (CoscoFeature feature : layout.features()) {
                if (feature.phase() != CoscoFeature.Phase.HULL && c.meets(feature.box())) {
                    feature.paint(c);
                }
            }
            paintPadsAndClearances(c, key);
            paintBulkheads(c);
        }
        for (CoscoFeature feature : layout.features()) {
            if (feature.phase() == CoscoFeature.Phase.HULL && c.meets(feature.box())) {
                feature.paint(c);
            }
        }
        if (systems != null) {
            for (CoscoSystems.Placed p : systems.in(key)) {
                c.set(p.x(), p.y(), p.z(), p.block(), p.facing());
            }
        }
        emit(c, sink);
    }

    private boolean computeDepth(SectionCanvas c, List<CoscoShape.Part> parts) {
        int span = SectionCanvas.DEPTH_SPAN;
        int h = SectionCanvas.DEPTH_HALO;
        byte[] d = c.depth;
        boolean any = false;
        for (int dx = 0; dx < span; dx++) {
            int x = c.x0 - h + dx;
            for (int dy = 0; dy < span; dy++) {
                int y = c.y0 - h + dy;
                for (int dz = 0; dz < span; dz++) {
                    int z = c.z0 - h + dz;
                    boolean in = y >= 1 && contained(parts, x, y, z);
                    d[SectionCanvas.depthIndex(dx, dy, dz)] = in ? SectionCanvas.DEEP : SectionCanvas.OUTSIDE;
                    any |= in;
                }
            }
        }
        if (!any) {
            return false;
        }
        for (byte layer = 1; layer < SectionCanvas.DEEP; layer++) {
            for (int dx = 0; dx < span; dx++) {
                for (int dy = 0; dy < span; dy++) {
                    for (int dz = 0; dz < span; dz++) {
                        int i = SectionCanvas.depthIndex(dx, dy, dz);
                        if (d[i] != SectionCanvas.DEEP) {
                            continue;
                        }
                        if (neighbourBelow(d, dx, dy, dz, layer)) {
                            d[i] = layer;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean neighbourBelow(byte[] d, int dx, int dy, int dz, byte layer) {
        int span = SectionCanvas.DEPTH_SPAN;
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] s : steps) {
            int nx = dx + s[0];
            int ny = dy + s[1];
            int nz = dz + s[2];
            if (nx < 0 || ny < 0 || nz < 0 || nx >= span || ny >= span || nz >= span) {
                continue;
            }
            if (d[SectionCanvas.depthIndex(nx, ny, nz)] == layer - 1) {
                return true;
            }
        }
        return false;
    }

    private static boolean contained(List<CoscoShape.Part> parts, int x, int y, int z) {
        for (CoscoShape.Part part : parts) {
            if (part.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    private void computeZones(SectionCanvas c) {
        for (int x = c.x0 - 1; x <= c.x0 + SECTION; x++) {
            for (int y = c.y0 - 1; y <= c.y0 + SECTION; y++) {
                for (int z = c.z0 - 1; z <= c.z0 + SECTION; z++) {
                    if (c.depth(x, y, z) == 0) {
                        c.setBelted(x, y, z, false);
                        c.setZone(x, y, z, 0);
                        continue;
                    }
                    c.setBelted(x, y, z, layout.belted(x, y, z));
                    c.setZone(x, y, z, c.interior(x, y, z) ? layout.zoneOf(x, y, z) : 0);
                }
            }
        }
    }

    // ------------------------------------------------------------------ shell and districts

    private void paintBase(SectionCanvas c) {
        SaucerPlan.Where sw = new SaucerPlan.Where();
        SecondaryPlan.Where xw = new SecondaryPlan.Where();
        NacellePlan.Where nw = new NacellePlan.Where();
        for (int x = c.x0; x < c.x0 + SECTION; x++) {
            for (int y = c.y0; y < c.y0 + SECTION; y++) {
                for (int z = c.z0; z < c.z0 + SECTION; z++) {
                    int depth = c.depth(x, y, z);
                    if (depth == 0) {
                        continue;
                    }
                    int layers = c.shellLayers(x, y, z);
                    if (depth <= layers) {
                        c.set(x, y, z, shellBlock(c, x, y, z, depth, layers));
                        continue;
                    }
                    paintInterior(c, x, y, z, sw, xw, nw);
                }
            }
        }
    }

    private CoscoBlocks.Block shellBlock(SectionCanvas c, int x, int y, int z, int depth, int layers) {
        CoscoShape.Region region = shape.regionOf(x, y, z);
        CoscoLayout.Reservation site = exteriorSites.get(new BlockCell(x, y, z));
        if (site != null && site.kind() == CoscoLayout.ReservationKind.MAIN_ENGINE) {
            return CoscoBlocks.Block.RED_GLASS;
        }
        if (site != null && site.kind() == CoscoLayout.ReservationKind.TORPEDO_MAGAZINE) {
            // A tube's magazine sits in the armour behind it; the systems pass puts the magazine block here.
            return CoscoBlocks.Block.ARMOUR;
        }
        if (depth == 1) {
            for (HullLettering.Decal decal : layout.decals) {
                HullLettering.Face face = decal.face();
                if (decal.part() == region && c.depth(x + face.nx(), y + face.ny(), z + face.nz()) == 0
                        && decal.inks(x, y, z)) {
                    return CoscoBlocks.Block.MARKING;
                }
            }
        }
        if (region == CoscoShape.Region.NACELLE_PORT || region == CoscoShape.Region.NACELLE_STARBOARD) {
            CoscoBlocks.Block glow = nacelleGlow(x, y, z, depth, region);
            if (glow != null) {
                return glow;
            }
        }
        if (region == CoscoShape.Region.SECONDARY) {
            CoscoBlocks.Block dish = dish(c, x, y, z, depth);
            if (dish != null) {
                return dish;
            }
        }
        if (site == null && !nearMount(x, y, z) && window(c, x, y, z, depth, region)) {
            return CoscoBlocks.Block.VIEWPORT;
        }
        if (depth == 1) {
            return skinDetail(c, x, y, z, region);
        }
        if (depth < layers) {
            return CoscoBlocks.Block.ARMOUR;
        }
        if (c.interior(x, y - 1, z) && Math.floorMod(x, 6) == 3 && Math.floorMod(z, 6) == 3) {
            return CoscoBlocks.Block.LIGHT_STRIP;
        }
        return CoscoBlocks.Block.SPALL_LINER;
    }

    private static long bucket(int bx, int by, int bz) {
        return ((long) bx << 42) ^ ((long) (by & 0x1FFFFF) << 21) ^ (bz & 0x1FFFFF);
    }

    private boolean nearMount(int x, int y, int z) {
        for (int bx = (x - MOUNT_CLEAR) >> 3; bx <= (x + MOUNT_CLEAR) >> 3; bx++) {
            for (int by = (y - MOUNT_CLEAR_UP) >> 3; by <= (y + MOUNT_CLEAR_UP) >> 3; by++) {
                for (int bz = (z - MOUNT_CLEAR) >> 3; bz <= (z + MOUNT_CLEAR) >> 3; bz++) {
                    for (BlockCell m : mountBuckets.getOrDefault(bucket(bx, by, bz), List.of())) {
                        if (Math.abs(m.x() - x) <= MOUNT_CLEAR && Math.abs(m.y() - y) <= MOUNT_CLEAR_UP
                                && Math.abs(m.z() - z) <= MOUNT_CLEAR) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private CoscoBlocks.Block nacelleGlow(int x, int y, int z, int depth, CoscoShape.Region region) {
        CoscoShape.Capsule n = region == CoscoShape.Region.NACELLE_PORT ? shape.portNacelle()
                : shape.starboardNacelle();
        double pz = z + 0.5;
        if (pz > n.capStartZ() + 1.0) {
            return depth == 1 ? CoscoBlocks.Block.RED_GLASS : CoscoBlocks.Block.SHROOMLIGHT;
        }
        double inboard = (x + 0.5 - n.cx()) * -Math.signum(n.cx());
        boolean band = Math.abs(y + 0.5 - n.cy()) < 0.55 * n.radius() && inboard > 0.45 * n.radius()
                && pz > n.rearZ() + 8 && pz < n.capStartZ() - 6;
        if (band) {
            if (depth == 1) {
                return Math.floorMod(z, 5) == 0 ? CoscoBlocks.Block.STRUCTURAL_RIB : CoscoBlocks.Block.BLUE_GLASS;
            }
            return CoscoBlocks.Block.SEA_LANTERN;
        }
        return null;
    }

    private CoscoBlocks.Block dish(SectionCanvas c, int x, int y, int z, int depth) {
        CoscoShape.Ellipsoid hull = shape.secondary();
        if (z + 0.5 < hull.bowZ() - hull.dishDepth() - 4) {
            return null;
        }
        double rho = Math.hypot(x + 0.5 - hull.cx(), y + 0.5 - hull.dishY());
        if (rho > hull.dishRadius() + 0.5) {
            return null;
        }
        boolean surface = false;
        for (BlockFacing f : BlockFacing.values()) {
            int nx = x + f.stepX();
            int ny = y + f.stepY();
            int nz = z + f.stepZ();
            if (c.depth(nx, ny, nz) == 0 && hull.inDish(nx, ny, nz)) {
                surface = true;
                break;
            }
        }
        if (depth == 1 && !surface) {
            return null;
        }
        if (rho > hull.dishRadius() - 1.5) {
            return CoscoBlocks.Block.ARMOUR;
        }
        if (depth > 1) {
            return CoscoBlocks.Block.SEA_LANTERN;
        }
        return ((int) (rho / 2.0)) % 2 == 0 ? CoscoBlocks.Block.SEA_LANTERN : CoscoBlocks.Block.LIGHT_BLUE_GLASS;
    }

    private boolean window(SectionCanvas c, int x, int y, int z, int depth, CoscoShape.Region region) {
        if (region == null) {
            return false;
        }
        int level = CoscoSpec.levelOf(y);
        boolean big = false;
        for (BlockRegion r : layout.bigWindows) {
            if (CoscoLayout.contains(r, x, y, z)) {
                big = true;
                break;
            }
        }
        switch (region) {
            case SAUCER -> {
                CoscoShape.Saucer s = shape.saucer();
                if (Math.abs(y + 0.5 - s.cy()) > s.rimHalf() - 1.0) {
                    return false;
                }
            }
            case SECONDARY, NECK, BRIDGE -> {
                // Any vertical stretch of these.
            }
            default -> {
                return false;
            }
        }
        if (!(big ? level >= 1 : level == 2 || level == 3)) {
            return false;
        }
        if (c.depth(x, y + 1, z) == 0 || c.depth(x, y - 1, z) == 0) {
            return false;
        }
        // Only where the skin is upright: the space outside the window is open level with it and a block
        // above and below, so no port lands on a sloping stretch of hull.
        boolean facesOut = false;
        for (BlockFacing f : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST, BlockFacing.NORTH,
            BlockFacing.SOUTH}) {
            int ox = x + f.stepX() * depth;
            int oz = z + f.stepZ() * depth;
            if (c.depth(ox, y, oz) == 0 && c.depth(ox, y + 1, oz) == 0 && c.depth(ox, y - 1, oz) == 0
                    && c.depth(x, y + 2, z) != 0 && c.depth(x, y - 2, z) != 0) {
                facesOut = true;
                break;
            }
        }
        if (!facesOut) {
            return false;
        }
        for (HullLettering.Decal decal : layout.decals) {
            if (decal.covers(x, y, z)) {
                return false;
            }
        }
        return big || Math.floorMod(x + z, 5) != 0;
    }

    private CoscoBlocks.Block skinDetail(SectionCanvas c, int x, int y, int z, CoscoShape.Region region) {
        if (region == CoscoShape.Region.SAUCER) {
            boolean horizontal = c.depth(x, y + 1, z) == 0 || c.depth(x, y - 1, z) == 0;
            if (horizontal) {
                CoscoShape.Saucer s = shape.saucer();
                double r = s.radiusOf(x, z);
                double theta = s.bearingOf(x, z);
                // Radial panel lines midway between the avenues' bearings.
                double sector = Math.PI / 8.0;
                double from = theta - sector / 2.0;
                double off = from - Math.round(from / sector) * sector;
                if (r > 0.3 * s.radius() && Math.abs(r * Math.sin(off)) < 0.5) {
                    return CoscoBlocks.Block.STRUCTURAL_RIB;
                }
                for (double ring : new double[] {0.45, 0.8}) {
                    if (Math.abs(r - ring * s.radius()) < 0.5) {
                        return CoscoBlocks.Block.STRUCTURAL_RIB;
                    }
                }
                if (c.depth(x, y + 1, z) == 0 && aztec(r, theta, s.radius())) {
                    return CoscoBlocks.Block.MARKING_LIGHT;
                }
            }
        } else if (region == CoscoShape.Region.SECONDARY) {
            if (Math.floorMod(z, 16) == 0) {
                return CoscoBlocks.Block.STRUCTURAL_RIB;
            }
        } else if (region == CoscoShape.Region.NACELLE_PORT || region == CoscoShape.Region.NACELLE_STARBOARD) {
            if (Math.floorMod(z, 12) == 0) {
                return CoscoBlocks.Block.STRUCTURAL_RIB;
            }
        } else if (region == CoscoShape.Region.BRIDGE) {
            // Plate over the bridge's armour belt, with a rib ring every deck's height.
            if (Math.floorMod(y - shape.bridgeFloor(), CoscoSpec.DECK_PITCH) == 0) {
                return CoscoBlocks.Block.STRUCTURAL_RIB;
            }
        }
        return CoscoBlocks.Block.HULL_PLATE;
    }

    /**
     * A sparse aztec of lighter panels on the saucer's top: tiles about seven blocks square, bounded by
     * rings and radial lines so they sit square to the ribs, each with a margin of plain plate, and about
     * one in five lit in a staggered pattern.
     */
    private static boolean aztec(double r, double theta, double radius) {
        if (r < 0.32 * radius || r > 0.95 * radius) {
            return false;
        }
        double size = 7.0;
        int ring = (int) Math.floor(r / size);
        double arc = theta * (ring + 0.5);
        int around = (int) Math.floor(arc);
        double radial = r / size - ring;
        double along = arc - around;
        if (radial < 0.15 || radial > 0.85 || along < 0.15 || along > 0.85) {
            return false;
        }
        int tile = Math.floorMod(ring * 7 + around * 3, 11);
        return tile == 0 || tile == 5;
    }

    private void paintInterior(SectionCanvas c, int x, int y, int z, SaucerPlan.Where sw, SecondaryPlan.Where xw,
            NacellePlan.Where nw) {
        int level = CoscoSpec.levelOf(y);
        boolean light = Math.floorMod(x, 6) == 3 && Math.floorMod(z, 6) == 3;
        CoscoShape.Region region = shape.planRegionOf(x, y, z);
        if (region == null) {
            return;
        }
        switch (region) {
            case SAUCER -> {
                layout.saucer.locate(x, y, z, sw);
                if (sw.kind == SaucerPlan.Kind.CORE) {
                    boolean column = (x == -1 || x == 0) && (z == layout.czi || z == layout.czi - 1);
                    if (column) {
                        c.set(x, y, z, CoscoBlocks.Block.SEA_LANTERN);
                    } else if (level == 0) {
                        c.set(x, y, z, light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                    }
                    return;
                }
                if (level == 0) {
                    int floor = y;
                    if (sw.kind == SaucerPlan.Kind.ROOM) {
                        SaucerPlan.Merge merge = layout.saucer.mergeAt(floor, sw.band, sw.sector, sw.half);
                        if (merge != null && merge.floors().contains(floor)
                                && merge.floors().contains(floor - CoscoSpec.DECK_PITCH)) {
                            return;
                        }
                    }
                    boolean channel = false;
                    if (sw.kind == SaucerPlan.Kind.CORRIDOR) {
                        SaucerPlan.Band band = layout.saucer.bands().get(sw.band);
                        channel = Math.abs(sw.r - band.mid()) < 0.5;
                    } else if (sw.kind == SaucerPlan.Kind.AVENUE) {
                        channel = Math.abs(sw.offAvenue) < 0.5;
                    }
                    c.set(x, y, z, channel ? CoscoBlocks.Block.GRATE
                            : light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                    return;
                }
                if (sw.kind == SaucerPlan.Kind.WALL) {
                    c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
                }
            }
            case SECONDARY -> {
                layout.secondary.locate(x, y, z, xw);
                if (level == 0) {
                    boolean channel = (xw.kind == SecondaryPlan.Kind.SPINE && x == 0)
                            || (xw.kind == SecondaryPlan.Kind.SIDE && SecondaryPlan.portX(x) == 14)
                            || (xw.kind == SecondaryPlan.Kind.CROSS
                                    && z == layout.secondary.crossCorridor(xw.zone)[0] + 1);
                    c.set(x, y, z, channel ? CoscoBlocks.Block.GRATE
                            : light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                    return;
                }
                if (xw.kind == SecondaryPlan.Kind.WALL) {
                    c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
                }
            }
            case NECK -> {
                NeckPlan.Kind kind = layout.neck.locate(x, y, z);
                if (level == 0) {
                    c.set(x, y, z, kind == NeckPlan.Kind.CORRIDOR && x == 0 ? CoscoBlocks.Block.GRATE
                            : light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                    return;
                }
                if (kind == NeckPlan.Kind.WALL) {
                    c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
                }
            }
            case NACELLE_PORT, NACELLE_STARBOARD -> {
                NacellePlan plan = region == CoscoShape.Region.NACELLE_PORT ? layout.portNacelle
                        : layout.starboardNacelle;
                plan.locate(x, y, z, nw);
                if (level == 0) {
                    boolean channel = nw.kind == NacellePlan.Kind.SPINE && plan.localX(x) == plan.axis();
                    c.set(x, y, z, channel ? CoscoBlocks.Block.GRATE
                            : light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                    return;
                }
                if (nw.kind == NacellePlan.Kind.WALL) {
                    c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
                }
            }
            default -> {
                if (level == 0) {
                    c.set(x, y, z, light ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.CATWALK);
                }
            }
        }
    }

    // ------------------------------------------------------------------ pads, clearances, bulkheads

    private void paintPadsAndClearances(SectionCanvas c, SectionKey key) {
        for (CoscoLayout.Reservation pad : padCells.getOrDefault(key, List.of())) {
            BlockCell cell = pad.cell();
            if (c.interior(cell.x(), cell.y(), cell.z()) || c.shell(cell.x(), cell.y(), cell.z())) {
                c.set(cell.x(), cell.y(), cell.z(), CoscoBlocks.Block.LIGHT_BLUE_CONCRETE);
            }
        }
        for (SectionKey k : new SectionKey[] {key, new SectionKey(key.x(), key.y() - 1, key.z())}) {
            for (CoscoLayout.Reservation pad : padCells.getOrDefault(k, List.of())) {
                BlockCell cell = pad.cell();
                for (int level = 1; level <= 3; level++) {
                    if (c.contains(cell.x(), cell.y() + level, cell.z())
                            && c.interior(cell.x(), cell.y() + level, cell.z())) {
                        c.clear(cell.x(), cell.y() + level, cell.z());
                    }
                }
            }
        }
        for (BlockCell cell : clearCells.getOrDefault(key, List.of())) {
            if (c.interior(cell.x(), cell.y(), cell.z())) {
                c.clear(cell.x(), cell.y(), cell.z());
            }
        }
    }

    private void paintBulkheads(SectionCanvas c) {
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
        List<int[]> doors = new ArrayList<>();
        List<int[]> walls = new ArrayList<>();
        for (int x = c.x0; x < c.x0 + SECTION; x++) {
            for (int y = c.y0; y < c.y0 + SECTION; y++) {
                for (int z = c.z0; z < c.z0 + SECTION; z++) {
                    int zone = c.zone(x, y, z);
                    if (zone == 0 || c.marked(x, y, z, SectionCanvas.MARK_EXEMPT)) {
                        continue;
                    }
                    boolean lower = false;
                    boolean lowerPassage = false;
                    for (int i = 0; i < steps.length; i++) {
                        int nx = x + steps[i][0];
                        int ny = y + steps[i][1];
                        int nz = z + steps[i][2];
                        int other = c.zone(nx, ny, nz);
                        if (other != 0 && other < zone) {
                            lower = true;
                            // A door is walked straight through, so the cell beyond it must be inside
                            // her, in the door's own zone. Where a corridor runs into her curving skin the
                            // far side is shell, and a door there would join the corridor to nothing — a
                            // door that separates no two rooms, which no automatic policy can govern.
                            int ox = x - steps[i][0];
                            int oz = z - steps[i][2];
                            if (i < 4 && layout.passage(nx, ny, nz) && c.zone(ox, y, oz) == zone) {
                                lowerPassage = true;
                            }
                        }
                    }
                    if (!lower) {
                        continue;
                    }
                    int level = CoscoSpec.levelOf(y);
                    boolean door = (level == 1 || level == 2) && lowerPassage && c.isEmpty(x, y, z)
                            && layout.passage(x, y, z);
                    (door ? doors : walls).add(new int[] {x, y, z});
                }
            }
        }
        for (int[] cell : walls) {
            c.set(cell[0], cell[1], cell[2], CoscoBlocks.Block.BULKHEAD);
            c.mark(cell[0], cell[1], cell[2], SectionCanvas.MARK_BAND);
        }
        for (int[] cell : doors) {
            c.set(cell[0], cell[1], cell[2], CoscoBlocks.Block.BLAST_DOOR);
            c.mark(cell[0], cell[1], cell[2], SectionCanvas.MARK_BAND);
        }
    }

    private void emit(SectionCanvas c, Sink sink) {
        for (int y = c.y0; y < c.y0 + SECTION; y++) {
            for (int x = c.x0; x < c.x0 + SECTION; x++) {
                for (int z = c.z0; z < c.z0 + SECTION; z++) {
                    CoscoBlocks.Block block = c.get(x, y, z);
                    if (block != null) {
                        BlockFacing facing = c.facing(x, y, z);
                        sink.place(x, y, z, block.id(), Optional.ofNullable(facing));
                    }
                }
            }
        }
    }
}

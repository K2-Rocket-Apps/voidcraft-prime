package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.CrushProgress;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Measured, target-local normal contact geometry, anchored to a validated first-contact witness. */
public final class ContactPatch {
    public static final int MAX_CELLS = CollisionCaps.CELLS_CEILING;
    public static final double MAX_DEPTH_METRES = 64;
    static final double MAX_RADIUS_METRES = 128;
    static final Comparator<BlockCell> CELL_ORDER = Comparator.comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);

    /**
     * Resolve the whole measured face against one revision before imposing a page limit. A buried
     * neighbour cannot share the force. An unreadable one must delay the survey, since ignoring
     * it could increase pressure on every other column.
     */
    static Optional<List<Column>> exposed(List<Column> measured, ContactCrushView view, ShipHandle target,
            ContactCrushView.Revision revision, TickStamp tick) {
        var exposed = new ArrayList<Column>();
        for (var column : measured) {
            var read = view.sample(target, revision, column.exterior(), tick);
            if (!read.isAvailable()) { return Optional.empty(); }
            var cell = read.orElseThrow();
            if (cell.surface() == dev.voidcraft.domain.surface.SurfaceCellState.EXTERIOR
                    && cell.material().contact()) {
                exposed.add(column);
            }
        }
        return Optional.of(List.copyOf(exposed));
    }

    /** A scrape only wears the first metre of the surface that can be processed this tick. */
    static List<Column> track(List<Column> exposed, CollisionCaps caps) {
        return exposed.stream().limit(caps.maxCellsPerPatch()).map(c -> new Column(c.exterior(), c.centroid(),
                c.areaSquareMetres(), Math.min(1.0, c.depthMetres()), c.firstFraction())).toList();
    }

    /**
     * One disjoint portion of the measured manifold. The geometry producer clips the contact area and travel to
     * the intruder's actual occupied sweep. The centroid represents that area during the bounded local walk.
     */
    public record Column(BlockCell exterior, WorldPoint centroid, double areaSquareMetres, double depthMetres,
            double firstFraction) {
        public Column {
            Objects.requireNonNull(exterior);
            Objects.requireNonNull(centroid);
            if (!(areaSquareMetres > 0 && areaSquareMetres <= 2)
                    || !(depthMetres > 0 && depthMetres <= MAX_DEPTH_METRES)
                    || !(firstFraction >= 0 && firstFraction <= 1)) {
                throw new IllegalArgumentException("column is outside the measured contact bounds");
            }
        }
    }

    record Span(BlockCell cell, double from, double to) { }

    record Path(Column column, ModelPoint entry, List<Span> spans) {
        boolean intersects(Span span, ModelVector normal, BlockCollisionBox shape) {
            if (BlockCollisionBox.FULL_CELL.equals(shape)) {
                return true;
            }
            ModelVector p = entry.minus(span.cell().cornerInModel());
            double from = Math.max(span.from(), Math.max(lower(p.x(), normal.x(), shape.minX(), shape.maxX()),
                    Math.max(lower(p.y(), normal.y(), shape.minY(), shape.maxY()),
                            lower(p.z(), normal.z(), shape.minZ(), shape.maxZ()))));
            double to = Math.min(span.to(), Math.min(upper(p.x(), normal.x(), shape.minX(), shape.maxX()),
                    Math.min(upper(p.y(), normal.y(), shape.minY(), shape.maxY()),
                            upper(p.z(), normal.z(), shape.minZ(), shape.maxZ()))));
            return to > from;
        }

        private static double lower(double p, double n, double min, double max) {
            if (direction(n) == 0) {
                return p >= min && p <= max ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            }
            return ((n > 0 ? min : max) - p) / n;
        }

        private static double upper(double p, double n, double min, double max) {
            if (direction(n) == 0) {
                return p >= min && p <= max ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
            }
            return ((n > 0 ? max : min) - p) / n;
        }
    }

    private final EpisodeId episode;
    private final int ordinal;
    private final ShipHandle target;
    private final ContactSource source;
    private final ShipFrame frame;
    private final long frameVersion;
    private final long witnessCallback;
    private final WorldPoint worldCentroid;
    private final ModelPoint localCentroid;
    private final WorldVector worldNormal;
    private final ModelVector inwardNormal;
    private final double areaSquareMetres;
    private final double closingSpeed;
    private final WorldVector tangentialVelocity;
    private final double pressurePa;
    private final List<Path> paths;
    /** Issue #676 (C9): a sliding contact's surface track, crushed in shear one surface layer deep. */
    private final boolean scrape;
    private final boolean transmitted;

    /** Restore the coordinate binding only. A new resident read supplies every plan cell. */
    ContactPatch(EpisodeRecord record, boolean sideA, CrushProgress.Side saved) {
        episode = record.id();
        ordinal = saved.ordinal();
        var anchor = record.patches().get(ordinal);
        target = sideA ? record.a() : record.b().orElseThrow();
        source = record.b().isEmpty() ? ContactSource.terrain(episode.dimension(), anchor.cellB())
                : ContactSource.ship(episode.dimension(), sideA ? record.b().get() : record.a(),
                        saved.responsibility());
        var point = sideA ? anchor.pointA() : anchor.pointB().orElseThrow();
        frame = new ShipFrame(episode.dimension(), point, anchor.world(), saved.orientation(), 1);
        frameVersion = saved.frameVersion();
        witnessCallback = episode.firstCallback();
        worldNormal = sideA ? anchor.normal() : anchor.normal().scaled(-1);
        inwardNormal = frame.toModel(worldNormal);
        localCentroid = saved.centre();
        worldCentroid = frame.toWorld(localCentroid);
        areaSquareMetres = saved.area();
        closingSpeed = saved.closing();
        tangentialVelocity = WorldVector.ZERO;
        pressurePa = 0;
        scrape = false;
        transmitted = true;
        paths = List.of();
    }

    /** Face-connected structural loads inherit their original contact identity and local direction. */
    ContactPatch(ContactPatch origin, List<Column> cells, double pressure, boolean opening) {
        if (origin.scrape || cells.isEmpty() || cells.size() > MAX_CELLS || !(pressure > 0)
                || !Double.isFinite(pressure)) {
            throw new IllegalArgumentException("invalid transmitted load");
        }
        episode = origin.episode;
        ordinal = origin.ordinal;
        target = origin.target;
        source = origin.source;
        frame = origin.frame;
        frameVersion = origin.frameVersion;
        witnessCallback = origin.witnessCallback;
        worldNormal = origin.worldNormal;
        inwardNormal = origin.inwardNormal;
        closingSpeed = origin.closingSpeed;
        tangentialVelocity = origin.tangentialVelocity;
        pressurePa = pressure;
        scrape = false;
        transmitted = !opening;
        areaSquareMetres = cells.stream().mapToDouble(Column::areaSquareMetres).sum();
        var weighted = WorldVector.ZERO;
        var loaded = new ArrayList<Path>();
        for (var cell : cells) {
            weighted = weighted.plus(cell.centroid().minus(origin.worldCentroid).scaled(cell.areaSquareMetres()));
            loaded.add(new Path(cell, frame.toModel(cell.centroid()), List.of(new Span(cell.exterior(), 0, 1))));
        }
        paths = List.copyOf(loaded);
        worldCentroid = origin.worldCentroid.plus(weighted.scaled(1 / areaSquareMetres));
        localCentroid = frame.toModel(worldCentroid);
    }

    boolean transmitted() { return transmitted; }

    /**
     * Binds server-measured manifold columns to the witness's pose and motion. A2's point witness alone supplies
     * neither an area nor an intrusion depth. Both must come from a resident geometry producer.
     */
    public static ContactPatch capture(EpisodeRecord episode, int ordinal, ShipHandle target, CollisionWitness witness,
            double pressurePa, List<Column> columns) {
        return capture(episode, ordinal, target, witness, pressurePa, columns, CollisionCaps.DEFAULTS);
    }

    public static ContactPatch capture(EpisodeRecord episode, int ordinal, ShipHandle target, CollisionWitness witness,
            double pressurePa, List<Column> columns, CollisionCaps caps) {
        return new ContactPatch(episode, ordinal, target, witness, pressurePa, columns, caps.maxCellsPerPatch(), false);
    }

    /**
     * Issue #676 (C9): a sliding contact's track at a later step of the same episode. It names the same pair and
     * dimension, its witness is at or after the episode's first, and its columns are the surface cells entered along
     * the track, each one cell deep: the work is spent in shear, surface first, never as a round hole.
     *
     * @param episode the episode the slide belongs to
     * @param target the hull whose surface is worn
     * @param witness the step's witness
     * @param pressurePa the tangential (friction) pressure on the track
     * @param columns the track's surface columns, each at most one cell deep
     * @param caps the cell caps
     * @return the track patch
     */
    public static ContactPatch scrape(EpisodeRecord episode, ShipHandle target, CollisionWitness witness,
            double pressurePa, List<Column> columns, CollisionCaps caps) {
        for (Column column : columns) {
            if (column.depthMetres() > 1.0) {
                throw new IllegalArgumentException("a scrape wears one surface layer at a time");
            }
        }
        return new ContactPatch(episode, 0, target, witness, pressurePa, columns, caps.maxCellsPerPatch(), true);
    }

    private ContactPatch(EpisodeRecord admitted, int ordinal, ShipHandle target, CollisionWitness witness,
            double pressurePa, List<Column> columns, int maxCells, boolean scrape) {
        this.scrape = scrape;
        this.transmitted = false;
        this.episode = admitted.id();
        this.target = Objects.requireNonNull(target);
        CollisionWitness.Body a = witness.bodyA();
        CollisionWitness.Body b = witness.bodyB() instanceof CollisionWitness.Body body ? body : null;
        var other = Optional.ofNullable(b).map(body -> body.before().kinematics().ship());
        if (!episode.dimension().equals(witness.dimension())
                || !admitted.a().equals(a.before().kinematics().ship())
                || !admitted.b().equals(other) || ordinal < 0 || ordinal >= admitted.patches().size()
                || (scrape ? a.after().callback() < episode.firstCallback()
                        : episode.firstCallback() != a.after().callback())
                || !(pressurePa >= 0 && pressurePa <= Double.MAX_VALUE / 2)
                || columns.isEmpty() || columns.size() > maxCells) {
            throw new IllegalArgumentException("invalid patch binding or geometry");
        }
        var anchor = admitted.patches().get(ordinal);
        BlockCell otherCell = b == null ? ((CollisionWitness.Terrain) witness.bodyB()).cell() : b.cell();
        if (!scrape && (!anchor.cellA().equals(a.cell()) || !anchor.cellB().equals(otherCell)
                || !anchor.world().equals(witness.point()) || !anchor.normal().equals(witness.normal()))) {
            throw new IllegalArgumentException("witness does not match the episode patch");
        }
        boolean targetIsA = target.equals(a.before().kinematics().ship());
        CollisionWitness.Body body = targetIsA ? a : b;
        if (body == null || !target.equals(body.before().kinematics().ship())) {
            throw new IllegalArgumentException("witness does not name the target incarnation");
        }
        CollisionWitness.Body otherBody = targetIsA ? b : a;
        this.source = otherBody == null ? ContactSource.terrain(witness.dimension(), otherCell)
                : ContactSource.ship(witness.dimension(), otherBody.before().kinematics().ship(),
                        ContactResponsibility.of(witness, targetIsA));
        this.ordinal = ordinal;
        this.frame = body.contactFrame();
        this.frameVersion = body.before().frameVersion();
        this.witnessCallback = body.after().callback();
        this.worldNormal = targetIsA ? witness.normal() : witness.normal().scaled(-1);
        this.inwardNormal = frame.toModel(worldNormal);
        this.closingSpeed = witness.closingSpeed();
        var relativeVelocity = a.preContactPointVelocity().minus(b == null
                ? WorldVector.ZERO : b.preContactPointVelocity());
        relativeVelocity = relativeVelocity.scaled(targetIsA ? -1 : 1);
        this.tangentialVelocity = relativeVelocity.minus(worldNormal.scaled(relativeVelocity.dot(worldNormal)));
        this.pressurePa = pressurePa;

        var ordered = new ArrayList<>(columns);
        ordered.sort(Comparator.comparingDouble(Column::firstFraction).thenComparing(Column::exterior, CELL_ORDER));
        var claimed = new HashSet<BlockCell>();
        var traces = new ArrayList<Path>(ordered.size());
        WorldVector weighted = WorldVector.ZERO;
        double area = 0;
        boolean anchored = false;
        for (Column column : ordered) {
            var offset = column.centroid().minus(witness.point());
            if (offset.length() > MAX_RADIUS_METRES) {
                throw new IllegalArgumentException("contact column is outside the local manifold");
            }
            ModelPoint entry = frame.toModel(column.centroid());
            List<Span> spans = trace(column, entry, inwardNormal);
            for (Span span : spans) {
                if (claimed.size() == maxCells || !claimed.add(span.cell())) {
                    throw new IllegalArgumentException("overlapping or oversized contact columns");
                }
            }
            anchored |= column.exterior().equals(body.cell());
            traces.add(new Path(column, entry, spans));
            area += column.areaSquareMetres();
            weighted = weighted.plus(offset.scaled(column.areaSquareMetres()));
        }
        if (!anchored) {
            throw new IllegalArgumentException("patch does not include its witnessed exterior cell");
        }
        this.areaSquareMetres = area;
        this.worldCentroid = witness.point().plus(weighted.scaled(1 / area));
        this.localCentroid = frame.toModel(worldCentroid);
        this.paths = List.copyOf(traces);
    }

    static List<Span> trace(Column column, ModelPoint entry, ModelVector normal) {
        BlockCell cell = column.exterior();
        requireInCell(entry.x(), cell.x());
        requireInCell(entry.y(), cell.y());
        requireInCell(entry.z(), cell.z());
        int dx = direction(normal.x());
        int dy = direction(normal.y());
        int dz = direction(normal.z());
        List<Span> result = new ArrayList<>();
        double travelled = 0;
        while (travelled < column.depthMetres()) {
            double x = boundary(entry.x(), cell.x(), dx, normal.x());
            double y = boundary(entry.y(), cell.y(), dy, normal.y());
            double z = boundary(entry.z(), cell.z(), dz, normal.z());
            double exit = Math.min(x, Math.min(y, z));
            if (exit <= travelled) {
                throw new IllegalArgumentException("contact column does not enter its exterior cell");
            }
            result.add(new Span(cell, travelled, Math.min(exit, column.depthMetres())));
            if (exit >= column.depthMetres()) {
                break;
            }
            // At an exact edge/corner, the sideways cells have zero chord length.
            cell = new BlockCell(Math.addExact(cell.x(), x == exit ? dx : 0),
                    Math.addExact(cell.y(), y == exit ? dy : 0), Math.addExact(cell.z(), z == exit ? dz : 0));
            travelled = exit;
        }
        return List.copyOf(result);
    }

    private static void requireInCell(double p, int cell) {
        if (p < cell - 1e-8 || p > cell + 1.0 + 1e-8) {
            throw new IllegalArgumentException("column centroid is outside its exterior cell");
        }
    }

    private static int direction(double component) {
        return Math.abs(component) < 1e-12 ? 0 : component > 0 ? 1 : -1;
    }

    private static double boundary(double entry, int cell, int direction, double component) {
        return direction == 0 ? Double.POSITIVE_INFINITY : (cell + (direction > 0 ? 1.0 : 0) - entry) / component;
    }

    public EpisodeId episode() { return episode; }
    public int ordinal() { return ordinal; }
    public ShipHandle target() { return target; }
    public ContactSource source() { return source; }
    public ShipFrame frame() { return frame; }
    public long frameVersion() { return frameVersion; }
    public long witnessCallback() { return witnessCallback; }
    public WorldPoint worldCentroid() { return worldCentroid; }
    public ModelPoint localCentroid() { return localCentroid; }
    public WorldVector worldNormal() { return worldNormal; }
    public ModelVector inwardNormal() { return inwardNormal; }
    public double areaSquareMetres() { return areaSquareMetres; }
    public double closingSpeed() { return closingSpeed; }
    public double firstFraction() { return paths.isEmpty() ? 0 : paths.get(0).column().firstFraction(); }
    public WorldVector tangentialVelocity() { return tangentialVelocity; }
    public double pressurePa() { return pressurePa; }
    public List<Column> columns() { return paths.stream().map(Path::column).toList(); }
    List<Path> paths() { return paths; }
    /** @return whether this is a slide's surface track (C9), crushed in shear */
    public boolean scrape() { return scrape; }
}

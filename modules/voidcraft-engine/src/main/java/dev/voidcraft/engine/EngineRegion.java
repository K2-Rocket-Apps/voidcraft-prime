package dev.voidcraft.engine;

import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.PlaneSums;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.engine.solver.Outside;
import dev.voidcraft.engine.solver.OutsideSum;
import dev.voidcraft.engine.solver.FreeMotion;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A piece of space with bodies in it. It steps them 60 times a second and says what changed. It has no static state:
 * the same input gives the same result in any program, on any number of threads.
 *
 * <p>One thread at a time may add, change and step. Any thread may read {@link #view()}.
 *
 * <p>Bodies move and turn freely here and never touch each other or the ground yet. The rule by which blocks push back
 * and break is not in this class so far, and neither is the drag of outside forces.
 */
public final class EngineRegion {

    /** The name the totals of force frames are reported under. */
    public static final String ENGINES = "engines";

    private final RegionConfig config;
    private final MaterialTable table;
    private final GroundSource ground;
    private final List<OutsideForce> outside;
    private final SortedMap<BodyId, EngineBody> bodies = new TreeMap<>();
    private final Map<BodyId, HeldFrame> frames = new TreeMap<>();
    private final List<Change> between = new ArrayList<>();
    private long step;
    private long goneTwice;
    private long lastId;
    private volatile RegionView view = new RegionView(0L, new TreeMap<>());

    /** A force frame and how many more steps it may be used in. */
    private record HeldFrame(ForceFrame frame, int stepsLeft) {
    }

    public EngineRegion(RegionConfig config, MaterialTable table, GroundSource ground, List<OutsideForce> outside) {
        this.config = Objects.requireNonNull(config, "config");
        this.table = Objects.requireNonNull(table, "table");
        this.ground = Objects.requireNonNull(ground, "ground");
        this.outside = List.copyOf(outside);
    }

    public RegionConfig config() {
        return config;
    }

    public MaterialTable table() {
        return table;
    }

    public GroundSource ground() {
        return ground;
    }

    /** Every body as the last finished step left it. */
    public RegionView view() {
        return view;
    }

    /** Adds a body between two steps. Its number must be higher than every number used before. */
    public void add(BodyStart start) {
        if (start.id().value() <= lastId) {
            throw new IllegalArgumentException(start.id() + " comes after body " + lastId + " was used");
        }
        bodies.put(start.id(), new EngineBody(start, table));
        lastId = start.id().value();
        between.add(new Change.Added(step + 1, start.id()));
        publish(new TreeMap<>());
    }

    /** Takes a body out between two steps. */
    public void remove(BodyId id) {
        body(id);
        bodies.remove(id);
        frames.remove(id);
        between.add(new Change.Removed(step + 1, id));
        publish(new TreeMap<>());
    }

    /** Puts a block in a body between two steps. Returns false when a block is there already. */
    public boolean placeCell(BodyId id, BlockCell cell, BlockTypeId block) {
        EngineBody body = body(id);
        if (!body.place(cell, table.number(block, Place.HULL))) {
            return false;
        }
        body.activity(Activity.AWAKE);
        between.add(new Change.CellPlaced(step + 1, id, cell, block));
        publish(new TreeMap<>());
        return true;
    }

    /** Takes a block out of a body between two steps. A block that is gone already is counted and changes nothing. */
    public boolean removeCell(BodyId id, BlockCell cell) {
        EngineBody body = body(id);
        int material = body.materialAt(cell.x(), cell.y(), cell.z());
        if (material == 0) {
            goneTwice++;
            return false;
        }
        if (body.cellCount() == 1) {
            throw new IllegalArgumentException("the last block of " + id + " goes with the body: remove the body");
        }
        body.remove(cell);
        body.activity(Activity.AWAKE);
        between.add(new Change.CellLost(step + 1, id, cell, table.row(material).block(), LossCause.TAKEN,
                Optional.empty(), Optional.empty()));
        publish(new TreeMap<>());
        return true;
    }

    /** What is in a cell of a body: a block of her own, another body, ground, or nothing. */
    public CellUse cellUse(BodyId id, BlockCell cell) {
        return CellUse.FREE;
    }

    /** Puts a cell back that the server refused to break. Returns false when a block is there already. */
    public boolean giveBack(BodyId id, BlockCell cell, BlockTypeId block) {
        return false;
    }

    /** How often a caller gave a cell back. */
    public long givenBack() {
        return 0;
    }

    /** Sets what a body carries besides her cells. She keeps her speed, and she wakes. */
    public void loads(BodyId id, List<CarriedLoad> loads) {
        EngineBody body = body(id);
        body.loads(loads);
        body.activity(Activity.AWAKE);
        publish(new TreeMap<>());
    }

    /** Sets how worn a cell is, 0 to 1. This moves none of its faces. */
    public void wear(BodyId id, BlockCell cell, double wear) {
        EngineBody body = body(id);
        CellDepth depth = body.depthAt(cell.x(), cell.y(), cell.z());
        body.damage(cell, wear, depth);
        between.add(new Change.CellDamaged(step + 1, id, cell, wear, depth));
    }

    /** How many blocks each whole plane across a body has, for the three axes. */
    public List<PlaneSums> planes(BodyId id) {
        EngineBody body = body(id);
        return List.of(new PlaneSums(id, BlockFacing.EAST, body.low(0), body.planes(0)),
                new PlaneSums(id, BlockFacing.UP, body.low(1), body.planes(1)),
                new PlaneSums(id, BlockFacing.SOUTH, body.low(2), body.planes(2)));
    }

    /** How often a caller took away a cell that was gone already. */
    public long goneTwice() {
        return goneTwice;
    }

    /** One step of a sixtieth of a second for every body. */
    public StepResult step(StepInput input) {
        for (ForceFrame frame : input.forces()) {
            HeldFrame held = frames.get(frame.body());
            if (held == null || frame.number() > held.frame().number()) {
                body(frame.body());
                frames.put(frame.body(), new HeldFrame(frame, config.forceFrameSteps()));
            }
        }
        step++;
        SortedMap<BodyId, List<OutsideTotal>> totals = new TreeMap<>();
        for (EngineBody body : bodies.values()) {
            totals.put(body.id(), move(body));
            body.stepFinished();
        }
        List<Change> changes = List.copyOf(between);
        between.clear();
        publish(totals);
        return new StepResult(view, changes, List.of(), List.of());
    }

    /** One server tick: as many steps as the config says. */
    public TickResult tick(StepInput input) {
        List<StepResult> steps = new ArrayList<>();
        for (int count = 0; count < config.stepsPerTick(); count++) {
            steps.add(step(input));
        }
        return new TickResult(steps, List.of());
    }

    private List<OutsideTotal> move(EngineBody body) {
        if (body.fixed()) {
            return List.of();
        }
        FreeMotion motion = new FreeMotion(body.motion(), body.mass(), RegionConfig.STEP, outside(body), true);
        OutsideSum sum = new OutsideSum();
        body.motion(motion.finish());
        motion.report(sum);
        return sum.list();
    }

    /** Everything that pushes on a body in this step besides contacts. */
    private Outside outside(EngineBody body) {
        List<Outside.Kick> kicks = new ArrayList<>();
        List<Outside.Load> loads = new ArrayList<>();
        HeldFrame held = frames.get(body.id());
        if (held != null && held.stepsLeft() > 0) {
            ForceFrame frame = held.frame();
            loads.add(new Outside.Load(ENGINES, new OutsideLoad(frame.force(), frame.turning(), DragTable.NONE), true));
            if (held.stepsLeft() == config.forceFrameSteps()) {
                kicks.add(new Outside.Kick(ENGINES + ", at once", frame.push(), frame.twist()));
            }
            frames.put(body.id(), new HeldFrame(frame, held.stepsLeft() - 1));
        }
        for (OutsideForce force : outside) {
            loads.add(new Outside.Load(force.name(), force.on(body.motion(), body.mass()), false));
        }
        return new Outside(kicks, loads);
    }

    private EngineBody body(BodyId id) {
        EngineBody body = bodies.get(id);
        if (body == null) {
            throw new IllegalArgumentException("there is no " + id);
        }
        return body;
    }

    private void publish(SortedMap<BodyId, List<OutsideTotal>> totals) {
        SortedMap<BodyId, BodyView> views = new TreeMap<>();
        for (EngineBody body : bodies.values()) {
            views.put(body.id(), body.view(List.of(), totals.getOrDefault(body.id(), List.of())));
        }
        view = new RegionView(step, views);
    }
}

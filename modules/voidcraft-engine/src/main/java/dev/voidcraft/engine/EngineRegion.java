package dev.voidcraft.engine;

import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.PlaneSums;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.engine.memory.GroupMemory;
import dev.voidcraft.engine.solver.Outside;
import dev.voidcraft.engine.solver.RegionSolver;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A piece of space with bodies in it. It steps them 60 times a second and says what changed. It has no static state:
 * the same input gives the same result in any program, on any number of threads.
 *
 * <p>One thread at a time may add, change and step. Any thread may read {@link #view()}.
 *
 * <p>How bodies push each other and break is worked out by {@link RegionSolver}. docs/ship-engine-contact.md explains
 * it.
 */
public final class EngineRegion {

    /** The name the totals of force frames are reported under. */
    public static final String ENGINES = "engines";

    private final RegionConfig config;
    private final MaterialTable table;
    private final GroundSource ground;
    private final List<OutsideForce> outside;
    private final RegionSolver solver;
    /** Bodies the caller added or changed since the last step. Overlap they have now was not caused by motion. */
    private final Set<BodyId> changed = new HashSet<>();
    /** Blocks the caller took out since the last step. What hung on them may be loose now. */
    private final Map<BodyId, Set<BlockCell>> taken = new HashMap<>();
    private final SortedMap<BodyId, EngineBody> bodies = new TreeMap<>();
    private final Map<BodyId, HeldFrame> frames = new TreeMap<>();
    private final List<Change> between = new ArrayList<>();
    /** What the engines of each body did in the last step. She may not go to rest in a step in which that changed. */
    private final Map<BodyId, OutsideLoad> engines = new HashMap<>();
    /** What pushed on each body that rests when she went to rest. When that changes she wakes. */
    private final Map<BodyId, List<OutsideLoad>> restsUnder = new HashMap<>();
    /** Bodies that rested and have to wake in the next step. */
    private final Map<BodyId, WakeCause> woken = new HashMap<>();
    /** Bodies that had to wait when the others took the last step. */
    private final Set<BodyId> waiting = new HashSet<>();
    private long step;
    private long goneTwice;
    private long givenBack;
    private long lastId;
    private volatile RegionView view = new RegionView(0L, new TreeMap<>());

    /**
     * A force frame, how many more steps it may be used in, and the push that has not been given yet, or null. Both
     * count in the body's own steps, so a body that has to wait loses nothing.
     */
    private record HeldFrame(ForceFrame frame, int stepsLeft, Outside.Kick kick) {
    }

    public EngineRegion(RegionConfig config, MaterialTable table, GroundSource ground, List<OutsideForce> outside) {
        this.config = Objects.requireNonNull(config, "config");
        this.table = Objects.requireNonNull(table, "table");
        this.ground = Objects.requireNonNull(ground, "ground");
        this.outside = List.copyOf(outside);
        this.solver = new RegionSolver(config, table, ground);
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

    /** The next number that was never used. A piece that breaks off takes one as well. */
    public BodyId nextId() {
        return new BodyId(lastId + 1);
    }

    /** Adds a body between two steps. Its number must be higher than every number used before. */
    public void add(BodyStart start) {
        if (start.id().value() <= lastId) {
            throw new IllegalArgumentException(start.id() + " comes after body " + lastId + " was used");
        }
        bodies.put(start.id(), new EngineBody(start, table));
        lastId = start.id().value();
        changed.add(start.id());
        between.add(new Change.Added(step + 1, start.id()));
        publish();
    }

    /** A body as it is now, as if it were new: its blocks, what it carries, where it is and how it moves. */
    public BodyStart start(BodyId id) {
        return body(id).start();
    }

    /** What is remembered of the crash a body belongs to, for all bodies in it. */
    public GroupMemory remember(BodyId id) {
        body(id);
        return new GroupMemory(List.of(id), table.name() + " v" + table.version(), List.of());
    }

    /** Puts back what was remembered of a crash. Its bodies have to be here already. */
    public void recall(GroupMemory memory) {
        publish();
    }

    /** Takes a body out between two steps. */
    public void remove(BodyId id) {
        body(id);
        bodies.remove(id);
        frames.remove(id);
        engines.remove(id);
        restsUnder.remove(id);
        woken.remove(id);
        changed.remove(id);
        taken.remove(id);
        solver.beside(id).forEach(other -> wake(body(other), WakeCause.SUPPORT_LOST));
        solver.forget(id);
        between.add(new Change.Removed(step + 1, id));
        publish();
    }

    /** Puts a block in a body between two steps. Returns false when a block is there already. */
    public boolean placeCell(BodyId id, BlockCell cell, BlockTypeId block) {
        EngineBody body = body(id);
        if (!body.place(cell, table.number(block, Place.HULL))) {
            return false;
        }
        wake(body, WakeCause.CHANGED);
        changed.add(id);
        between.add(new Change.CellPlaced(step + 1, id, cell, block));
        publish();
        return true;
    }

    /**
     * Takes a block out of a body between two steps. A block that is gone already is counted and changes nothing. What
     * hung on it comes loose at the end of the next step.
     */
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
        taken.computeIfAbsent(id, missing -> new HashSet<>()).add(cell);
        wake(body, WakeCause.CHANGED);
        between.add(new Change.CellLost(step + 1, id, cell, table.row(material).block(), LossCause.TAKEN,
                Optional.empty(), Optional.empty()));
        publish();
        return true;
    }

    /** What is in a cell of a body: a block of her own, another body, ground, or nothing. */
    public CellUse cellUse(BodyId id, BlockCell cell) {
        return solver.cellUse(body(id), cell, bodies.values());
    }

    /**
     * Puts a cell back that the server refused to break. If something has moved into its place by now, that overlap is
     * marked: it pushes nobody. Returns false when a block is there already.
     */
    public boolean giveBack(BodyId id, BlockCell cell, BlockTypeId block) {
        if (!placeCell(id, cell, block)) {
            return false;
        }
        givenBack++;
        return true;
    }

    /** How often a caller gave a cell back. */
    public long givenBack() {
        return givenBack;
    }

    /** Sets what a body carries besides her cells. She keeps her speed, and she wakes. */
    public void loads(BodyId id, List<CarriedLoad> loads) {
        EngineBody body = body(id);
        body.loads(loads);
        wake(body, WakeCause.CHANGED);
        publish();
    }

    /** Wakes a body and all that lies against it. The reason is for whoever reads the code or a log. */
    public void wake(BodyId id, String reason) {
        EngineBody body = body(id);
        Objects.requireNonNull(reason, "reason");
        wake(body, WakeCause.ASKED);
        publish();
    }

    /** She is awake from now on. The step tells it, and wakes what lies against her as well. */
    private void wake(EngineBody body, WakeCause cause) {
        if (body.activity() != Activity.AWAKE) {
            woken.putIfAbsent(body.id(), cause);
        }
        body.activity(Activity.AWAKE);
    }

    /**
     * Tells the region that somebody else than a crash changed these cells of the ground since the last step. What a
     * crash did to them before is forgotten, and whoever lay on one of them wakes.
     */
    public void groundChanged(Collection<BlockCell> cells) {
        solver.groundChanged(cells, bodies.values()).forEach(id -> wake(body(id), WakeCause.SUPPORT_LOST));
        publish();
    }

    /** Sets how worn a cell is, 0 to 1. This moves none of its faces. */
    public void wear(BodyId id, BlockCell cell, double wear) {
        EngineBody body = body(id);
        CellDepth depth = body.depthAt(cell.x(), cell.y(), cell.z());
        body.damage(cell, wear, depth);
        between.add(new Change.CellDamaged(step + 1, id, cell, wear, depth));
    }

    /** How worn a cell is, 0 to 1. */
    public double wear(BodyId id, BlockCell cell) {
        return body(id).wearAt(cell.x(), cell.y(), cell.z());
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

    /**
     * One step of a sixtieth of a second for every body, with no limit on the work it is. When it throws, the region is
     * as it was before, and the step can be done again.
     */
    public StepResult step(StepInput input) {
        return step(input, false);
    }

    /** Takes the force frames that are newer. A push that was not given yet is given with the next one. */
    private void take(List<ForceFrame> newer) {
        for (ForceFrame frame : newer) {
            HeldFrame held = frames.get(frame.body());
            if (held == null || frame.number() > held.frame().number()) {
                body(frame.body());
                Outside.Kick due = held == null ? null : held.kick();
                frames.put(frame.body(), new HeldFrame(frame, config.forceFrameSteps(), new Outside.Kick(
                        ENGINES + ", at once", due == null ? frame.push() : due.push().plus(frame.push()),
                        due == null ? frame.twist() : due.twist().plus(frame.twist()))));
            }
        }
    }

    /**
     * One step for every body that need not wait. Returns null when all of them wait, and then nothing has happened.
     */
    private StepResult step(StepInput input, boolean limited) {
        take(input.forces());
        Map<BodyId, OutsideLoad> enginesNow = new HashMap<>();
        Map<BodyId, Outside> pushes = new HashMap<>();
        Set<BodyId> restless = new HashSet<>(input.keepAwake().keySet());
        Set<BodyId> alone = new HashSet<>(input.nobodyNear());
        alone.removeAll(restless);
        for (EngineBody body : bodies.values()) {
            Outside outside = outside(body);
            pushes.put(body.id(), outside);
            boolean asked = input.keepAwake().containsKey(body.id());
            if (body.activity() == Activity.RESTING && (asked || !same(outside, restsUnder.get(body.id())))) {
                wake(body, asked ? WakeCause.ASKED : WakeCause.FORCE);
            }
            if (body.activity() == Activity.COASTING && (!alone.contains(body.id()) || outside.pushes())) {
                wake(body, alone.contains(body.id()) ? WakeCause.FORCE : WakeCause.ASKED);
            }
            OutsideLoad now = engines(outside);
            enginesNow.put(body.id(), now);
            if (!now.equals(engines.getOrDefault(body.id(), OutsideLoad.NONE))) {
                restless.add(body.id());
            }
        }
        RegionSolver.Outcome outcome = solver.step(new RegionSolver.Input(step + 1, bodies.values(), pushes, changed,
                taken, woken, restless, alone, lastId, input.rules(), limited));
        waiting.clear();
        waiting.addAll(bodies.keySet());
        waiting.removeAll(outcome.left().keySet());
        if (outcome.left().isEmpty() && !bodies.isEmpty()) {
            publish(outcome);
            return null;
        }
        step++;
        changed.removeAll(outcome.left().keySet());
        woken.keySet().removeAll(outcome.left().keySet());
        taken.keySet().removeAll(outcome.left().keySet());
        outcome.left().forEach((id, left) -> {
            HeldFrame held = frames.get(id);
            if (held != null && bodies.containsKey(id) && left < bodies.get(id).left()) {
                frames.put(id, new HeldFrame(held.frame(), held.stepsLeft() - (left == 0.0 ? 1 : 0), null));
            }
            engines.put(id, enginesNow.getOrDefault(id, OutsideLoad.NONE));
        });
        bodies.clear();
        bodies.putAll(outcome.bodies());
        lastId = Math.max(lastId, bodies.isEmpty() ? 0 : bodies.lastKey().value());
        frames.keySet().retainAll(bodies.keySet());
        engines.keySet().retainAll(bodies.keySet());
        outcome.left().forEach((id, left) -> {
            if (bodies.containsKey(id)) {
                bodies.get(id).left(left);
            }
        });
        rested();
        between.addAll(outcome.changes());
        List<Change> changes = List.copyOf(between);
        between.clear();
        publish(outcome);
        return new StepResult(view, changes, outcome.groups(), List.of());
    }

    /** Writes down what pushes on the bodies that went to rest now, and forgets it for those that woke. */
    private void rested() {
        restsUnder.keySet().removeIf(id -> !bodies.containsKey(id) || bodies.get(id).activity() != Activity.RESTING);
        for (EngineBody body : bodies.values()) {
            if (body.activity() == Activity.RESTING && !restsUnder.containsKey(body.id())) {
                List<OutsideLoad> loads = new ArrayList<>(List.of(engines.get(body.id())));
                nature(body).forEach(load -> loads.add(load.load()));
                restsUnder.put(body.id(), loads);
            }
        }
    }

    /** Whether nothing pushes on a body that rests but what did when she went to rest. */
    private static boolean same(Outside outside, List<OutsideLoad> then) {
        List<OutsideLoad> now = new ArrayList<>(List.of(engines(outside)));
        outside.loads().stream().filter(load -> !load.own()).forEach(load -> now.add(load.load()));
        return outside.kicks().stream().allMatch(kick -> nothing(kick.push()) && nothing(kick.twist()))
                && now.equals(then);
    }

    /** The steady push of her own engines. */
    private static OutsideLoad engines(Outside outside) {
        return outside.loads().stream().filter(load -> load.own() && !(nothing(load.load().push())
                && nothing(load.load().turning()))).map(Outside.Load::load).findFirst().orElse(OutsideLoad.NONE);
    }

    private static boolean nothing(WorldVector push) {
        return push.x() == 0.0 && push.y() == 0.0 && push.z() == 0.0;
    }

    /**
     * One server tick: as many steps as the config says. A crash with more work than its share of the tick takes fewer
     * of them, and all others notice nothing. When everybody has to wait there is no step at all.
     *
     * <p>When a step fails, nothing of it is kept. Steps of this tick that were finished before it are handed out, so
     * that nobody misses what they changed, and the next tick begins with the step that failed; if that fails in the
     * first step of a tick, the failure is thrown.
     */
    public TickResult tick(StepInput input) {
        List<StepResult> steps = new ArrayList<>();
        solver.open();
        for (int count = 0; count < config.stepsPerTick(); count++) {
            try {
                StepResult result = step(input, true);
                if (result != null) {
                    steps.add(result);
                }
            } catch (RuntimeException failure) {
                if (steps.isEmpty()) {
                    throw failure;
                }
                break;
            }
        }
        return new TickResult(steps, solver.close());
    }

    /** Everything that pushes on a body in this step besides contacts. */
    private Outside outside(EngineBody body) {
        if (body.fixed()) {
            return Outside.NONE;
        }
        List<Outside.Kick> kicks = new ArrayList<>();
        List<Outside.Load> loads = new ArrayList<>();
        HeldFrame held = frames.get(body.id());
        if (held != null && held.stepsLeft() > 0) {
            ForceFrame frame = held.frame();
            loads.add(new Outside.Load(ENGINES, new OutsideLoad(frame.force(), frame.turning(), DragTable.NONE), true,
                    false));
            if (held.kick() != null) {
                kicks.add(held.kick());
            }
        }
        loads.addAll(nature(body));
        return new Outside(kicks, loads);
    }

    /** What gravity, air, water and the like do to a body. */
    private List<Outside.Load> nature(EngineBody body) {
        return outside.stream().map(force -> new Outside.Load(force.name(), force.on(body.motion(), body.mass()),
                false, force.supports())).toList();
    }

    private EngineBody body(BodyId id) {
        EngineBody body = bodies.get(id);
        if (body == null) {
            throw new IllegalArgumentException("there is no " + id);
        }
        return body;
    }

    private void publish() {
        publish(new RegionSolver.Outcome(bodies, List.of(), List.of(), Map.of(), Map.of(), Map.of()));
    }

    private void publish(RegionSolver.Outcome outcome) {
        SortedMap<BodyId, BodyView> views = new TreeMap<>();
        for (EngineBody body : bodies.values()) {
            views.put(body.id(), body.view(outcome.fromContacts().getOrDefault(body.id(), List.of()),
                    outcome.outside().getOrDefault(body.id(), List.of()),
                    waiting.contains(body.id()) ? HeldReason.WORK_LIMIT : HeldReason.NONE));
        }
        view = new RegionView(step, views);
    }
}

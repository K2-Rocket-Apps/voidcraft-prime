package dev.voidcraft.engine;

import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.Foot;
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
import dev.voidcraft.engine.memory.MemoryReader;
import dev.voidcraft.engine.memory.MemoryWriter;
import dev.voidcraft.engine.solver.Outside;
import dev.voidcraft.engine.solver.RegionSolver;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Consumer;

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
    private static final String AT_ONCE = ENGINES + ", at once";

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
    private long step;
    private long goneTwice;
    private long givenBack;
    private long lastId;
    /** Bodies that had to wait when the others took the last step, and why. */
    private Map<BodyId, HeldReason> waiting = Map.of();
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

    /** One region saved between ticks. Input snapshots are supplied afresh on reload. */
    public record Snapshot(RegionConfig config, long step, long lastId, long goneTwice, long givenBack,
            List<BodyStart> bodies, List<GroupMemory> groups, List<Change> between, RegionSolver.Terrain terrain) {
        public Snapshot {
            bodies = List.copyOf(bodies);
            groups = List.copyOf(groups);
            between = List.copyOf(between);
        }

        public EngineRegion restore(MaterialTable table, GroundSource ground, List<OutsideForce> outside) {
            var region = new EngineRegion(config, table, ground, outside);
            region.step = step;
            bodies.forEach(region::add);
            groups.forEach(region::recall);
            region.solver.restore(terrain);
            region.lastId = Math.max(region.lastId, lastId);
            region.goneTwice = goneTwice;
            region.givenBack = givenBack;
            // Rebuilding the hulls is not a second set of additions by the caller.
            region.between.clear();
            region.between.addAll(between);
            region.publish();
            return region;
        }
    }

    public Snapshot snapshot() {
        Set<BodyId> saved = new HashSet<>();
        List<GroupMemory> groups = new ArrayList<>();
        for (BodyId id : bodies.keySet()) {
            if (!saved.contains(id)) {
                GroupMemory group = remember(id, false);
                groups.add(group);
                saved.addAll(group.bodies());
            }
        }
        return new Snapshot(config, step, lastId, goneTwice, givenBack,
                bodies.values().stream().map(EngineBody::start).toList(), groups, between, solver.terrain());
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

    /**
     * Everything that is remembered of the crash a body belongs to, for all bodies in it. With {@link #start} of each
     * of them the crash can go on later, in this region or in another one, and it ends as if it had never stopped.
     */
    public GroupMemory remember(BodyId id) {
        return remember(id, true);
    }

    private GroupMemory remember(BodyId id, boolean withGround) {
        body(id);
        List<BodyId> crash = solver.crash(id);
        MemoryWriter out = new MemoryWriter();
        out.about(crash.get(0)).plain("last number", lastId);
        for (BodyId one : crash) {
            solver.write(out, body(one));
            write(out, one);
        }
        solver.write(out, crash.stream().map(this::body).toList(), step, withGround);
        out.about(crash.get(0)).flag("all of it", true);
        return new GroupMemory(crash, tableName(), out.values());
    }

    /**
     * Puts back what was remembered of a crash. Its bodies have to be here already, new ones that no step has worked on
     * yet. Where they are and how they move is put back as well. One that is missing is left out, with all that was
     * between it and the others, and so is what is remembered of a block that is not there any more.
     *
     * @throws IllegalArgumentException when it cannot be read or the bodies were built with another table; then nothing
     *                                  has changed
     */
    public void recall(GroupMemory memory) {
        if (!memory.table().equals(tableName())) {
            throw new IllegalArgumentException("saved with the table " + memory.table() + ", here is " + tableName());
        }
        List<Runnable> deeds = new ArrayList<>();
        MemoryReader in = new MemoryReader(memory.values());
        long last = in.whole("last number");
        for (BodyId id : memory.bodies()) {
            solver.read(in, bodies.get(id), deeds);
            read(in, id, deeds);
        }
        solver.read(in, bodies, step, deeds);
        in.flag("all of it");
        in.end();
        lastId = Math.max(lastId, last);
        deeds.forEach(Runnable::run);
        publish();
    }

    private String tableName() {
        return table.name() + " v" + table.version();
    }

    /** What this class remembers of a body. */
    private void write(MemoryWriter out, BodyId id) {
        out.about(id).one("has to wait", waiting.getOrDefault(id, HeldReason.NONE))
                .flag("changed by the caller", changed.contains(id));
        taken.getOrDefault(id, Set.of()).stream().sorted(Comparator.comparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z).thenComparingInt(BlockCell::x)).forEach(cell ->
                out.in(cell).flag("taken by the caller", true));
        out.about(id);
        if (woken.containsKey(id)) {
            out.one("has to wake", woken.get(id));
        }
        HeldFrame held = frames.get(id);
        if (held != null) {
            ForceFrame frame = held.frame();
            out.plain("force frame", frame.number()).plain("steps left for it", held.stepsLeft())
                    .direction("force", frame.force()).direction("turning force", frame.turning())
                    .direction("push at once", frame.push()).direction("twist at once", frame.twist());
            if (held.kick() != null) {
                out.direction("push to give", held.kick().push()).direction("twist to give", held.kick().twist());
            }
        }
        OutsideLoad pushed = engines.getOrDefault(id, OutsideLoad.NONE);
        out.direction("engines pushed", pushed.push()).direction("engines turned", pushed.turning());
        for (OutsideLoad load : restsUnder.getOrDefault(id, List.of())) {
            out.direction("rests under", load.push()).direction("rests under turning", load.turning())
                    .inShip("rests under drag", load.drag().straight())
                    .inShip("rests under turning drag", load.drag().turning())
                    .plain("most of that drag", load.drag().mostPush());
        }
    }

    private void read(MemoryReader in, BodyId id, List<Runnable> deeds) {
        HeldReason waits = in.one("has to wait", HeldReason.values());
        boolean byCaller = in.flag("changed by the caller");
        Set<BlockCell> gone = new HashSet<>();
        while (in.comes("taken by the caller")) {
            in.flag("taken by the caller");
            gone.add(in.cell());
        }
        WakeCause wake = in.comes("has to wake") ? in.one("has to wake", WakeCause.values()) : null;
        HeldFrame held = in.comes("force frame") ? frame(in, id) : null;
        OutsideLoad pushed = new OutsideLoad(in.direction("engines pushed"), in.direction("engines turned"),
                DragTable.NONE);
        List<OutsideLoad> under = new ArrayList<>();
        while (in.comes("rests under")) {
            WorldVector push = in.direction("rests under");
            WorldVector turning = in.direction("rests under turning");
            ModelVector straight = in.inShip("rests under drag");
            under.add(new OutsideLoad(push, turning, new DragTable(straight, in.inShip("rests under turning drag"),
                    in.plain("most of that drag"))));
        }
        if (!bodies.containsKey(id)) {
            return;
        }
        deeds.add(() -> {
            Map<BodyId, HeldReason> wait = new HashMap<>(waiting);
            wait.put(id, waits);
            waiting = wait;
            if (byCaller) {
                changed.add(id);
            } else {
                changed.remove(id);
            }
            engines.put(id, pushed);
            if (!gone.isEmpty()) {
                taken.computeIfAbsent(id, missing -> new HashSet<>()).addAll(gone);
            }
            if (wake != null) {
                woken.put(id, wake);
            }
            if (held != null) {
                frames.put(id, held);
            }
            if (!under.isEmpty()) {
                restsUnder.put(id, under);
            }
        });
    }

    private static HeldFrame frame(MemoryReader in, BodyId id) {
        long number = in.whole("force frame");
        int stepsLeft = in.small("steps left for it");
        WorldVector force = in.direction("force");
        WorldVector turning = in.direction("turning force");
        WorldVector push = in.direction("push at once");
        ForceFrame frame = new ForceFrame(id, number, force, turning, push, in.direction("twist at once"));
        WorldVector due = in.comes("push to give") ? in.direction("push to give") : null;
        return new HeldFrame(frame, stepsLeft, due == null ? null
                : new Outside.Kick(AT_ONCE, due, in.direction("twist to give")));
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

    /** The pre-loss state of one block. The shell and carried loads are shared across the cells of a ship. */
    public record LostCell(BodyView owner, BlockCell cell, BlockTypeId block, CellDepth depth, double wear,
            Optional<Foot> foot, List<CarriedLoad> loads) {
        public LostCell {
            loads = List.copyOf(loads);
        }
    }

    private void rememberCell(BodyId owner, BlockCell cell, Consumer<LostCell> losses) {
        EngineBody source = body(owner);
        int x = cell.x();
        int y = cell.y();
        int z = cell.z();
        var block = table.row(source.materialAt(x, y, z)).block();
        losses.accept(new LostCell(view.body(owner), cell, block, source.depthAt(x, y, z),
                source.wearAt(x, y, z), Optional.ofNullable(source.foot(x, y, z)), source.loads()));
    }

    /** A refused physical write leaves the block with its current owner, including any landing foot. */
    public boolean restoreCell(LostCell loss, BodyView previous) {
        BodyId id = loss.owner().id();
        BlockCell cell = loss.cell();
        if (!id.equals(previous.id()) || id.value() > lastId) {
            throw new IllegalArgumentException("expected a known owner");
        }
        int material = table.number(loss.block(), Place.HULL);
        EngineBody kept = bodies.get(id);
        if (kept == null) {
            var cells = BodyCells.builder().put(cell.x(), cell.y(), cell.z(), material).build();
            var start = new BodyStart(id, previous.kind(), cells, previous.motion(), loss.loads(), List.of());
            kept = new EngineBody(start, table);
            kept.lived(previous.finishedSteps(), 0, 0, 0);
            bodies.put(id, kept);
        } else if (!kept.place(cell, material)) {
            return false;
        }
        kept.foot(cell, loss.foot().orElse(null));
        kept.damage(cell, loss.wear(), loss.depth());
        wake(kept, WakeCause.CHANGED);
        changed.add(id);
        givenBack++;
        publish();
        return true;
    }

    /** Settle the estimated write budget once every published edit has reached the server thread. */
    public void written(Set<BodyId> unfinished) {
        solver.written(unfinished);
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
        return step(input, false, null);
    }

    /** Takes the force frames that are newer. A push that was not given yet is given with the next one. */
    /**
     * Accepts the actuators of a skipped simulation tick without advancing the world.
     * Frame numbers, unread impulses and expiration belong to the region, including
     * while the ship is saved. Only actual steps can consume them.
     *
     * @param frames the newly published forces
     */
    public void deferForces(List<ForceFrame> frames) {
        take(frames);
    }

    private void take(List<ForceFrame> newer) {
        // Validate the whole batch first. A stale body must not leave an earlier
        // ship's impulse waiting for the next tick after this batch is rejected.
        for (ForceFrame frame : newer) {
            body(frame.body());
        }
        for (ForceFrame frame : newer) {
            HeldFrame held = frames.get(frame.body());
            if (held == null || frame.number() > held.frame().number()) {
                Outside.Kick due = held == null ? null : held.kick();
                frames.put(frame.body(), new HeldFrame(frame, config.forceFrameSteps(), new Outside.Kick(
                        AT_ONCE, due == null ? frame.push() : due.push().plus(frame.push()),
                        due == null ? frame.twist() : due.twist().plus(frame.twist()))));
            }
        }
    }

    /**
     * One step for every body that need not wait. Returns null when all of them wait, and then nothing has happened.
     */
    private StepResult step(StepInput input, boolean limited, Consumer<LostCell> losses) {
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
                taken, woken, restless, alone, lastId, input.rules(), limited, input.faces(), input.joints(),
                        input.links()));
        waiting = outcome.held();
        if (outcome.left().isEmpty() && outcome.held().containsValue(HeldReason.WORK_LIMIT)) {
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
        if (losses != null) {
            for (Change change : outcome.changes()) {
                if (change instanceof Change.CellLost loss && loss.cause() != LossCause.TAKEN) {
                    rememberCell(loss.body(), loss.cell(), losses);
                } else if (change instanceof Change.Debris debris) {
                    for (BlockCell cell : debris.cells().cells()) {
                        rememberCell(debris.body(), cell, losses);
                    }
                }
            }
        }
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
        Set<BodyId> unfinished = new HashSet<>();
        // A slice may use its entire cell budget before any time passes.
        // In that case a full step is still due, just like a new step on the next tick.
        outcome.left().forEach((id, left) -> {
            if (left > 0.0 && bodies.containsKey(id)) {
                unfinished.add(id);
            }
        });
        return new StepResult(view, changes, outcome.groups(), outcome.faces(), unfinished);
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
     * of them, and all others notice nothing. When everybody has to wait there is no step at all. What a shield may
     * spend is for all of the steps together.
     *
     * <p>When a step fails, nothing of it is kept. Steps of this tick that were finished before it are handed out, so
     * that nobody misses what they changed, and the next tick begins with the step that failed; if that fails in the
     * first step of a tick, the failure is thrown.
     */
    public TickResult tick(StepInput input) {
        return tick(input, null);
    }

    /** Record only removed cells for a server that can refuse writes. The worker owns the collector until join. */
    public TickResult tick(StepInput input, Consumer<LostCell> losses) {
        List<StepResult> steps = new ArrayList<>();
        solver.open();
        StepInput now = input;
        for (int count = 0; count < config.stepsPerTick(); count++) {
            try {
                StepResult result = step(now, true, losses);
                if (result != null) {
                    steps.add(result);
                    now = now.after(result.faces());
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
        publish(new RegionSolver.Outcome(bodies, List.of(), List.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                List.of()));
    }

    private void publish(RegionSolver.Outcome outcome) {
        SortedMap<BodyId, BodyView> views = new TreeMap<>();
        for (EngineBody body : bodies.values()) {
            views.put(body.id(), body.view(outcome.fromContacts().getOrDefault(body.id(), List.of()),
                    outcome.outside().getOrDefault(body.id(), List.of()),
                    waiting.getOrDefault(body.id(), HeldReason.NONE)));
        }
        view = new RegionView(step, views, solver.hooked(bodies));
    }
}

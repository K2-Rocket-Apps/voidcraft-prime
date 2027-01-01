package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.TickResult.GroupTick;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.body.Coast;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.FacePool;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.engine.contact.PatchKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.memory.MemoryReader;
import dev.voidcraft.engine.memory.MemoryWriter;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Moves every body of a region by one step. Bodies that touch are solved together, as one group; every other body flies
 * freely, with the same bits as if it were alone. It remembers the contacts, the marked overlap and what became of the
 * ground from one step to the next, and nothing else.
 */
public final class RegionSolver {

    private final Materials materials;
    private final GroundSource source;
    private final RegionConfig config;
    final ContactBook book = new ContactBook();
    private final Marks marks = new Marks();
    private final Map<BlockCell, GroundCells.Damage> ground = new HashMap<>();
    private final Stands stands = new Stands();
    private final WorkShares shares;
    private final Workers workers;
    private final CrashMemory memory;
    /** The joints of the last step. Whoever gets or loses one wakes. */
    private final Set<Joint> joints = new HashSet<>();
    /** The faces of shields and polarized plating that ran out, one bit each, while a ship is still in the box. */
    private final Map<ShieldId, Integer> shieldsDown = new HashMap<>();

    public RegionSolver(RegionConfig config, MaterialTable table, GroundSource source) {
        this.materials = new Materials(table);
        this.source = source;
        this.config = config;
        this.shares = new WorkShares(config, book);
        this.workers = new Workers(config.workers());
        this.memory = new CrashMemory(book, marks, ground, stands, shares, joints, shieldsDown);
    }

    public void written(Set<BodyId> unfinished) {
        shares.written(unfinished);
    }

    /** Begins a tick. Until it ends, a crash with more work than its share has to wait. */
    public void open() {
        shares.open();
    }

    /** Ends a tick and tells what each crash used in it. */
    public List<GroupTick> close() {
        return shares.close();
    }

    /**
     * What one step starts from, besides what is remembered.
     *
     * @param outside  what pushes on each body besides contacts
     * @param changed  bodies the caller added or gave blocks since the last step
     * @param taken    blocks the caller took out of each body since the last step
     * @param woken    bodies at rest that have to wake, and why
     * @param restless bodies that may not go to rest in this step
     * @param alone    bodies that may coast: nobody is near, and nobody wants them awake
     * @param lastId   the highest number a body ever had; pieces that break off take the numbers after it
     * @param limited  whether the step is part of a tick, in which each crash may do only so much
     * @param faces    what shields and polarized plating may spend
     * @param joints   the tow lines and clamps between bodies
     * @param links    other bodies that have to advance together
     */
    public record Input(long step, Collection<EngineBody> bodies, Map<BodyId, Outside> outside, Set<BodyId> changed,
            Map<BodyId, Set<BlockCell>> taken, Map<BodyId, WakeCause> woken, Set<BodyId> restless, Set<BodyId> alone,
            long lastId, BreakRules rules, boolean limited, List<FacePool> faces, List<Joint> joints,
            List<StepInput.Link> links) {

        public Input(long step, Collection<EngineBody> bodies, Map<BodyId, Outside> outside, Set<BodyId> changed,
                Map<BodyId, Set<BlockCell>> taken, Map<BodyId, WakeCause> woken, Set<BodyId> restless,
                        Set<BodyId> alone,
                long lastId, BreakRules rules, boolean limited, List<FacePool> faces, List<Joint> joints) {
            this(step, bodies, outside, changed, taken, woken, restless, alone, lastId, rules, limited, faces, joints,
                    List.of());
        }
    }

    /** One box around one body. */
    record ShieldId(BodyId body, PatchKind kind) {
    }

    /**
     * What one step did.
     *
     * @param bodies       every body that is left, moved, and every piece that broke off; a body that changed is
     *                     another object than before
     * @param changes      cells and ground that were damaged or broken, bodies that lost their last block, and pieces
     * @param groups       the groups that were solved together
     * @param outside      what the outside forces gave each body
     * @param fromContacts what contacts did to the speed of each body that touched something
     * @param left         how much of a step is still to be done for each body that took part, 0 when it finished one
     * @param held         the bodies that had to wait, and why: each is as it was, and so is all that was said of it
     * @param faces        what shields and polarized plating spent
     */
    public record Outcome(Map<BodyId, EngineBody> bodies, List<Change> changes, List<ContactGroup> groups,
            Map<BodyId, List<OutsideTotal>> outside, Map<BodyId, List<ContactSpeedChange>> fromContacts,
            Map<BodyId, Double> left, Map<BodyId, HeldReason> held, List<FaceSpent> faces) {
    }

    /** A body and all others of its crash, in the order of their numbers. */
    public List<BodyId> crash(BodyId body) {
        return memory.group(body.value()).stream().map(BodyId::new).toList();
    }

    /** The ground and outstanding work of bodies that have left belong to the region as a whole. */
    public record Terrain(List<Soil> cells, long leftBehind) {
        public Terrain {
            cells = List.copyOf(cells);
            if (leftBehind < 0) {
                throw new IllegalArgumentException("negative world work");
            }
        }
    }

    public record Soil(BlockCell cell, boolean gone, double wear, CellDepth depth, long by, int packed,
            Map<Long, Integer> others) {
        public Soil {
            others = Map.copyOf(others);
        }
    }

    public Terrain terrain() {
        var cells = new ArrayList<Soil>(ground.size());
        ground.forEach((cell, hit) -> cells.add(new Soil(cell, hit.gone(), hit.wear(), hit.depth(), hit.by(),
                hit.packed(), hit.others())));
        cells.sort(Comparator.comparing(Soil::cell, GroupStep.BY_CELL));
        return new Terrain(cells, shares.leftBehind());
    }

    public void restore(Terrain saved) {
        ground.clear();
        for (var hit : saved.cells()) {
            ground.put(hit.cell(), new GroundCells.Damage(hit.gone(), hit.wear(), hit.depth(), hit.by(),
                    hit.packed(), hit.others()));
        }
        shares.restoreLeftBehind(saved.leftBehind());
    }

    /** Writes down what is remembered of one body by itself. */
    public void write(MemoryWriter out, EngineBody body) {
        memory.write(out, body);
    }

    /** Reads that back. The body may be null, when it is not here. What has to be done is added to the deeds. */
    public void read(MemoryReader in, EngineBody body, List<Runnable> deeds) {
        memory.read(in, body, deeds);
    }

    /**
     * Writes down what is between the bodies of a crash, and between them and the ground.
     *
     * @param step the last finished step
     */
    public void write(MemoryWriter out, Collection<EngineBody> bodies, long step) {
        write(out, bodies, step, true);
    }

    public void write(MemoryWriter out, Collection<EngineBody> bodies, long step, boolean withGround) {
        Set<Long> group = new TreeSet<>();
        bodies.forEach(body -> group.add(body.id().value()));
        memory.write(out, group, bodies, step, withGround);
    }

    /** Reads that back. What is between a body and one that is not here is left out. */
    public void read(MemoryReader in, Map<BodyId, EngineBody> here, long step, List<Runnable> deeds) {
        memory.read(in, here, step, deeds);
    }

    /** Hooks between bodies, after ownership of any split faces has changed. No impulse is implied. */
    public List<ContactId> hooked(Map<BodyId, EngineBody> bodies) {
        List<ContactId> result = new ArrayList<>();
        for (var pair : book.pairs()) {
            LiveContact contact = book.get(pair);
            if (pair.second() != 0 && !contact.hooks.isEmpty()) {
                EngineBody first = bodies.get(contact.id.first());
                EngineBody second = bodies.get(contact.id.second().orElseThrow());
                for (Hook hook : contact.hooks) {
                    if (Hooks.engaged(hook, first, second, materials)) {
                        result.add(contact.id);
                        break;
                    }
                }
            }
        }
        result.sort(Comparator.comparing(ContactId::first).thenComparing(id -> id.second().orElseThrow()));
        return List.copyOf(result);
    }

    /** The bodies that lie against a body. */
    public List<BodyId> beside(BodyId body) {
        Set<BodyId> neighbours = new TreeSet<>();
        book.beside(body.value()).forEach(number -> neighbours.add(new BodyId(number)));
        for (Joint joint : joints) {
            if (joint.holds(body)) {
                neighbours.add(joint.first().body());
                neighbours.add(joint.second().body());
            }
        }
        neighbours.remove(body);
        return List.copyOf(neighbours);
    }

    /** Forgets what crashes did to these cells of the ground. Returns the bodies that touch one of them. */
    public List<BodyId> groundChanged(Collection<BlockCell> cells, Collection<EngineBody> bodies) {
        Coasts.lookNow(bodies);
        for (BlockCell cell : cells) {
            GroundCells.Damage damage = ground.get(cell);
            GroundState now = source.state(cell.x(), cell.y(), cell.z());
            // That a crash broke a cell is still true when the hole is there for everybody to see.
            if (damage != null && !(damage.gone() && now == GroundState.EMPTY)) {
                ground.remove(cell);
            }
        }
        return stands.on(cells);
    }

    /** Forgets a body the caller took out. */
    public void forget(BodyId body) {
        book.forget(body.value());
        marks.forget(body.value());
        stands.forget(body);
        joints.removeIf(joint -> joint.holds(body));
        shares.forget(body.value());
        shieldsDown.keySet().removeIf(id -> id.body().equals(body));
    }

    /** What is in a cell of a body, now that nothing moves. */
    public CellUse cellUse(EngineBody body, BlockCell cell, Collection<EngineBody> bodies) {
        int x = cell.x();
        int y = cell.y();
        int z = cell.z();
        if (body.solid(x, y, z)) {
            return new CellUse(CellUse.Kind.BLOCK, Optional.of(body.id()));
        }
        List<EngineBody> others = new ArrayList<>(bodies);
        others.sort(BY_STATE);
        for (EngineBody other : others) {
            if (other != body && Probe.taken(body, cell, new Mover(other, 0, Outside.NONE, false))) {
                return new CellUse(CellUse.Kind.OTHER_BODY, Optional.of(other.id()));
            }
        }
        return Probe.taken(body, cell, new Mover(new GroundCells(source, materials, ground, Set.of()), 0))
                ? new CellUse(CellUse.Kind.GROUND, Optional.empty()) : CellUse.FREE;
    }

    /** One body before the step. */
    private static final class Start {

        /** The body as the last step left it. */
        final EngineBody origin;
        /** The same, or a fork of it that is awake. */
        EngineBody body;
        /** Why it woke in this step, or null. */
        WakeCause woke;
        /** Whether nothing works on it in this step: it is fixed, or it rests or coasts and nothing woke it. */
        boolean idle;
        /** Whether it begins to coast in this step. */
        boolean begins;
        /** The way it may go in the next seconds, once somebody asked for it. */
        private Coasts.Way way;
        final Outside outside;
        final boolean changed;
        final Set<BlockCell> taken;
        /** The boxes around it. Every try at the step starts from the same ones. */
        final List<FacePool> pools;
        final Map<PatchKind, Integer> down = new EnumMap<>(PatchKind.class);
        final int rank;
        final Reach reach;
        final boolean nearGround;
        /** The bodies that a tow line or a clamp ties it to. */
        final List<Start> tiedTo = new ArrayList<>();
        /** Bodies with the same number are solved together. */
        int group;
        long retryWork;
        int groundWrites;
        boolean solved;
        /** Where it is when nothing touches it. */
        EngineBody alone;
        /** Its feet that came out in this step so far that they look different. */
        List<BlockCell> feet = List.of();
        /** Whether it went to rest in this step without touching anything. */
        boolean rests;
        /** Bodies with the same number belong to one crash: they wait together, and go equally far. */
        int crash;
        /** Whether it does not take this step, and why. */
        boolean held;
        HeldReason why = HeldReason.NONE;
        /** How much of its step was left when this one began, and how much of a step it does now. */
        double due;
        double share;

        Start(EngineBody body, Input input, int rank, GroundCells ground, Map<ShieldId, Integer> down) {
            this.origin = body;
            this.body = body;
            this.crash = rank;
            this.due = body.left();
            this.share = due;
            this.outside = input.outside().getOrDefault(body.id(), Outside.NONE);
            this.changed = input.changed().contains(body.id());
            this.taken = input.taken().getOrDefault(body.id(), Set.of());
            this.rank = rank;
            this.group = rank;
            this.pools = input.faces().stream().filter(pool -> pool.body().equals(body.id()))
                    .sorted(Comparator.comparing(FacePool::kind)).toList();
            pools.forEach(pool -> this.down.put(pool.kind(),
                    down.getOrDefault(new ShieldId(body.id(), pool.kind()), 0)));
            this.reach = Reach.of(body, shields(), outside, RegionConfig.STEP, true);
            this.nearGround = !body.fixed() && reach.near(ground);
            // Somebody has to look whether she still hangs together.
            this.solved = !taken.isEmpty();
            this.idle = body.fixed() || body.activity() != Activity.AWAKE;
        }

        void hold(HeldReason reason) {
            held = true;
            why = reason;
            rests = false;
        }

        void wake(WakeCause cause) {
            idle = false;
            if (begins) {
                // Nobody was told that it coasts, so nobody is told that it woke.
                begins = false;
                body = origin;
                return;
            }
            woke = cause;
            body = body.fork();
            body.activity(Activity.AWAKE);
        }

        /** It flies on by a formula from here. */
        void coast(Coast how) {
            begins = true;
            idle = true;
            body = body.fork();
            body.motion(how.from());
            body.coast(how);
        }

        boolean coasts() {
            return idle && body.activity() == Activity.COASTING;
        }

        Coasts.Way way() {
            if (way == null) {
                way = new Coasts.Way(body, shields(), outside, null);
            }
            return way;
        }

        /** The body after some seconds of this step, when nothing touches it. */
        BodyMotion at(double seconds) {
            return body.fixed() || held || seconds == 0.0 ? body.motion()
                    : new FreeMotion(body.motion(), body.mass(), seconds, outside, true).finish();
        }

        private List<Shield> shields() {
            return pools.stream().map(pool -> new Shield(pool, down.get(pool.kind()))).toList();
        }

        Mover mover(EngineBody on) {
            Mover mover = new Mover(on, rank, outside, changed);
            mover.shields = shields();
            return mover;
        }

        /** The body where it is now, as one that began the step where this one did. */
        Mover moved(EngineBody on) {
            return new Mover(on, rank, outside, changed, body.motion());
        }
    }

    /**
     * One step for every body. When it fails, because the ground could not be read or for any other reason, nothing of
     * it is remembered: the caller may throw it away and do it again.
     */
    public Outcome step(Input input) {
        WorkShares.Books before = shares.books();
        try {
            return solve(input);
        } catch (RuntimeException | Error failure) {
            shares.back(before);
            throw failure;
        }
    }

    private Outcome solve(Input input) {
        GroundCells cells = new GroundCells(source, materials, ground, Set.of());
        List<EngineBody> ranked = new ArrayList<>(input.bodies());
        ranked.sort(BY_STATE);
        List<Start> starts = new ArrayList<>();
        for (EngineBody body : ranked) {
            starts.add(new Start(body, input, starts.size(), cells, shieldsDown));
        }
        tie(starts, input.joints(), input.links());
        wakeAsked(starts, woken(input));
        coast(starts, input, cells);
        wakeTouched(starts, cells);
        for (int a = 0; a < starts.size(); a++) {
            Start one = starts.get(a);
            if (one.nearGround && !one.idle && touches(one, null, cells)) {
                one.solved = true;
            }
            for (int b = a + 1; b < starts.size(); b++) {
                Start other = starts.get(b);
                if (!(one.idle && other.idle) && one.group != other.group
                        && (one.reach.meets(other.reach) || book.hooked(one.body.id(), other.body.id()))
                        && touches(one, other, cells)) {
                    join(starts, one, other);
                }
            }
        }
        for (Start one : starts) {
            for (Start other : one.tiedTo) {
                if (!(one.idle && other.idle)) {
                    join(starts, one, other);
                }
            }
        }
        crashes(starts, input.limited());
        Giving giving = new Giving(materials, input.rules());
        Map<Integer, GroupStep> done = new TreeMap<>();
        Map<BlockCell, GroundCells.Damage> groundNow = new HashMap<>();
        boolean again = true;
        while (again) {
            Map<Integer, Long> open = new TreeMap<>();
            for (Start start : starts) {
                if (start.held) {
                    done.remove(start.group);
                    continue;
                }
                if (start.solved && !done.containsKey(start.group)) {
                    open.merge(start.group, (long) start.body.cellCount(), Long::sum);
                } else if (!start.solved && start.alone == null) {
                    start.alone = start.idle ? start.body : alone(start, input);
                }
            }
            // The biggest first, so that no thread is left alone with one of them at the end.
            List<Integer> groups = open.keySet().stream().sorted(Comparator.comparing(open::get).reversed()).toList();
            List<GroupStep> solved = workers.run(groups.size(),
                    at -> solve(input, giving, starts, groups.get(at), Map.of()));
            for (int at = 0; at < groups.size(); at++) {
                done.put(groups.get(at), solved.get(at));
            }
            // Workers all read the same ground. Only a second writer needs another solve, with
            // the remaining wear and mass. A change to an earlier group invalidates its dependents.
            groundNow.clear();
            List<Integer> retried = new ArrayList<>();
            for (var entry : done.entrySet()) {
                var writes = entry.getValue().groundChanges();
                if (!groundNow.isEmpty() && !writes.isEmpty()
                        && !Collections.disjoint(groundNow.keySet(), writes.keySet())) {
                    int group = entry.getKey();
                    starts.get(group).retryWork += entry.getValue().work();
                    entry.setValue(solve(input, giving, starts, group, Map.copyOf(groundNow)));
                    retried.add(group);
                }
                groundNow.putAll(entry.getValue().groundChanges());
            }
            // Revoke a tentative writer before a later group can be held or shortened by that write.
            again = !retried.isEmpty() && holdBeforeUnknown(starts, done, cells)
                    || evened(starts, done) || joinWhatMet(starts, done)
                    || retried.isEmpty() && holdBeforeUnknown(starts, done, cells);
            if (again) {
                for (int group : retried) {
                    discard(starts, done, group);
                }
            }
        }
        return outcome(input, starts, done, groundNow);
    }

    /** A retry spends the previous solve once, even if several members invalidate it. */
    private static void discard(List<Start> starts, Map<Integer, GroupStep> done, int group) {
        GroupStep previous = done.remove(group);
        if (previous != null) {
            starts.get(group).retryWork += previous.work();
        }
    }

    /** Finds out which bodies belong to one crash, and which crashes have to wait. */
    private void crashes(List<Start> starts, boolean limited) {
        Map<Long, Start> byNumber = new HashMap<>();
        starts.forEach(start -> byNumber.put(start.body.id().value(), start));
        for (ContactBook.Two two : shares.together()) {
            Start one = byNumber.get(two.first());
            Start other = byNumber.get(two.second());
            if (!one.idle && !other.idle && one.crash != other.crash) {
                unite(starts, one, other);
            }
        }
        Map<Integer, WorkShares.Crash> crashes = new TreeMap<>();
        for (Start start : starts) {
            WorkShares.Crash crash = crashes.computeIfAbsent(start.crash, missing -> new WorkShares.Crash());
            crash.bodies.add(start.body.id());
            crash.solved |= start.solved;
            crash.completed = Math.min(crash.completed, start.body.finishedSteps());
            crash.flying += start.solved || start.idle ? 0 : 1;
        }
        if (limited) {
            shares.choose(crashes.values());
            starts.stream().filter(start -> crashes.get(start.crash).held)
                    .forEach(start -> start.hold(HeldReason.WORK_LIMIT));
        }
    }

    /** From now on two bodies belong to one crash. When one of them has to wait, the other waits as well. */
    private static void unite(List<Start> starts, Start one, Start other) {
        int from = Math.max(one.crash, other.crash);
        int to = Math.min(one.crash, other.crash);
        HeldReason why = one.held ? one.why : other.why;
        double due = Math.min(one.due, other.due);
        double share = Math.min(one.share, other.share);
        for (Start start : starts) {
            if (start.crash == from || start.crash == to) {
                start.crash = to;
                if (why != HeldReason.NONE) {
                    start.hold(why);
                }
                start.due = due;
                start.alone = start.share == share ? start.alone : null;
                start.share = share;
            }
        }
    }

    /**
     * Brings all of a crash to the same moment. When one of its groups had to stop early, everything else in that crash
     * goes only as far. Returns whether anything has to be done again.
     */
    private static boolean evened(List<Start> starts, Map<Integer, GroupStep> done) {
        Map<Integer, Double> least = new HashMap<>();
        for (Start start : starts) {
            GroupStep group = start.solved && !start.held ? done.get(start.group) : null;
            if (group != null) {
                least.merge(start.crash, group.went(), Math::min);
            }
        }
        boolean again = false;
        for (Start start : starts) {
            double share = Math.min(start.share, least.getOrDefault(start.crash, start.share));
            start.alone = start.share == share ? start.alone : null;
            start.share = share;
            if (start.held) {
                done.remove(start.group);
            } else if (!start.solved) {
                again |= start.alone == null;
            } else if (done.containsKey(start.group) && done.get(start.group).went() != share) {
                discard(starts, done, start.group);
            }
            again |= !start.held && start.solved && !done.containsKey(start.group);
        }
        return again;
    }

    /** Wakes the bodies the caller wants awake, each with all that lies against it. */
    private void wakeAsked(List<Start> starts, Map<BodyId, WakeCause> woken) {
        for (Start start : starts) {
            WakeCause cause = woken.get(start.body.id());
            if (cause != null) {
                wake(starts, start, cause, new ArrayDeque<>());
            }
            if (cause != null && start.woke != null) {
                // Somebody she lies against may have woken her already.
                start.woke = cause;
            }
        }
    }

    /** Wakes the bodies that somebody who moves runs into, each with all that lies against it. */
    private void wakeTouched(List<Start> starts, GroundCells cells) {
        Deque<Start> awake = new ArrayDeque<>();
        starts.stream().filter(start -> !start.idle).forEach(awake::add);
        while (!awake.isEmpty()) {
            Start one = awake.poll();
            one.tiedTo.stream().filter(other -> other.idle)
                    .forEach(other -> wake(starts, other, WakeCause.CONTACT, awake));
            for (Start other : starts) {
                if (other.idle && !other.body.fixed() && one.reach.meets(other.reach) && touches(one, other, cells)) {
                    wake(starts, other, WakeCause.CONTACT, awake);
                }
            }
        }
    }

    /** Wakes the bodies that coast and may touch something soon, and lets those coast that may. */
    private void coast(List<Start> starts, Input input, GroundCells cells) {
        // The shields of somebody who is not stepped may go up from one step to the next.
        boolean lookAll = !input.changed().isEmpty() || !input.taken().isEmpty()
                || starts.stream().anyMatch(start -> start.idle && !start.pools.isEmpty());
        for (Start start : starts) {
            if (start.coasts() && !start.pools.isEmpty()) {
                wake(starts, start, WakeCause.CHANGED, new ArrayDeque<>());
            }
            if (start.coasts() && (lookAll || start.body.coast().orElseThrow().untilLook() == 0)
                    && !clear(start, clump(start, starts), starts, cells, true)) {
                wake(starts, start, WakeCause.CONTACT, new ArrayDeque<>());
            }
        }
        for (Start start : starts) {
            if (!mayCoast(start, input)) {
                continue;
            }
            List<Start> all = clump(start, starts);
            if (all.get(0) != start || !all.stream().allMatch(one -> mayCoast(one, input))
                    || !shares.over(new HashSet<>(all.stream().map(one -> one.body.id().value()).toList()))) {
                continue;
            }
            boolean loose = all.stream().anyMatch(one -> book.liesLoose(one.body.id().value()));
            Optional<List<Coast>> coasts = Coasts.together(all.stream().map(one -> one.body).toList(), loose);
            // Looking at every place on the way costs more than a step, so it is done once a second at most.
            boolean thorough = start.body.finishedSteps() % Coasts.LOOK == 0;
            for (int at = 0; coasts.isPresent() && at < all.size(); at++) {
                all.get(at).way = new Coasts.Way(all.get(at).body, List.of(), all.get(at).outside,
                        coasts.get().get(at));
            }
            if (coasts.isPresent() && all.stream().allMatch(one -> clear(one, all, starts, cells, thorough))) {
                for (int at = 0; at < all.size(); at++) {
                    all.get(at).coast(coasts.get().get(at));
                }
            }
        }
    }

    private boolean mayCoast(Start start, Input input) {
        long number = start.body.id().value();
        return !start.idle && start.woke == null && !start.solved && !start.changed && start.due == 1.0
                && input.alone().contains(start.body.id()) && !start.outside.pushes()
                && start.tiedTo.isEmpty() && start.pools.isEmpty()
                && start.body.feet().values().stream().allMatch(foot -> foot.in() == 0.0)
                && !book.onGround(number) && !marks.about(number);
    }

    /** A body and all that hang on it or lie against it, directly or through others, in the order of their ranks. */
    private List<Start> clump(Start first, List<Start> starts) {
        Set<Long> all = new HashSet<>(Set.of(first.body.id().value()));
        Deque<Long> more = new ArrayDeque<>(all);
        while (!more.isEmpty()) {
            book.beside(more.poll()).stream().filter(all::add).forEach(more::add);
        }
        return starts.stream().filter(start -> all.contains(start.body.id().value())).toList();
    }

    /**
     * Whether a body touches nothing in the next seconds but those of its clump, as far as anybody can know.
     *
     * @param all whether to look at every place on its way when balls and boxes do not settle it
     */
    private static boolean clear(Start one, List<Start> mates, List<Start> starts, GroundCells cells, boolean all) {
        if (one.way().near(cells) && !(all && misses(one, null, cells)
                && (!cells.sawUnknown() || misses(one, null, cells.unknown())))) {
            return false;
        }
        for (Start other : starts) {
            if (!mates.contains(other) && !one.way().clearOf(other.way()) && !(all && misses(one, other, cells))) {
                return false;
            }
        }
        return true;
    }

    private static boolean misses(Start one, Start other, GroundCells cells) {
        Mover a = one.mover(one.body);
        Mover b = other == null ? new Mover(cells, 0) : other.mover(other.body);
        int places = one.way().places(other == null ? null : other.way());
        for (int place = 0; place <= places; place++) {
            double seconds = Coasts.AHEAD * place / Math.max(1, places);
            a.look(one.way().at(seconds));
            if (other != null) {
                b.look(other.way().at(seconds));
            }
            if (inEachOther(a, b) || other != null && Faces.touch(a, b)) {
                return false;
            }
        }
        return places >= 0;
    }

    private void wake(List<Start> starts, Start first, WakeCause cause, Deque<Start> awake) {
        Deque<Start> pile = new ArrayDeque<>(List.of(first));
        while (!pile.isEmpty()) {
            Start one = pile.poll();
            if (one.woke != null || one.body.fixed() || one != first && !one.idle) {
                continue;
            }
            one.wake(one == first ? cause : WakeCause.CONTACT);
            awake.add(one);
            List<Long> beside = book.beside(one.body.id().value());
            starts.stream().filter(start -> start.idle && beside.contains(start.body.id().value())).forEach(pile::add);
            one.tiedTo.stream().filter(start -> start.idle).forEach(pile::add);
        }
    }

    /** Wakes a body that somebody was thrown into, and joins it with all that lies against it. */
    private void wakePile(List<Start> starts, Start first) {
        Deque<Start> pile = new ArrayDeque<>();
        wake(starts, first, WakeCause.CONTACT, pile);
        pile.forEach(one -> join(starts, first, one));
    }

    /** Both a physical constraint and an external link put the two endpoints on the same clock. */
    private static void tie(List<Start> starts, List<Joint> joints, List<StepInput.Link> links) {
        if (links.isEmpty() && joints.isEmpty()) {
            return;
        }
        Map<BodyId, Start> byId = new HashMap<>();
        starts.forEach(start -> byId.put(start.body.id(), start));
        for (Joint joint : joints) {
            tie(byId.get(joint.first().body()), byId.get(joint.second().body()));
        }
        for (StepInput.Link link : links) {
            tie(byId.get(link.first()), byId.get(link.second()));
        }
    }

    private static void tie(Start one, Start other) {
        if (one != null && other != null && !one.tiedTo.contains(other)) {
            one.tiedTo.add(other);
            other.tiedTo.add(one);
        }
    }

    /** The bodies that have to wake, with those that got a joint or lost one since the last step. */
    private Map<BodyId, WakeCause> woken(Input input) {
        Set<Joint> now = new HashSet<>(input.joints());
        if (now.equals(joints)) {
            return input.woken();
        }
        Map<BodyId, WakeCause> woken = new HashMap<>(input.woken());
        Set<Joint> other = new HashSet<>(now);
        other.addAll(joints);
        other.removeIf(joint -> now.contains(joint) && joints.contains(joint));
        input.bodies().stream().filter(body -> body.activity() != Activity.AWAKE
                && other.stream().anyMatch(joint -> joint.holds(body.id())))
                .forEach(body -> woken.putIfAbsent(body.id(), WakeCause.CHANGED));
        return woken;
    }

    /** Remembers the joints. A body that did not take the step has yet to hear of what changed on hers. */
    private void joints(List<Joint> given, Set<BodyId> held) {
        Set<Joint> now = new HashSet<>(given);
        now.removeIf(joint -> !joints.contains(joint) && held.stream().anyMatch(joint::holds));
        joints.stream().filter(joint -> held.stream().anyMatch(joint::holds)).forEach(now::add);
        joints.clear();
        joints.addAll(now);
    }

    private static void join(List<Start> starts, Start one, Start other) {
        int from = Math.max(one.group, other.group);
        int to = Math.min(one.group, other.group);
        for (Start start : starts) {
            if (start.group == from || start.group == to) {
                start.group = to;
                start.solved = true;
            }
        }
        if (one.crash != other.crash) {
            unite(starts, one, other);
        }
    }

    /**
     * Ground nobody knows yet is neither solid nor empty. A body that would touch some in this step does not take the
     * step, and neither does anybody she touches, or who would run into her while she waits. Returns whether there
     * were any.
     */
    private boolean holdBeforeUnknown(List<Start> starts, Map<Integer, GroupStep> done, GroundCells cells) {
        Start first = null;
        for (Start start : starts) {
            if (!start.idle && !start.held && start.nearGround
                    && (first == null || start.group < first.group)
                    && (cells.sawUnknown() || start.solved && done.get(start.group).sawUnknownGround())
                    && touchesUnknown(start, done.get(start.group), cells.unknown())) {
                first = start;
            }
        }
        if (first == null) {
            return false;
        }
        hold(starts, first.crash);
        for (boolean more = true; more;) {
            more = false;
            for (Start held : starts) {
                for (Start other : starts) {
                    if (held.why == HeldReason.GROUND_UNKNOWN && !other.held && !other.idle
                            && other.reach.meets(held.reach) && touches(other, held, cells)) {
                        hold(starts, other.crash);
                        more = true;
                    }
                }
            }
        }
        return true;
    }

    private static void hold(List<Start> starts, int crash) {
        // A fixed end of a tow is idle but shares the very same solve. It cannot rerun on its own.
        starts.stream().filter(start -> start.crash == crash && (!start.idle || start.solved))
                .forEach(start -> start.hold(HeldReason.GROUND_UNKNOWN));
    }

    /** Until the step is accepted, newly separated wrecks travel from the same pose as their parent. */
    private static boolean touchesUnknown(Start start, GroupStep group, GroundCells unknown) {
        if (!start.solved) {
            return touchesUnknown(start.moved(start.alone), unknown);
        }
        Mover parent = group.mover(start.rank);
        if (touchesUnknown(parent, unknown)) {
            return true;
        }
        for (Breakup.Piece piece : group.pieces()) {
            if (piece.parent == parent && touchesUnknown(new Mover(piece.body, start.rank, Outside.NONE, false,
                    parent.started), unknown)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a body touches a cell on its way through the step. */
    private static boolean touchesUnknown(Mover mover, GroundCells unknown) {
        if (mover.gone) {
            return false;
        }
        Mover ground = new Mover(unknown, 0);
        int parts = Math.max(1, (int) Math.ceil(mover.movedSince(mover.started) / GroupStep.TRAVEL));
        for (int part = 0; part <= parts; part++) {
            mover.look(mover.onTheWay((double) part / parts));
            if (inEachOther(mover, ground)) {
                return true;
            }
        }
        return false;
    }

    /** Whether two bodies, or a body and the ground, touch in this step if they fly on freely. */
    private boolean touches(Start one, Start other, GroundCells cells) {
        Mover a = one.mover(one.body);
        Mover b = other == null ? new Mover(cells, 0) : other.mover(other.body);
        LiveContact contact = book.get(a, b);
        if (contact != null && contact.quiet == 0 || marks.between(a, b)) {
            return true;
        }
        double step = RegionConfig.STEP * (other == null ? one.share : Math.max(one.share, other.share));
        double travel = Reach.travel(a, b, step, true);
        double partsNeeded = travel / GroupStep.TRAVEL;
        if (other != null && travel > Patches.SCRATCH) {
            // Two corners can catch and clear again between the coarse samples. Use the same
            // travel bound as the first hull impact, without refining a shield-only approach.
            double hull = a.shields.isEmpty() && b.shields.isEmpty() ? travel : Reach.travel(a, b, step, true, false);
            partsNeeded = Math.max(partsNeeded, hull / Patches.SCRATCH);
        }
        int parts = (int) Math.min(4096, Math.ceil(partsNeeded));
        for (int part = 0; part <= Math.max(1, parts); part++) {
            double seconds = step * part / Math.max(1, parts);
            a.look(one.at(seconds));
            if (other != null) {
                b.look(other.at(seconds));
            }
            if (inEachOther(a, b) || Faces.touch(a, b)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inEachOther(Mover one, Mover other) {
        boolean swap = other.body != null && other.body.cellCount() < one.body.cellCount();
        boolean[] any = new boolean[1];
        PairLook.at(swap ? other : one, swap ? one : other, (ax, ay, az, bx, by, bz, dx, dy, dz) -> {
            any[0] = true;
            return false;
        });
        return any[0];
    }

    private GroupStep solve(Input input, Giving giving, List<Start> starts, int group,
            Map<BlockCell, GroundCells.Damage> earlier) {
        double share = starts.stream().filter(start -> start.group == group).findFirst().orElseThrow().share;
        // A crash that had to stop in the middle of a step has many blocks to take off, so it goes on carefully.
        boolean careful = share < 1.0;
        GroupStep one = group(input, share, careful, giving, starts, group, earlier);
        if (!one.run()) {
            starts.get(group).retryWork += one.work();
            careful = true;
            one = group(input, share, true, giving, starts, group, earlier);
            one.run();
        }
        while (one.rejectedLandings() != null) {
            // Replay from the original forks. Each pass restores at least one more body and part,
            // including all simultaneous ground stops in an island connected by a slack tow.
            var retry = group(input, share, careful, giving, starts, group, earlier);
            if (!retry.retryLandings(one.rejectedLandings())) {
                starts.get(group).retryWork += retry.work();
                break;
            }
            starts.get(group).retryWork += one.work();
            one = retry;
        }
        return one;
    }

    private GroupStep group(Input input, double share, boolean careful, Giving giving, List<Start> starts, int group,
            Map<BlockCell, GroundCells.Damage> earlier) {
        List<Mover> movers = new ArrayList<>();
        boolean nearGround = false;
        for (Start start : starts) {
            if (start.group == group) {
                Mover mover = start.mover(start.body.fork());
                mover.was = start.body;
                start.taken.forEach(cell -> mover.lost.put(cell, null));
                movers.add(mover);
                nearGround |= start.nearGround;
            }
        }
        Set<Long> numbers = numbers(movers);
        return new GroupStep(input, share, careful, config, giving, book, marks.of(numbers), movers,
                nearGround ? new GroundCells(source, materials, ground, numbers, earlier) : null);
    }

    private static Set<Long> numbers(List<Mover> movers) {
        Set<Long> numbers = new HashSet<>(Set.of(0L));
        movers.forEach(mover -> numbers.add(mover.number()));
        return numbers;
    }

    /** A body that touches nothing. */
    private static EngineBody alone(Start start, Input input) {
        EngineBody body = start.body.fork();
        if (start.share == 0.0) {
            return body;
        }
        FreeMotion motion = new FreeMotion(body.motion(), body.mass(), start.share * RegionConfig.STEP, start.outside,
                true);
        if (!body.given().isEmpty()) {
            Given given = new Given(body);
            WorldVector own = motion.ownChange();
            WorldVector ownTurning = motion.ownTurning();
            given.own(own, ownTurning);
            given.nature(motion.finish().velocity().minus(body.motion().velocity()).minus(own),
                    motion.finish().spin().minus(body.motion().spin()).minus(ownTurning));
            body.given(given.parts());
        }
        body.motion(motion.finish());
        start.feet = body.feet().isEmpty() ? List.of() : body.feetOut(start.share * RegionConfig.STEP, cell -> 0.0);
        if (!start.outside.supports()) {
            body.restless();
        } else if (Rest.calm(start.moved(body), !input.restless().contains(body.id()))) {
            start.rests = true;
            body.rest();
        }
        return body;
    }

    /** Every surviving piece still belongs to its parent's tentative solve until the step is accepted. */
    private record End(Start start, Mover mover, Reach reach) {
    }

    /**
     * Joins groups whose bodies ended up in each other although nobody saw it coming, because a crash turned one of
     * them aside. Their step is done again from the start. Returns whether there were any.
     */
    private boolean joinWhatMet(List<Start> starts, Map<Integer, GroupStep> done) {
        if (done.isEmpty() && starts.stream().noneMatch(start -> start.held)) {
            return false;
        }
        List<End> ends = new ArrayList<>(starts.size());
        for (Start start : starts) {
            Mover end = start.held ? start.mover(start.origin)
                    : start.solved ? done.get(start.group).mover(start.rank) : start.mover(start.alone);
            if (!end.gone) {
                end.look(start.coasts() ? start.at(RegionConfig.STEP) : end.body.motion());
                ends.add(new End(start, end, around(start, end)));
            }
        }
        // Breakup already removed these cells from the parent. Wrecks have no shield of their own.
        for (GroupStep group : done.values()) {
            for (Breakup.Piece piece : group.pieces()) {
                Start owner = starts.get(piece.parent.rank);
                Mover end = new Mover(piece.body, owner.rank, Outside.NONE, false);
                ends.add(new End(owner, end, around(owner, end)));
            }
        }
        boolean any = false;
        for (End a : ends) {
            Start one = a.start();
            for (End b : ends) {
                Start other = b.start();
                if (one.rank < other.rank && one.group != other.group && (one.solved || other.solved || one.held
                        || other.held) && !(one.held && other.held) && !(one.idle && other.idle)
                        && a.reach().meets(b.reach())
                        && (inEachOther(a.mover(), b.mover()) || Faces.touch(a.mover(), b.mover()))) {
                    any = true;
                    discard(starts, done, one.group);
                    discard(starts, done, other.group);
                    for (Start start : List.of(one, other)) {
                        if (start.idle && !start.body.fixed()) {
                            wakePile(starts, start);
                        }
                    }
                    join(starts, one, other);
                }
            }
        }
        return any;
    }

    /** A box round a body at the end of the step. */
    private static Reach around(Start start, Mover end) {
        return start.coasts() ? start.reach : Reach.of(end.body, end.shields, Outside.NONE, 0.0, false);
    }

    private Outcome outcome(Input input, List<Start> starts, Map<Integer, GroupStep> done,
            Map<BlockCell, GroundCells.Damage> groundNow) {
        // Whatever may still fail comes first. From then on the step is kept, and nobody outside is asked any more.
        GroundCells cells = new GroundCells(source, materials, ground, Set.of());
        cells.changed().putAll(groundNow);
        Map<BodyId, Set<BlockCell>> stoodOn = new TreeMap<>();
        for (Start start : starts) {
            if (!start.idle && !start.held) {
                Set<BlockCell> touched = start.solved ? done.get(start.group).mover(start.rank).stoodOn : Set.of();
                stoodOn.put(start.body.id(), touched);
                stands.look(start.body.id(), touched, cells);
            }
        }
        Map<BodyId, EngineBody> bodies = new TreeMap<>();
        Map<BodyId, List<OutsideTotal>> outside = new HashMap<>();
        Map<BodyId, List<ContactSpeedChange>> fromContacts = new HashMap<>();
        Map<BodyId, Double> left = new TreeMap<>();
        List<Change> changes = new ArrayList<>();
        for (Start start : starts) {
            if (start.held) {
                bodies.put(start.origin.id(), start.origin);
                continue;
            }
            left.put(start.body.id(), start.due - start.share);
            if (start.coasts()) {
                Coasts.step(start.body);
            }
            if (!start.solved) {
                bodies.put(start.body.id(), start.alone);
                for (BlockCell cell : start.feet) {
                    changes.add(new Change.CellDamaged(input.step(), start.body.id(), cell,
                            start.alone.wearAt(cell.x(), cell.y(), cell.z()),
                            start.alone.depthAt(cell.x(), cell.y(), cell.z())));
                }
                if (!start.idle && start.share > 0.0) {
                    OutsideSum sum = new OutsideSum();
                    new FreeMotion(start.body.motion(), start.body.mass(), start.share * RegionConfig.STEP,
                            start.outside, true).report(sum);
                    outside.put(start.body.id(), sum.list());
                }
            }
        }
        for (Breakup.Piece piece : named(input.lastId(), done.values())) {
            bodies.put(piece.body.id(), piece.body);
            changes.add(piece.told(input.step()));
        }
        Set<Long> idle = new HashSet<>();
        Map<BodyId, HeldReason> held = new HashMap<>();
        for (Start start : starts) {
            BodyId id = start.body.id();
            if (start.held) {
                held.put(id, start.why);
                idle.add(id.value());
                continue;
            }
            if (start.woke != null) {
                changes.add(new Change.Woke(input.step(), id, start.woke));
            }
            if (start.idle || start.share == 0.0 && !start.solved) {
                idle.add(id.value());
            }
            if (start.rests) {
                changes.add(new Change.CameToRest(input.step(), id));
            }
        }
        book.age(idle);
        for (var entry : done.entrySet()) {
            GroupStep group = entry.getValue();
            for (Change change : group.told()) {
                BlockCell soil = change instanceof Change.GroundDamaged dent ? dent.cell()
                        : change instanceof Change.GroundLost lost ? lost.cell() : null;
                // The ground map and its replay must agree, even if separate hulls bear on the same block.
                if (soil == null) {
                    changes.add(change);
                } else if (groundNow.get(soil).equals(group.groundChanges().get(soil))) {
                    changes.add(change);
                    var prior = ground.get(soil);
                    var now = groundNow.get(soil);
                    if (now.gone() || (prior == null ? now.depth().quarters() > 0
                            : !prior.depth().equals(now.depth()))) {
                        starts.get(entry.getKey()).groundWrites++;
                    }
                }
            }
            Heirs.handOn(group, book);
            for (Mover mover : group.bodies()) {
                BodyId id = mover.body.id();
                if (mover.gone) {
                    changes.add(new Change.Removed(group.step(), id));
                    forget(id);
                } else {
                    bodies.put(id, mover.body);
                    if (group.rests && !mover.still) {
                        changes.add(new Change.CameToRest(input.step(), id));
                    }
                }
                outside.put(id, mover.outsideSum.list());
                fromContacts.put(id, told(mover));
            }
            for (Touching pair : group.pairs) {
                if (pair.contact != null) {
                    pair.contact.quiet = pair.touched || pair.contact.hooked() ? 0
                            : pair.contact.quiet + (group.went() > 0.0 ? 1 : 0);
                    // age() already expired the old contact. A joint or a third body can still
                    // keep these two in the same solve, which holds its own copy of the contact.
                    if (pair.contact.quiet > LiveContact.APART || pair.one.gone || pair.other.gone) {
                        continue;
                    }
                    book.keep(pair.contact);
                    if (pair.other.body != null) {
                        shares.join(pair.one.body.id(), pair.other.body.id());
                    }
                }
            }
            marks.replace(numbers(group.bodies()), group.marks);
        }
        ground.putAll(groundNow);
        stoodOn.forEach((body, touched) -> {
            if (bodies.containsKey(body)) {
                stands.step(input.step(), body, touched, cells, changes);
            }
        });
        if (changes.stream().anyMatch(change -> change instanceof Change.CameToRest)) {
            Coasts.lookNow(bodies.values());
        }
        changes.sort(IN_ORDER);
        count(starts, done, bodies, left, input.limited());
        List<ContactGroup> groups = new ArrayList<>();
        for (GroupStep group : done.values()) {
            if (!group.idle()) {
                groups.add(group.group(work(numbers(group.bodies())), config.patchesPerGroup()));
            }
        }
        groups.sort(Comparator.comparing(group -> group.bodies().get(0)));
        joints(input.joints(), held.keySet());
        // A body can also lose its last block in the step that supplied the line.
        joints.removeIf(joint -> !bodies.containsKey(joint.first().body())
                || !bodies.containsKey(joint.second().body()));
        return new Outcome(bodies, changes, groups, outside, fromContacts, left, held, faces(starts, done));
    }

    /** Counts what each crash did, and which pieces belong to it now. */
    private void count(List<Start> starts, Map<Integer, GroupStep> done, Map<BodyId, EngineBody> bodies,
            Map<BodyId, Double> left, boolean limited) {
        Map<Integer, List<Start>> crashes = new TreeMap<>();
        starts.stream().filter(start -> !start.held).forEach(start -> crashes.computeIfAbsent(start.crash,
                missing -> new ArrayList<>()).add(start));
        for (List<Start> crash : crashes.values()) {
            WorkShares.Crash before = new WorkShares.Crash();
            List<BodyId> after = new ArrayList<>();
            Set<GroupStep> groups = new LinkedHashSet<>();
            for (Start start : crash) {
                BodyId id = start.body.id();
                before.bodies.add(id);
                before.solved |= start.solved;
                if (bodies.containsKey(id)) {
                    after.add(id);
                }
                if (start.solved) {
                    groups.add(done.get(start.group));
                }
            }
            long work = 0;
            int blocks = 0;
            for (Start start : crash) {
                work += start.retryWork;
                blocks += start.groundWrites;
            }
            boolean changed = false;
            for (GroupStep group : groups) {
                work += group.work();
                blocks += group.hullBlocks();
                // A detached wreck gets its own event outside told(). It still starts a fresh quiet period.
                changed |= !group.pieces().isEmpty() || !group.told().isEmpty() && !group.hangs();
                for (Breakup.Piece piece : group.pieces()) {
                    after.add(piece.body.id());
                    left.put(piece.body.id(), left.get(piece.parent.body.id()));
                    shares.join(piece.parent.body.id(), piece.body.id());
                }
            }
            shares.did(before, after, work, changed, blocks, crash.get(0).share * RegionConfig.STEP, limited);
        }
    }

    /** What every box spent. Remembers the faces that ran out; one that nobody is near is forgotten. */
    private List<FaceSpent> faces(List<Start> starts, Map<Integer, GroupStep> done) {
        List<FaceSpent> spent = new ArrayList<>();
        for (Start start : starts) {
            if (start.idle || start.held || start.share == 0.0 && !start.solved) {
                continue;
            }
            shieldsDown.keySet().removeIf(id -> id.body().equals(start.body.id()));
            Mover mover = start.solved ? done.get(start.group).mover(start.rank) : null;
            for (Shield shield : mover == null ? List.<Shield>of() : mover.shields) {
                FaceSpent told = shield.told(mover);
                if (told != null) {
                    spent.add(told);
                }
                if (shield.down != 0 && !mover.gone) {
                    shieldsDown.put(new ShieldId(start.body.id(), shield.kind), shield.down);
                }
            }
        }
        spent.sort(Comparator.comparing(FaceSpent::body).thenComparing(FaceSpent::kind));
        return spent;
    }

    /** Gives the pieces that broke off in this step their numbers: by the body they come off, then by their cells. */
    private static List<Breakup.Piece> named(long lastId, Collection<GroupStep> groups) {
        List<Breakup.Piece> pieces = new ArrayList<>();
        groups.forEach(group -> pieces.addAll(group.pieces()));
        pieces.sort(Comparator.<Breakup.Piece, BodyId>comparing(piece -> piece.parent.body.id())
                .thenComparing(piece -> first(piece.cells), GroupStep.BY_CELL));
        long next = lastId;
        for (Breakup.Piece piece : pieces) {
            piece.body = piece.body.named(new BodyId(++next));
        }
        return pieces;
    }

    private static BlockCell first(CellMask cells) {
        return Collections.min(cells.cells(), GroupStep.BY_CELL);
    }

    private static List<ContactSpeedChange> told(Mover mover) {
        List<ContactSpeedChange> list = new ArrayList<>();
        mover.fromContacts.forEach((other, change) -> list.add(new ContactSpeedChange(
                other == 0 ? Optional.empty() : Optional.of(new BodyId(other)), change[0], change[1])));
        return list;
    }

    /** The ground some bodies broke or pushed in so far. */
    private GroundWork work(Set<Long> bodies) {
        Set<BlockCell> broken = new TreeSet<>(GroupStep.BY_CELL);
        Set<BlockCell> packed = new TreeSet<>(GroupStep.BY_CELL);
        ground.forEach((cell, damage) -> {
            if (bodies.contains(damage.by())) {
                (damage.gone() ? broken : packed).add(cell);
            }
        });
        return new GroundWork(List.copyOf(broken), List.copyOf(packed));
    }

    /** The order of {@link Change}, for the kinds a solved step can cause. */
    private static final Comparator<Change> IN_ORDER = Comparator.comparingInt(RegionSolver::kind)
            .thenComparing(RegionSolver::body).thenComparing(RegionSolver::cell, GroupStep.BY_CELL);

    private static int kind(Change change) {
        return change instanceof Change.CellDamaged ? 0 : change instanceof Change.CellLost ? 1
                : change instanceof Change.GroundDamaged ? 2 : change instanceof Change.GroundLost ? 3
                : change instanceof Change.Removed ? 4 : change instanceof Change.Split ? 5
                : change instanceof Change.Woke ? 6 : change instanceof Change.CameToRest ? 7
                : change instanceof Change.OnGround ? 8 : change instanceof Change.OffGround ? 9 : 10;
    }

    private static BodyId body(Change change) {
        if (change instanceof Change.CellDamaged damaged) {
            return damaged.body();
        } else if (change instanceof Change.CellLost lost) {
            return lost.body();
        } else if (change instanceof Change.GroundDamaged damaged) {
            return damaged.by();
        } else if (change instanceof Change.GroundLost lost) {
            return lost.by();
        } else if (change instanceof Change.Split split) {
            return split.parent();
        } else if (change instanceof Change.Debris debris) {
            return debris.parent();
        } else if (change instanceof Change.Woke woke) {
            return woke.body();
        } else if (change instanceof Change.CameToRest rests) {
            return rests.body();
        } else if (change instanceof Change.OnGround on) {
            return on.body();
        } else if (change instanceof Change.OffGround off) {
            return off.body();
        }
        return ((Change.Removed) change).body();
    }

    private static BlockCell cell(Change change) {
        if (change instanceof Change.CellDamaged damaged) {
            return damaged.cell();
        } else if (change instanceof Change.CellLost lost) {
            return lost.cell();
        } else if (change instanceof Change.GroundDamaged damaged) {
            return damaged.cell();
        } else if (change instanceof Change.GroundLost lost) {
            return lost.cell();
        } else if (change instanceof Change.Split split) {
            return first(split.cells());
        } else if (change instanceof Change.Debris debris) {
            return first(debris.cells());
        } else if (change instanceof Change.OnGround on) {
            return on.cell();
        } else if (change instanceof Change.OffGround off) {
            return off.cell();
        }
        return new BlockCell(0, 0, 0);
    }

    /**
     * Puts bodies in an order that follows from what they are and how they move. Their numbers count only when two of
     * them are the same in everything, and then it makes no difference which one goes first.
     */
    private static final Comparator<EngineBody> BY_STATE = (a, b) -> {
        double[] one = state(a);
        double[] other = state(b);
        for (int at = 0; at < one.length; at++) {
            int by = Double.compare(one[at], other[at]);
            if (by != 0) {
                return by;
            }
        }
        return a.id().compareTo(b.id());
    };

    private static double[] state(EngineBody body) {
        BodyMass mass = body.mass();
        InertiaTensor i = mass.inertia();
        BodyMotion motion = body.motion();
        WorldPoint pivot = motion.pivot();
        WorldVector v = motion.velocity();
        WorldVector spin = motion.spin();
        return new double[] {body.fixed() ? 1 : 0, body.cellCount(), mass.kilograms(), v.x(), v.y(), v.z(), pivot.x(),
            pivot.y(), pivot.z(), i.ixx(), i.iyy(), i.izz(), i.ixy(), i.iyz(), i.ixz(), spin.x(), spin.y(), spin.z(),
            motion.rotation().x(), motion.rotation().y(), motion.rotation().z(), motion.rotation().w()};
    }
}

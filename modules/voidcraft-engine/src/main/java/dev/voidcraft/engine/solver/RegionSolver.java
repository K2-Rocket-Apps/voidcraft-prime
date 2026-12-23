package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.material.MaterialTable;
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
import java.util.HashMap;
import java.util.HashSet;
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

    public RegionSolver(RegionConfig config, MaterialTable table, GroundSource source) {
        this.materials = new Materials(table);
        this.source = source;
        this.config = config;
    }

    /**
     * What one step starts from, besides what is remembered.
     *
     * @param outside  what pushes on each body besides contacts
     * @param changed  bodies the caller added or gave blocks since the last step
     * @param taken    blocks the caller took out of each body since the last step
     * @param woken    bodies at rest that have to wake, and why
     * @param restless bodies that may not go to rest in this step
     * @param lastId   the highest number a body ever had; pieces that break off take the numbers after it
     */
    public record Input(long step, Collection<EngineBody> bodies, Map<BodyId, Outside> outside, Set<BodyId> changed,
            Map<BodyId, Set<BlockCell>> taken, Map<BodyId, WakeCause> woken, Set<BodyId> restless, long lastId,
            BreakRules rules) {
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
     */
    public record Outcome(Map<BodyId, EngineBody> bodies, List<Change> changes, List<ContactGroup> groups,
            Map<BodyId, List<OutsideTotal>> outside, Map<BodyId, List<ContactSpeedChange>> fromContacts) {
    }

    /** The bodies that lie against a body. */
    public List<BodyId> beside(BodyId body) {
        return book.beside(body.value()).stream().map(BodyId::new).toList();
    }

    /** Forgets what crashes did to these cells of the ground. Returns the bodies that touch one of them. */
    public List<BodyId> groundChanged(Collection<BlockCell> cells) {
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
        return Probe.taken(body, cell, new Mover(new GroundCells(source, materials.table, ground), 0))
                ? new CellUse(CellUse.Kind.GROUND, Optional.empty()) : CellUse.FREE;
    }

    /** One body before the step. */
    private static final class Start {

        EngineBody body;
        /** Why it woke in this step, or null. */
        WakeCause woke;
        /** Whether nothing works on it in this step: it is fixed, or it rests and nothing woke it. */
        boolean idle;
        final Outside outside;
        final boolean changed;
        final Set<BlockCell> taken;
        final int rank;
        final Reach reach;
        final boolean nearGround;
        /** Bodies with the same number are solved together. */
        int group;
        boolean solved;
        /** Where it is when nothing touches it. */
        EngineBody alone;
        /** Whether it went to rest in this step without touching anything. */
        boolean rests;

        Start(EngineBody body, Input input, int rank, GroundCells ground) {
            this.body = body;
            this.outside = input.outside().getOrDefault(body.id(), Outside.NONE);
            this.changed = input.changed().contains(body.id());
            this.taken = input.taken().getOrDefault(body.id(), Set.of());
            this.rank = rank;
            this.group = rank;
            this.reach = Reach.of(body, outside, RegionConfig.STEP, true);
            this.nearGround = !body.fixed() && reach.near(ground);
            // Somebody has to look whether she still hangs together.
            this.solved = !taken.isEmpty();
            this.idle = body.fixed() || body.activity() == Activity.RESTING;
        }

        void wake(WakeCause cause) {
            woke = cause;
            idle = false;
            body = body.fork();
            body.activity(Activity.AWAKE);
        }

        Mover mover(EngineBody on) {
            return new Mover(on, rank, outside, changed);
        }

        /** The body where it is now, as one that began the step where this one did. */
        Mover moved(EngineBody on) {
            return new Mover(on, rank, outside, changed, body.motion());
        }
    }

    /** One step for every body. */
    public Outcome step(Input input) {
        GroundCells cells = new GroundCells(source, materials.table, ground);
        List<EngineBody> ranked = new ArrayList<>(input.bodies());
        ranked.sort(BY_STATE);
        List<Start> starts = new ArrayList<>();
        for (EngineBody body : ranked) {
            starts.add(new Start(body, input, starts.size(), cells));
        }
        wake(starts, input.woken(), cells);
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
        Giving giving = new Giving(materials, input.rules());
        Map<Integer, GroupStep> done = new TreeMap<>();
        boolean again = true;
        while (again) {
            for (Start start : starts) {
                if (start.solved && !done.containsKey(start.group)) {
                    done.put(start.group, solve(input, giving, starts, start.group));
                } else if (!start.solved && start.alone == null) {
                    start.alone = start.idle ? start.body : alone(start, input);
                }
            }
            again = joinWhatMet(starts, done);
        }
        return outcome(input, starts, done);
    }

    /**
     * Wakes the bodies the caller wants awake, and those that somebody who moves runs into, each with all that lies
     * against it.
     */
    private void wake(List<Start> starts, Map<BodyId, WakeCause> woken, GroundCells cells) {
        Deque<Start> awake = new ArrayDeque<>();
        for (Start start : starts) {
            WakeCause cause = woken.get(start.body.id());
            if (cause != null) {
                wake(starts, start, cause, awake);
            }
        }
        starts.stream().filter(start -> !start.idle && start.woke == null).forEach(awake::add);
        while (!awake.isEmpty()) {
            Start one = awake.poll();
            for (Start other : starts) {
                if (other.idle && !other.body.fixed() && one.reach.meets(other.reach) && touches(one, other, cells)) {
                    wake(starts, other, WakeCause.CONTACT, awake);
                }
            }
        }
    }

    private void wake(List<Start> starts, Start first, WakeCause cause, Deque<Start> awake) {
        Deque<Start> pile = new ArrayDeque<>(List.of(first));
        while (!pile.isEmpty()) {
            Start one = pile.poll();
            if (one.woke != null || one.body.fixed()) {
                continue;
            }
            one.wake(one == first ? cause : WakeCause.CONTACT);
            awake.add(one);
            List<Long> beside = book.beside(one.body.id().value());
            starts.stream().filter(start -> start.idle && beside.contains(start.body.id().value())).forEach(pile::add);
        }
    }

    /** Wakes a body that somebody was thrown into, and joins it with all that lies against it. */
    private void wakePile(List<Start> starts, Start first) {
        Deque<Start> pile = new ArrayDeque<>();
        wake(starts, first, WakeCause.CONTACT, pile);
        pile.forEach(one -> join(starts, first, one));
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
    }

    /** Whether two bodies, or a body and the ground, touch in this step if they fly on freely. */
    private boolean touches(Start one, Start other, GroundCells cells) {
        Mover a = one.mover(one.body);
        Mover b = other == null ? new Mover(cells, 0) : other.mover(other.body);
        LiveContact contact = book.get(a, b);
        if (contact != null && contact.quiet == 0 || marks.between(a, b)) {
            return true;
        }
        int parts = (int) Math.min(4096, Math.ceil(Reach.travel(a, b, RegionConfig.STEP, true) / GroupStep.TRAVEL));
        for (int part = 0; part <= Math.max(1, parts); part++) {
            double seconds = RegionConfig.STEP * part / Math.max(1, parts);
            a.look(at(one, seconds));
            if (other != null) {
                b.look(at(other, seconds));
            }
            if (inEachOther(a, b)) {
                return true;
            }
        }
        return false;
    }

    private static BodyMotion at(Start start, double seconds) {
        return start.body.fixed() || seconds == 0.0 ? start.body.motion()
                : new FreeMotion(start.body.motion(), start.body.mass(), seconds, start.outside, true).finish();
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

    private GroupStep solve(Input input, Giving giving, List<Start> starts, int group) {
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
        GroupStep one = new GroupStep(input, config, giving, book, marks.of(numbers(movers)), movers,
                nearGround ? new GroundCells(source, materials.table, ground) : null);
        one.run();
        return one;
    }

    private static Set<Long> numbers(List<Mover> movers) {
        Set<Long> numbers = new HashSet<>(Set.of(0L));
        movers.forEach(mover -> numbers.add(mover.number()));
        return numbers;
    }

    /** A body that touches nothing. */
    private static EngineBody alone(Start start, Input input) {
        EngineBody body = start.body.fork();
        FreeMotion motion = new FreeMotion(body.motion(), body.mass(), RegionConfig.STEP, start.outside, true);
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
        if (!start.outside.supports()) {
            body.restless();
        } else if (Rest.calm(start.moved(body), !input.restless().contains(body.id()))) {
            start.rests = true;
            body.rest();
        }
        return body;
    }

    /**
     * Joins groups whose bodies ended up in each other although nobody saw it coming, because a crash turned one of
     * them aside. Their step is done again from the start. Returns whether there were any.
     */
    private boolean joinWhatMet(List<Start> starts, Map<Integer, GroupStep> done) {
        if (done.isEmpty()) {
            return false;
        }
        Map<Start, Mover> ends = new HashMap<>();
        for (Start start : starts) {
            Mover end = start.solved ? done.get(start.group).mover(start.rank) : start.mover(start.alone);
            if (!end.gone) {
                end.look(end.body.motion());
                ends.put(start, end);
            }
        }
        boolean any = false;
        for (Start one : starts) {
            for (Start other : starts) {
                if (one.rank < other.rank && one.group != other.group && (one.solved || other.solved)
                        && !(one.idle && other.idle) && ends.containsKey(one)
                        && ends.containsKey(other) && near(ends.get(one), ends.get(other))
                        && inEachOther(ends.get(one), ends.get(other))) {
                    done.remove(one.group);
                    done.remove(other.group);
                    for (Start start : List.of(one, other)) {
                        if (start.idle && !start.body.fixed()) {
                            wakePile(starts, start);
                        }
                    }
                    join(starts, one, other);
                    any = true;
                }
            }
        }
        return any;
    }

    private static boolean near(Mover one, Mover other) {
        return Reach.of(one.body, Outside.NONE, 0.0, false).meets(Reach.of(other.body, Outside.NONE, 0.0, false));
    }

    private Outcome outcome(Input input, List<Start> starts, Map<Integer, GroupStep> done) {
        Map<BodyId, EngineBody> bodies = new TreeMap<>();
        Map<BodyId, List<OutsideTotal>> outside = new HashMap<>();
        Map<BodyId, List<ContactSpeedChange>> fromContacts = new HashMap<>();
        for (Start start : starts) {
            if (!start.solved) {
                bodies.put(start.body.id(), start.alone);
                if (!start.idle) {
                    OutsideSum sum = new OutsideSum();
                    new FreeMotion(start.body.motion(), start.body.mass(), RegionConfig.STEP, start.outside, true)
                            .report(sum);
                    outside.put(start.body.id(), sum.list());
                }
            }
        }
        List<Change> changes = new ArrayList<>();
        for (Breakup.Piece piece : named(input.lastId(), done.values())) {
            bodies.put(piece.body.id(), piece.body);
            changes.add(piece.told(input.step()));
        }
        Set<Long> idle = new HashSet<>();
        for (Start start : starts) {
            BodyId id = start.body.id();
            if (start.woke != null) {
                changes.add(new Change.Woke(input.step(), id, start.woke));
            }
            if (start.idle) {
                idle.add(id.value());
            }
            if (start.rests) {
                changes.add(new Change.CameToRest(input.step(), id));
            }
        }
        book.age(idle);
        Map<BlockCell, GroundCells.Damage> groundNow = new HashMap<>();
        for (GroupStep group : done.values()) {
            changes.addAll(group.told());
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
                    pair.contact.quiet = pair.touched || pair.contact.hooked() ? 0 : pair.contact.quiet + 1;
                    book.keep(pair.contact);
                }
            }
            marks.replace(numbers(group.bodies()), group.marks);
            group.groundChanges().forEach((cell, damage) -> groundNow.merge(cell, damage, RegionSolver::worse));
        }
        ground.putAll(groundNow);
        GroundCells cells = new GroundCells(source, materials.table, ground);
        for (Start start : starts) {
            if (!start.idle && bodies.containsKey(start.body.id())) {
                stands.step(input.step(), start.body.id(), start.solved
                        ? done.get(start.group).mover(start.rank).stoodOn : Set.of(), cells, changes);
            }
        }
        changes.sort(IN_ORDER);
        List<ContactGroup> groups = new ArrayList<>();
        for (GroupStep group : done.values()) {
            if (!group.idle()) {
                groups.add(group.group(work(numbers(group.bodies())), config.patchesPerGroup()));
            }
        }
        groups.sort(Comparator.comparing(group -> group.bodies().get(0)));
        return new Outcome(bodies, changes, groups, outside, fromContacts);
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

    /** Two groups may dig in the same ground in one step. What is left of a cell is what the worse of them left. */
    private static GroundCells.Damage worse(GroundCells.Damage one, GroundCells.Damage other) {
        if (one.gone() != other.gone()) {
            return one.gone() ? one : other;
        }
        int byWear = Double.compare(one.wear(), other.wear());
        return byWear > 0 || byWear == 0 && one.by() < other.by() ? one : other;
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

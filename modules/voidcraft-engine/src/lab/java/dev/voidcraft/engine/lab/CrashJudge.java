package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.MarkedOverlap;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Watches a run and refuses what cannot be true. It gets only what any caller of the engine gets: the start, and after
 * every step the view and the list of changes. It keeps its own copy of the cells and does its own sums, and shares no
 * code with the solver.
 */
public final class CrashJudge {

    /** The most two blocks may overlap after a step, beyond what is visibly crushed: a quarter of a block. */
    public static final double OVERLAP = 0.25;
    /** The most they may overlap on the way between two steps. The way is guessed as a straight line, so it is more. */
    private static final double OVERLAP_ON_THE_WAY = 0.35;
    /** From here on the two blocks are as good as in the same place. */
    private static final double SAME_PLACE = 0.75;
    /** The most speed they may come apart with, as a share of the closing speed. */
    public static final double SEPARATION = 0.05;
    /** The most damage that may have slowed nobody, as a share. */
    public static final double UNPAID = 0.05;
    /** A part of a ship that broke is the ship as well from this share of the weight she had when she was whole. */
    public static final double PART = 0.25;
    /** The most energy or momentum that may be missing, as a share of what is at stake. */
    public static final double RESIDUAL = 0.01;

    /** A step of the engine, in seconds. */
    private static final double STEP = 1.0 / 60.0;

    private final Scene scene;
    private final MaterialTable table;
    private final SortedMap<BodyId, JudgeBody> bodies = new TreeMap<>();
    private final Map<String, BodyId> ids = new HashMap<>();
    private final JudgeGround ground;
    /** The meetings of the scene, in its order. */
    private final List<Watch> watches = new ArrayList<>();
    /** What a body has weighed as a whole, by its name at the start. */
    private final Map<String, Double> whole = new HashMap<>();
    /** The names that count as a ship: those of the start, and every part that is big enough. */
    private final Set<String> ships = new HashSet<>();
    private final List<Fault> faults = new ArrayList<>();
    private final Set<Fault.Kind> told = EnumSet.noneOf(Fault.Kind.class);
    private final SortedMap<String, Integer> lost = new TreeMap<>();
    private final List<Integer> lostByStep = new ArrayList<>();
    private final List<String> story = new ArrayList<>();
    private final Map<String, List<String>> ownStories = new HashMap<>();
    private final Map<BodyId, Long> finished = new HashMap<>();
    private final Map<String, Long> looked = new HashMap<>();
    private record Exemption(BodyId body, BlockCell cell, Optional<BodyId> other) {
    }

    private Set<Exemption> marked = Set.of();
    private final Map<BodyId, String> labels = new HashMap<>();
    private final Set<String> touching = new HashSet<>();
    /** Those that push or pull on each other in this step. */
    private final Set<String> joined = new HashSet<>();
    private final Set<String> hooked = new HashSet<>();
    /** The bodies that touch the ground at the end of this step, and those that did so at any time in it. */
    private final Set<String> grounded = new HashSet<>();
    private final Set<String> hitGround = new HashSet<>();
    private long step;
    private int mostMarked;
    private double worstOverlap;
    private double damage;
    private double unpaid;
    private double thrown;
    private double paidForBreaking;
    private double paidForCuts;
    private final Map<BodyId, Double> joints = new HashMap<>();
    private double outsideWork;
    private double outsideGiven;
    private double outsidePush;
    private double energyLeft;
    private double worstEnergy;
    private WorldVector momentumLeft = WorldVector.ZERO;
    private double worstMomentum;
    private final double motionAtStart;
    private double motionNow;
    private double takenOut;
    private WorldVector momentumNow;

    /**
     * What the judge keeps of one meeting. When one of the two breaks and a part is big enough to be that ship, the
     * part has a watch of its own from then on, which begins with all that was known until then.
     */
    private static final class Watch implements Cloneable {

        Meeting meeting;
        /** The meetings of the parts; empty for a part. */
        List<Watch> parts = new ArrayList<>();
        long touchedAt = -1;
        double rate;
        double closing;
        double separation;
        MeetingReport.Peak peak;
        MeetingReport.Peak firstOver;
        /** The same with nothing taken off for two that hang together and turn as one. */
        double centresApart;
        /** They hang together, and turn so fast that they would come apart like that if they let go. */
        boolean hangs;
        /** How far the middles of the two are from each other. */
        double between = Double.NaN;
        /** How fast they closed before they came apart like that. Two bodies are judged by their first touch. */
        double hitBefore;
        /** How fast they closed the last time they hit. */
        double hit;
        /** Whether she lay on the ground after the last step. */
        boolean grounded;
        double reachAtTouch;
        double lastReach;
        /** How far the two were apart along the line of flight before the step they touched in. */
        double gap = Double.NaN;
        double depth;
        double damage;
        double damageClosing;
        double stake;
        double push;
        /** The damage of this meeting and of those of its parts, and how much of it came while its two closed. */
        double allDamage;
        double allClosing;
        /** One of the two was taken out of the region, so there is nothing more to see. */
        boolean closed;

        Watch(Meeting meeting) {
            this.meeting = meeting;
        }

        /** The same meeting for a part of one of the two. */
        Watch of(Meeting part) {
            try {
                Watch watch = (Watch) clone();
                watch.meeting = part;
                watch.parts = List.of();
                return watch;
            } catch (CloneNotSupportedException impossible) {
                throw new AssertionError(impossible);
            }
        }

        List<Watch> all() {
            List<Watch> all = new ArrayList<>(List.of(this));
            all.addAll(parts);
            return all;
        }

        double share() {
            return hitBefore <= 0.0 ? 0.0 : separation / hitBefore;
        }
    }

    public CrashJudge(Scene scene) {
        this.scene = scene;
        this.table = scene.table();
        this.ground = new JudgeGround(scene.ground(), scene.groundTop());
        long id = 1;
        for (LabBody body : scene.bodies()) {
            add(new BodyId(id++), new JudgeBody(body.name(), body.kind() == BodyKind.FIXED, table,
                    cells -> body.hull().forEach(table, cells), body.motion()));
            lost.put(body.name(), 0);
            whole.put(body.name(), body(body.name()).kilograms());
            ships.add(body.name());
        }
        for (Meeting meeting : scene.meetings()) {
            Watch watch = new Watch(meeting);
            watch.rate = rate(meeting);
            watch.lastReach = reach(meeting);
            stake(watch);
            watches.add(watch);
        }
        this.motionAtStart = motion();
        this.motionNow = motionAtStart;
        this.momentumNow = momentum();
    }

    private void add(BodyId id, JudgeBody body) {
        bodies.put(id, body);
        ids.put(body.label, id);
        labels.put(id, body.label);
    }

    /** The name the judge uses for a body: a piece is called after the body it came off and its first cell. */
    String nameOf(BodyId id) {
        return bodies.get(id).label;
    }

    /** Whether going on can only show more of the same: one body went through another, or a number is gone. */
    public boolean hopeless() {
        return told.contains(Fault.Kind.WENT_THROUGH) || told.contains(Fault.Kind.NOT_A_NUMBER);
    }

    /** Whether every pair that was to meet has met, none closes any more, and none may still come apart too fast. */
    public boolean over() {
        return !hangs() && all().allMatch(watch -> watch.touchedAt >= 0
                && (watch.closed || watch.rate <= 1e-3 * watch.closing));
    }

    /** Whether two hang together and turn so fast that it would be a bounce if they let go. */
    public boolean hangs() {
        return all().anyMatch(watch -> !watch.closed && watch.hangs);
    }

    /** The meetings of the scene and those of all parts. */
    private Stream<Watch> all() {
        return watches.stream().flatMap(watch -> watch.all().stream());
    }

    /** Looks at one finished step. */
    public void step(StepResult result) {
        step = result.step();
        joints.clear();
        Optional<String> bad = Numbers.firstBad(result);
        if (bad.isPresent()) {
            fault(Fault.Kind.NOT_A_NUMBER, bad.get());
            return;
        }
        Map<BodyId, BodyMotion> before = new HashMap<>();
        bodies.forEach((id, body) -> before.put(id, body.motion));
        all().filter(watch -> !watch.closed && watch.touchedAt < 0).forEach(watch ->
                watch.gap = signOfTouch(watch.meeting, result) ? gap(watch.meeting) : Double.NaN);
        SortedMap<String, List<String>> told = new TreeMap<>();
        int lostNow = 0;
        Map<Watch, Double> damageNow = new HashMap<>();
        for (Change change : result.changes()) {
            lostNow += apply(change, before, damageNow, told);
        }
        lostByStep.add(lostNow);
        hitGround.clear();
        joined.clear();
        // A hook on a face that changed hands has not yet pulled under the new body's number.
        // Count the shared turn, without inventing a push or dating a first impact from it.
        hooked.clear();
        for (ContactId id : result.view().hooked()) {
            hooked.add(nameOf(id.first()) + " and " + nameOf(id.second().orElseThrow()));
        }
        SortedMap<String, String> poses = new TreeMap<>();
        Set<BodyId> moved = new HashSet<>();
        for (BodyView view : result.view().bodies().values()) {
            JudgeBody body = bodies.get(view.id());
            if (body == null) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, view.id() + " is there and was never added");
                continue;
            }
            body.motion = view.motion();
            check(view, body);
            for (ContactSpeedChange push : view.fromContacts()) {
                String other = push.other().map(bodies::get).map(found -> found.label).orElse("the ground");
                // A short impact can end clear of the ground even before the next overlap sample.
                // Remember that strike without treating an airborne ship as supported.
                if (push.other().isEmpty() && push.velocity().y() > 0.0) {
                    hitGround.add(body.label);
                }
                touching.add(body.label + " and " + other);
                joined.add(body.label + " and " + other);
            }
            String pose = view.motion() + " " + view.cells();
            poses.put(body.label, pose);
            // A body that did not take this step has nothing new to tell, unless something happened to her.
            Long last = finished.put(view.id(), view.finishedSteps());
            if (view.held() == HeldReason.NONE) {
                moved.add(view.id());
            }
            if (last == null || last != view.finishedSteps() || told.containsKey(body.label)) {
                List<String> own = told.getOrDefault(body.label, new ArrayList<>());
                Collections.sort(own);
                ownStories.computeIfAbsent(body.label, name -> new ArrayList<>()).add(String.join("; ", own) + pose);
            }
        }
        told.values().forEach(Collections::sort);
        story.add(told.toString() + poses + marks(result.groups()));
        balance(result, moved);
        overlaps(before);
        for (Watch watch : watches) {
            for (Watch part : watch.all()) {
                double broken = damageNow.getOrDefault(part, 0.0);
                watch.allDamage += part.closed ? 0.0 : broken;
                watch.allClosing += !part.closed && part.rate > 0.0 ? broken : 0.0;
                watch(part, broken, result);
            }
            deeper(watch);
        }
    }

    private int apply(Change change, Map<BodyId, BodyMotion> before, Map<Watch, Double> damageNow,
            Map<String, List<String>> told) {
        if (change instanceof Change.CellLost gone) {
            JudgeBody body = bodies.get(gone.body());
            double wear = body == null ? 0.0 : body.wear.getOrDefault(gone.cell(), 0.0);
            MaterialRow row = body == null ? null : body.take(gone.cell());
            if (row == null) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, gone.body() + " lost " + gone.cell() + ", which was not there");
                return 0;
            }
            tell(told, body.label, "lost " + gone.cell());
            lost.merge(root(body.label), 1, Integer::sum);
            damaged(body.label, gone.contact(), gone.cause(), row, wear, damageNow);
            return 1;
        } else if (change instanceof Change.GroundLost gone) {
            double wear = ground.wear.getOrDefault(gone.cell(), 0.0);
            int row = ground.take(gone.cell());
            if (row == 0) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, "ground " + gone.cell() + " broke, and there was none that may");
                return 0;
            }
            tell(told, nameOf(gone.by()), "broke ground " + gone.cell());
            damaged(nameOf(gone.by()), Optional.of(new ContactId(gone.by(), Optional.empty(), 1)), gone.cause(),
                    table.row(row), wear, damageNow);
            return 1;
        } else if (change instanceof Change.GroundDamaged worn) {
            if (!ground.damage(worn.cell(), worn.wear(), worn.depth())) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, "ground " + worn.cell() + " wore, and there was none that may");
                return 0;
            }
            tell(told, nameOf(worn.by()), "wore ground " + worn.cell() + " " + worn.wear() + " " + worn.depth());
        } else if (change instanceof Change.CellDamaged worn) {
            JudgeBody body = bodies.get(worn.body());
            int row = body == null ? 0 : body.row(worn.cell().x(), worn.cell().y(), worn.cell().z());
            if (row == 0) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, worn.body() + " wore " + worn.cell() + ", which is not there");
                return 0;
            }
            tell(told, body.label, "wore " + worn.cell() + " " + worn.wear() + " " + worn.depth());
            body.wear.put(worn.cell(), worn.wear());
            body.depths.put(worn.cell(), worn.depth());
            body.changed++;
        } else if (change instanceof Change.CellPlaced placed) {
            JudgeBody body = bodies.get(placed.body());
            BlockCell cell = placed.cell();
            if (body != null) {
                tell(told, body.label, "got " + cell);
            }
            if (body == null || !body.put(cell.x(), cell.y(), cell.z(), table.number(placed.block(), Place.HULL))) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, placed.body() + " got a block at " + cell
                        + ", where the judge has no room for one");
            }
        } else if (change instanceof Change.Split split) {
            split(split, before);
            tell(told, nameOf(split.parent()), "split off " + split.cells().count() + " as "
                    + Optional.ofNullable(bodies.get(split.child())).map(child -> child.label).orElse("nothing"));
        } else if (change instanceof Change.Debris debris) {
            return debris(debris, told);
        } else if (change instanceof Change.Removed removed && bodies.containsKey(removed.body())) {
            takeOut(removed.body(), damageNow);
        }
        return 0;
    }

    /**
     * A body the caller took out takes her motion along, and that is no loss. One that has lost her last block is taken
     * out as well: what broke in this step was still her meeting.
     */
    private void takeOut(BodyId id, Map<Watch, Double> damageNow) {
        JudgeBody body = bodies.get(id);
        damage += worn(body);
        if (!body.fixed && body.count > 0) {
            motionNow -= bulk(id).energy(body.motion);
            momentumNow = momentumNow.minus(body.motion.velocity().scaled(body.kilograms()));
            takenOut += bulk(id).energy(body.motion);
        }
        for (Watch meeting : watches) {
            for (Watch watch : meeting.all()) {
                if (!watch.closed && about(watch.meeting, body.label)) {
                    double broken = damageNow.getOrDefault(watch, 0.0);
                    if (watch.touchedAt < 0 && broken > 0.0) {
                        touch(watch, watch.lastReach);
                    }
                    watch.damage += broken;
                    watch.damageClosing += watch.rate > 0.0 ? broken : 0.0;
                    meeting.allDamage += broken;
                    meeting.allClosing += watch.rate > 0.0 ? broken : 0.0;
                    watch.closed = true;
                }
            }
        }
        bodies.remove(id);
    }

    private static boolean about(Meeting meeting, String label) {
        return meeting.first().equals(label) || meeting.second().filter(label::equals).isPresent();
    }

    private static void tell(Map<String, List<String>> told, String body, String what) {
        told.computeIfAbsent(body, name -> new ArrayList<>()).add(what);
    }

    /**
     * Count intact joints crossing a piece's boundary before removing it from the judge's copy.
     * A disconnected piece costs nothing. The next piece cannot count these same joints again.
     */
    private void cut(BodyId id, JudgeBody parent, CellMask mask, List<BlockCell> leaving) {
        long work = 0;
        BlockFacing[] faces = BlockFacing.values();
        for (BlockCell cell : leaving) {
            int row = parent.row(cell.x(), cell.y(), cell.z());
            if (row == 0) {
                continue;
            }
            for (BlockFacing face : faces) {
                BlockCell next = face.neighbourOf(cell);
                if (!mask.contains(next)) {
                    int other = parent.row(next.x(), next.y(), next.z());
                    if (other != 0) {
                        work += Math.min(Math.round(table.row(row).tearWork()),
                                Math.round(table.row(other).tearWork()));
                    }
                }
            }
        }
        if (work > 0) {
            joints.merge(id, work * scene.config().snapWork(), Double::sum);
        }
    }

    private void split(Change.Split split, Map<BodyId, BodyMotion> before) {
        JudgeBody parent = bodies.get(split.parent());
        List<int[]> cells = new ArrayList<>();
        BlockCell first = null;
        var leaving = split.cells().cells();
        cut(split.parent(), parent, split.cells(), leaving);
        for (BlockCell cell : leaving) {
            int row = parent.row(cell.x(), cell.y(), cell.z());
            if (row == 0) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, split.parent() + " split off " + cell + ", which was not there");
                continue;
            }
            first = first == null ? cell : first;
            cells.add(new int[] {cell.x(), cell.y(), cell.z(), row});
        }
        if (cells.isEmpty()) {
            fault(Fault.Kind.CELLS_AND_WEIGHT, split.parent() + " split off nothing");
            return;
        }
        JudgeBody child = new JudgeBody(parent.label + "/" + first.x() + "." + first.y() + "." + first.z(), false,
                table, visitor -> cells.forEach(at -> visitor.visit(at[0], at[1], at[2], at[3])), parent.motion,
                parent);
        for (int[] at : cells) {
            BlockCell cell = new BlockCell(at[0], at[1], at[2]);
            Optional.ofNullable(parent.depths.get(cell)).ifPresent(depth -> child.depths.put(cell, depth));
            Optional.ofNullable(parent.wear.get(cell)).ifPresent(wear -> child.wear.put(cell, wear));
            parent.take(cell);
        }
        add(split.child(), child);
        before.put(split.child(), before.get(split.parent()));
        if (child.kilograms() >= PART * whole.getOrDefault(root(child.label), Double.POSITIVE_INFINITY)) {
            part(counted(parent.label), child.label);
        }
    }

    /** From now on a part is the ship as well, in every meeting of what it broke off. */
    private void part(String of, String part) {
        ships.add(part);
        for (Watch meeting : watches) {
            for (Watch watch : meeting.all()) {
                if (!watch.closed && about(watch.meeting, of)) {
                    boolean first = watch.meeting.first().equals(of);
                    meeting.parts.add(watch.of(new Meeting(first ? part : watch.meeting.first(),
                            first ? watch.meeting.second() : Optional.of(part), watch.meeting.along())));
                }
            }
        }
        if (grounded.contains(of)) {
            grounded.add(part);
        }
    }

    /** A loose piece costs no crush work to detach. Earlier damage to its blocks still counts. */
    private int debris(Change.Debris debris, Map<String, List<String>> told) {
        JudgeBody parent = bodies.get(debris.parent());
        int count = 0;
        var leaving = debris.cells().cells();
        if (parent != null) {
            cut(debris.parent(), parent, debris.cells(), leaving);
        }
        for (BlockCell cell : leaving) {
            double wear = parent == null ? 0.0 : parent.wear.getOrDefault(cell, 0.0);
            MaterialRow row = parent == null ? null : parent.take(cell);
            if (row == null) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, debris.parent() + " lost " + cell + " as debris, which was not"
                        + " there");
            } else {
                damage += wear * row.crushWork();
                count++;
            }
        }
        if (count > 0) {
            tell(told, parent.label, "lost " + debris.cells().cells() + " in one piece, " + debris.velocity());
            lost.merge(root(parent.label), count, Integer::sum);
        }
        return count;
    }

    /** The name of the ship a piece came from. */
    private static String root(String label) {
        int slash = label.indexOf('/');
        return slash < 0 ? label : label.substring(0, slash);
    }

    /** The ship that a body counts for: herself, or what a smaller piece broke off. */
    private String counted(String label) {
        String ship = label;
        while (!ships.contains(ship) && ship.indexOf('/') >= 0) {
            ship = ship.substring(0, ship.lastIndexOf('/'));
        }
        return ship;
    }

    private void damaged(String label, Optional<ContactId> contact, LossCause cause, MaterialRow row,
            double wear, Map<Watch, Double> damageNow) {
        // A tear costs only what prior crushing has not already paid. A caller adds no damage.
        double prior = wear * row.crushWork();
        if (cause == LossCause.TAKEN) {
            damage += prior;
            return;
        }
        double joules = cause == LossCause.TORN ? row.tearWork() : row.crushWork();
        damage += Math.max(prior, joules);
        String one = counted(label);
        Set<String> names = new HashSet<>(Set.of(one));
        contact.ifPresent(id -> {
            Optional.ofNullable(bodies.get(id.first())).ifPresent(body -> names.add(counted(body.label)));
            id.second().map(bodies::get).ifPresent(body -> names.add(counted(body.label)));
        });
        Watch found = null;
        for (Watch watch : (Iterable<Watch>) all()::iterator) {
            boolean first = names.contains(watch.meeting.first());
            boolean second = watch.meeting.second().map(names::contains)
                    .orElse(names.size() == 1 && contact.flatMap(ContactId::second).isEmpty());
            // Damage at a known third-party contact still counts globally. It cannot start another meeting.
            if (first && second || contact.isEmpty() && found == null && about(watch.meeting, one)) {
                found = watch;
            }
        }
        if (found != null) {
            damageNow.merge(found, joules, Double::sum);
        }
    }

    private void check(BodyView view, JudgeBody body) {
        if (view.cells() != body.count) {
            fault(Fault.Kind.CELLS_AND_WEIGHT, body.label + " says she has " + view.cells() + " cells, and "
                    + body.count + " are left");
        } else if (Math.abs(view.mass().kilograms() - body.kilograms()) > 1e-6 * body.kilograms()) {
            fault(Fault.Kind.CELLS_AND_WEIGHT, body.label + " says she weighs " + view.mass().kilograms()
                    + " kg, and her cells weigh " + body.kilograms());
        } else {
            WorldPoint said = view.motion().toRegion(view.mass().centre());
            WorldPoint found = view.motion().toRegion(bulk(view.id()).centre());
            if (said.distanceTo(found) > 1e-6) {
                fault(Fault.Kind.CELLS_AND_WEIGHT, body.label + " says her centre of mass is at "
                        + view.mass().centre() + ", and it is at " + bulk(view.id()).centre());
            }
        }
    }

    private JudgeBody.Bulk bulk(BodyId id) {
        return bodies.get(id).bulk();
    }

    private double motion() {
        double joules = 0.0;
        for (Map.Entry<BodyId, JudgeBody> entry : bodies.entrySet()) {
            if (!entry.getValue().fixed && entry.getValue().count > 0) {
                joules += bulk(entry.getKey()).energy(entry.getValue().motion);
            }
        }
        return joules;
    }

    private WorldVector momentum() {
        WorldVector sum = WorldVector.ZERO;
        for (JudgeBody body : bodies.values()) {
            if (!body.fixed) {
                sum = sum.plus(body.motion.velocity().scaled(body.kilograms()));
            }
        }
        return sum;
    }

    /**
     * Adds up energy and momentum over all bodies, with the judge's own weights. In slow motion a body that did not
     * take this step still shows what pushed it in its last one, and that was counted then. A body that lost her last
     * block in this step shows nothing any more: what her weight did until then is what her group has on top of the
     * others.
     */
    private void balance(StepResult result, Set<BodyId> moved) {
        double work = 0.0;
        WorldVector push = WorldVector.ZERO;
        for (BodyView view : result.view().bodies().values()) {
            for (OutsideTotal total : moved.contains(view.id()) ? view.outside() : List.<OutsideTotal>of()) {
                work += total.joules();
                push = push.plus(total.impulse());
                outsidePush += total.impulse().length();
                outsideGiven += Math.max(0.0, total.joules());
            }
        }
        for (ContactGroup group : result.groups()) {
            if (!result.view().bodies().keySet().containsAll(group.bodies())) {
                double joules = group.ledger().outsideWork();
                WorldVector impulse = group.ledger().outsideImpulse();
                for (BodyId id : group.bodies()) {
                    BodyView view = result.view().bodies().get(id);
                    for (OutsideTotal total : view == null ? List.<OutsideTotal>of() : view.outside()) {
                        joules -= total.joules();
                        impulse = impulse.minus(total.impulse());
                    }
                }
                work += joules;
                push = push.plus(impulse);
                outsidePush += impulse.length();
                outsideGiven += Math.max(0.0, joules);
            }
        }
        double spent = 0.0;
        WorldVector away = WorldVector.ZERO;
        for (ContactGroup group : result.groups()) {
            StepLedger ledger = group.ledger();
            spent += ledger.spentInAll();
            away = away.plus(ledger.momentumAway());
            unpaid += ledger.unpaidDamage();
            thrown += ledger.spent(EnergyLine.DEBRIS);
            double tear = ledger.spent(EnergyLine.TEARING);
            paidForBreaking += ledger.spent(EnergyLine.CRUSHING) + tear;
            if (!joints.isEmpty()) {
                double cut = 0;
                for (BodyId id : group.bodies()) {
                    Double required = joints.remove(id);
                    if (required != null) {
                        cut += required;
                    }
                }
                // A split has to be paid for within its own group on this step.
                // Crushing or a different group's bank of work cannot sever these joints.
                if (cut - tear > 8 * Math.ulp(cut)) {
                    fault(Fault.Kind.UNPAID_DAMAGE, String.format(Locale.ROOT,
                            "%.1f MJ of intact joints, only %.1f MJ of tearing in this group", cut / 1e6, tear / 1e6));
                }
                paidForCuts += Math.min(cut, tear);
            }
        }
        if (!joints.isEmpty()) {
            fault(Fault.Kind.UNPAID_DAMAGE, "no group accounted for the cut on " + joints.keySet());
        }
        double after = motion();
        WorldVector momentumAfter = momentum();
        energyLeft += motionNow + work - after - spent;
        momentumLeft = momentumLeft.plus(momentumNow).plus(push).minus(momentumAfter).minus(away);
        outsideWork += work;
        motionNow = after;
        momentumNow = momentumAfter;
        worstEnergy = Math.max(worstEnergy, Math.abs(energyLeft));
        worstMomentum = Math.max(worstMomentum, momentumLeft.length());
    }

    /** A placed cell can be exempt against one body and still collide with another in the same step. */
    private String marks(List<ContactGroup> groups) {
        Set<Exemption> next = null;
        List<String> exemptions = new ArrayList<>();
        for (ContactGroup group : groups) {
            for (MarkedOverlap mark : group.marked()) {
                if (next == null) {
                    next = new HashSet<>();
                }
                next.add(new Exemption(mark.body(), mark.cell(), mark.other()));
                String other = mark.other().map(labels::get).orElse("the ground");
                exemptions.add(labels.get(mark.body()) + " " + mark.cell() + " against " + other + " since "
                        + mark.since());
            }
        }
        if (next == null) {
            next = Set.of();
        }
        if (!marked.equals(next)) {
            looked.clear();
            marked = next;
        }
        mostMarked = Math.max(mostMarked, exemptions.size());
        if (exemptions.isEmpty()) {
            return "";
        }
        Collections.sort(exemptions);
        return exemptions.toString();
    }

    private void overlaps(Map<BodyId, BodyMotion> before) {
        List<BodyId> order = new ArrayList<>(bodies.keySet());
        for (int i = 0; i < order.size(); i++) {
            JudgeBody one = bodies.get(order.get(i));
            if (one.count == 0) {
                continue;
            }
            for (int j = i + 1; j < order.size(); j++) {
                JudgeBody other = bodies.get(order.get(j));
                if (other.count > 0 && (!one.fixed || !other.fixed)) {
                    pair(order.get(i), one, order.get(j), other, before);
                }
            }
            if (scene.groundTop() != Integer.MIN_VALUE && !one.fixed) {
                onGround(order.get(i), one, before.get(order.get(i)));
            }
        }
    }

    private void pair(BodyId a, JudgeBody one, BodyId b, JudgeBody other, Map<BodyId, BodyMotion> before) {
        BodyMotion oneBefore = before.get(a);
        BodyMotion otherBefore = before.get(b);
        double apart = middle(one, one.motion).distanceTo(middle(other, other.motion));
        double travel = travel(one, oneBefore) + travel(other, otherBefore);
        String key = one.label + " and " + other.label;
        if (apart > size(one) + size(other) + travel + 1.0 || same(key, one, oneBefore, other, otherBefore)) {
            return;
        }
        Overlap.Marked skip = (x, y) -> {
            BlockCell mine = one.count <= other.count ? x : y;
            BlockCell theirs = one.count <= other.count ? y : x;
            return !marked.isEmpty() && (marked.contains(new Exemption(a, mine, Optional.of(b)))
                    || marked.contains(new Exemption(b, theirs, Optional.of(a))));
        };
        judge(key, Overlap.bodies(one, one.motion, other, other.motion, OVERLAP, skip));
        int parts = (int) Math.min(12, Math.ceil(travel / 0.4));
        for (int part = 1; part < parts && !hopeless(); part++) {
            double share = part / (double) parts;
            onTheWay(key, Overlap.bodies(one, between(one, oneBefore, share), other,
                    between(other, otherBefore, share), OVERLAP_ON_THE_WAY, skip));
        }
    }

    private void onGround(BodyId id, JudgeBody body, BodyMotion before) {
        double travel = travel(body, before);
        String key = body.label + " and the ground";
        if (middle(body, body.motion).y() - size(body) - travel > ground.top() + 1.0) {
            grounded.remove(body.label);
            return;
        }
        if (same(key, body, before, body, before)) {
            return;
        }
        if (Overlap.touches(body, body.motion, ground)) {
            grounded.add(body.label);
            hitGround.add(body.label);
        } else {
            grounded.remove(body.label);
        }
        Overlap.Marked skip = (x, y) -> !marked.isEmpty()
                && marked.contains(new Exemption(id, x, Optional.empty()));
        judge(key, Overlap.ground(body, body.motion, ground, OVERLAP, skip));
        int parts = (int) Math.min(12, Math.ceil(travel / 0.4));
        for (int part = 1; part < parts && !hopeless(); part++) {
            Overlap.Found found = Overlap.ground(body, between(body, before, part / (double) parts), ground,
                    OVERLAP_ON_THE_WAY, skip);
            onTheWay(key, found);
            if (found.deepest > 0.0) {
                hitGround.add(body.label);
            }
        }
    }

    /** Whether nothing about two bodies changed since they were looked at last, so that the answer is the same. */
    private boolean same(String key, JudgeBody one, BodyMotion oneBefore, JudgeBody other, BodyMotion otherBefore) {
        long changes = one.changed * 31 + other.changed + ground.changed * 961L;
        boolean still = one.motion.pivot().equals(oneBefore.pivot()) && one.motion.rotation().equals(
                oneBefore.rotation()) && other.motion.pivot().equals(otherBefore.pivot())
                && other.motion.rotation().equals(otherBefore.rotation());
        Long seen = looked.put(key, changes);
        return still && seen != null && seen == changes;
    }

    private void judge(String key, Overlap.Found found) {
        worstOverlap = Math.max(worstOverlap, found.deepest);
        String text = String.format(Locale.ROOT, "%s: %d pairs of blocks, the worst %.2f of a block, %s", key,
                found.pairs, found.deepest, found.where);
        touched(key, found);
        if (found.deepest > SAME_PLACE) {
            fault(Fault.Kind.WENT_THROUGH, text);
        } else if (found.pairs > 0) {
            fault(Fault.Kind.OVERLAP, text);
        }
    }

    private void onTheWay(String key, Overlap.Found found) {
        touched(key, found);
        if (found.pairs > 0) {
            fault(Fault.Kind.WENT_THROUGH, String.format(Locale.ROOT, "%s: on the way between two steps %d pairs of"
                    + " blocks that are still there, the worst %.2f of a block, %s", key, found.pairs, found.deepest,
                    found.where));
        }
    }

    private void touched(String key, Overlap.Found found) {
        if (found.deepest > 0.0) {
            touching.add(key);
        }
    }

    private void watch(Watch watch, double damageNow, StepResult result) {
        if (watch.closed) {
            return;
        }
        double rate = rate(watch.meeting);
        double reach = reach(watch.meeting);
        boolean met = among(touching, watch.meeting);
        if (watch.touchedAt < 0) {
            // Where only these two can meet, a loss of speed is a touch as well, even if the engine does not say so.
            boolean slowed = watches.size() == 1 && rate < watch.rate - 1e-6 * Math.abs(watch.rate) - 1e-9;
            if (met || damageNow > 0.0 || slowed) {
                touch(watch, Double.isNaN(watch.gap) ? Math.max(watch.lastReach, reach) : watch.lastReach + watch.gap);
            } else {
                stake(watch);
            }
        }
        if (watch.touchedAt >= 0) {
            watch.damage += damageNow;
            if (watch.rate > 0.0) {
                watch.damageClosing += damageNow;
            }
            double previous = watch.share();
            separation(watch, rate);
            if (watch.share() > previous) {
                watch.peak = peak(watch, rate, result);
                if (watch.firstOver == null && watch.separation > SEPARATION * watch.hitBefore + 1e-9) {
                    watch.firstOver = watch.peak;
                }
            }
        }
        watch.rate = rate;
        watch.lastReach = reach;
    }

    /** Positive along this axis opens the gap. Preserve the names of the actual pieces at the peak. */
    private MeetingReport.Peak peak(Watch watch, double rate, StepResult result) {
        Meeting pair = watch.meeting;
        List<MeetingReport.Push> others = new ArrayList<>();
        String first = pair.first();
        String second = pair.second().orElse("the ground");
        double direct = pushes(others, result, first, second, pair.along().scaled(-1));
        if (pair.second().isPresent()) {
            direct += pushes(others, result, second, first, pair.along());
        }
        others.sort(Comparator.comparing(MeetingReport.Push::on).thenComparing(MeetingReport.Push::by));
        return new MeetingReport.Peak(step, pair, among(joined, pair), -watch.rate, -rate,
                Math.max(0, -rate - watch.separation), direct, watch.hitBefore, others);
    }

    private double pushes(List<MeetingReport.Push> into, StepResult result, String name, String partner,
            WorldVector axis) {
        BodyView view = result.view().bodies().get(ids.get(name));
        if (view == null) {
            return 0;
        }
        double direct = 0;
        for (ContactSpeedChange push : view.fromContacts()) {
            String by = push.other().map(id -> labels.getOrDefault(id, id.toString())).orElse("the ground");
            if (partner.equals(by)) {
                direct += axis.dot(push.velocity());
            } else {
                into.add(new MeetingReport.Push(by, name, axis.dot(push.velocity())));
            }
        }
        return direct;
    }

    private static boolean among(Set<String> pairs, Meeting meeting) {
        String first = meeting.first();
        return meeting.second().map(second -> pairs.contains(first + " and " + second)
                || pairs.contains(second + " and " + first)).orElse(pairs.contains(first + " and the ground"));
    }

    /** Two ships are as deep in each other as the part of either that came least far. */
    private static void deeper(Watch meeting) {
        meeting.all().stream().filter(watch -> watch.touchedAt >= 0 && !watch.closed)
                .mapToDouble(watch -> watch.lastReach - watch.reachAtTouch).min()
                .ifPresent(least -> meeting.depth = Math.max(meeting.depth, least));
    }

    private void touch(Watch watch, double reach) {
        watch.touchedAt = step;
        watch.closing = watch.rate;
        watch.hit = watch.rate;
        watch.hitBefore = watch.rate;
        watch.reachAtTouch = reach;
    }

    /**
     * Two bodies come apart whenever they move away from each other, touching or not. Two that hang together may turn
     * as one body, and then their middles come nearer and go away again though nothing comes apart. So while they push
     * or pull on each other, what that turning takes them apart is no coming apart. When they let go it is. A body has
     * come apart from the ground only when no block of hers touches it: as long as one does she rolls or falls over.
     * She is measured by the speed she last came down with.
     */
    private void separation(Watch watch, double rate) {
        if (watch.meeting.second().isPresent()) {
            WorldVector turning = turning(watch);
            watch.hangs = turning.length() > SEPARATION * watch.hitBefore;
            watch.centresApart = Math.max(watch.centresApart, -rate);
            watch.separation = Math.max(watch.separation, Math.min(0.0, turning.dot(watch.meeting.along())) - rate);
            return;
        }
        String first = watch.meeting.first();
        if (!watch.grounded && hitGround.contains(first) && watch.rate > 0.0) {
            watch.hit = watch.rate;
        }
        watch.grounded = grounded.contains(first);
        if (!watch.grounded && -rate * watch.hitBefore > watch.separation * watch.hit) {
            watch.separation = -rate;
            watch.centresApart = -rate;
            watch.hitBefore = watch.hit;
        }
    }

    /**
     * How the first of the two would move against the second if they turned as one body; nothing when they do not hang
     * together. They do while they push or pull on each other, and after that until their middles are nearer or
     * further away: two that coast as one are not pushed.
     */
    private WorldVector turning(Watch watch) {
        JudgeBody first = body(watch.meeting.first());
        JudgeBody second = body(watch.meeting.second().orElseThrow());
        if (first.fixed || second.fixed || first.count == 0 || second.count == 0) {
            return WorldVector.ZERO;
        }
        double before = watch.between;
        watch.between = first.middle().distanceTo(second.middle());
        return among(joined, watch.meeting) || among(hooked, watch.meeting)
                || watch.hangs && Math.abs(watch.between - before) < 1e-7
                ? AsOne.against(first, second) : WorldVector.ZERO;
    }

    /** Whether the engine says that anything happened to one of the two in this step. */
    private boolean signOfTouch(Meeting meeting, StepResult result) {
        if (!result.changes().isEmpty()) {
            return true;
        }
        BodyView first = result.view().bodies().get(ids.get(meeting.first()));
        BodyView second = meeting.second().map(ids::get).map(result.view().bodies()::get).orElse(null);
        return first != null && !first.fromContacts().isEmpty() || second != null && !second.fromContacts().isEmpty();
    }

    /** How far the two still fly along the line of flight in this step before their blocks touch. */
    private double gap(Meeting meeting) {
        double way = Math.max(0.0, rate(meeting) * STEP);
        int parts = (int) Math.ceil(way / 0.1);
        double free = 0.0;
        for (int part = 1; part <= parts; part++) {
            double met = part / (double) parts;
            if (meets(meeting, met)) {
                for (int half = 0; half < 12; half++) {
                    double middle = 0.5 * (free + met);
                    if (meets(meeting, middle)) {
                        met = middle;
                    } else {
                        free = middle;
                    }
                }
                return free * way;
            }
            free = met;
        }
        return way;
    }

    /** Whether blocks of the two are in each other after a share of the step, if nothing slows them. */
    private boolean meets(Meeting meeting, double share) {
        JudgeBody first = body(meeting.first());
        BodyMotion at = later(first, share);
        Overlap.Marked none = (one, other) -> false;
        return meeting.second().map(this::body).map(second -> Overlap.bodies(first, at, second, later(second, share),
                0.0, none)).orElseGet(() -> Overlap.ground(first, at, ground, 0.0, none)).deepest > 0.0;
    }

    private static BodyMotion later(JudgeBody body, double share) {
        BodyMotion motion = body.motion;
        return body.fixed ? motion : new BodyMotion(motion.pivot().plus(motion.velocity().scaled(STEP * share)),
                motion.rotation(), motion.velocity(), motion.spin());
    }

    /** How fast the two close along the line of flight. */
    private double rate(Meeting meeting) {
        return against(meeting).dot(meeting.along());
    }

    private WorldVector against(Meeting meeting) {
        WorldVector first = body(meeting.first()).motion.velocity();
        return meeting.second().map(second -> first.minus(body(second).motion.velocity())).orElse(first);
    }

    /** How far the two reach past each other along the line of flight, as they were at the start. */
    private double reach(Meeting meeting) {
        double front = body(meeting.first()).reach(meeting.along());
        return front + meeting.second().map(second -> body(second).reach(meeting.along().scaled(-1.0))).orElse(0.0);
    }

    private JudgeBody body(String name) {
        BodyId id = ids.get(name);
        if (id == null) {
            throw new IllegalArgumentException("the scene has no body called " + name);
        }
        JudgeBody body = bodies.get(id);
        if (body == null) {
            throw new IllegalStateException(name + " was taken out of the region while she was being judged");
        }
        return body;
    }

    /** What the two have to lose: the energy and momentum of their motion against each other. */
    private void stake(Watch watch) {
        double m = body(watch.meeting.first()).kilograms();
        double reduced = watch.meeting.second().map(second -> body(second)).filter(other -> !other.fixed)
                .map(other -> m * other.kilograms() / (m + other.kilograms())).orElse(m);
        double speed = against(watch.meeting).length();
        watch.stake = 0.5 * reduced * speed * speed;
        watch.push = reduced * speed;
    }

    private static WorldPoint middle(JudgeBody body, BodyMotion motion) {
        return motion.toRegion(new ModelPoint(body.x0 + body.nx / 2.0,
                body.y0 + body.ny / 2.0, body.z0 + body.nz / 2.0));
    }

    private static double size(JudgeBody body) {
        return 0.5 * Math.sqrt((double) body.nx * body.nx + (double) body.ny * body.ny + (double) body.nz * body.nz);
    }

    /** The most any part of a body can have moved in the step. */
    private static double travel(JudgeBody body, BodyMotion before) {
        Rotation a = before.rotation();
        Rotation b = body.motion.rotation();
        double same = Math.min(1.0, Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w()));
        return middle(body, before).distanceTo(middle(body, body.motion)) + 2.0 * Math.acos(same) * size(body);
    }

    /**
     * Where a body was in the middle of a step, as well as can be told from outside: its centre of mass went straight
     * and it turned evenly. The zero point of its cells did not go straight, and a wreck can be far away from its own.
     */
    private static BodyMotion between(JudgeBody body, BodyMotion from, double share) {
        BodyMotion to = body.motion;
        ModelPoint centre = body.bulk().centre();
        Rotation turn = Turn.between(from.rotation(), to.rotation(), share);
        WorldPoint start = from.toRegion(centre);
        WorldPoint at = start.plus(to.toRegion(centre).minus(start).scaled(share));
        WorldVector arm = new BodyMotion(WorldPoint.ORIGIN, turn, to.velocity(), to.spin()).toRegion(centre)
                .minus(WorldPoint.ORIGIN);
        return new BodyMotion(at.plus(arm.scaled(-1)), turn, to.velocity(), to.spin());
    }

    /** Notes a fault. Only the first of each kind is kept: the ones after it mostly follow from it. */
    private void fault(Fault.Kind kind, String text) {
        if (told.add(kind)) {
            faults.add(new Fault(kind, step, text));
        }
    }

    /** What happened, step by step, by the names of the bodies. */
    public Story story() {
        return new Story(story, new TreeMap<>(ownStories));
    }

    /** A meeting is as good as the worst part of either ship makes it. */
    private static MeetingReport report(Watch meeting) {
        Watch worst = meeting.all().stream().max(Comparator.comparingDouble(Watch::share)).orElseThrow();
        return new MeetingReport(meeting.meeting, meeting.touchedAt, meeting.closing, worst.hitBefore,
                worst.separation, meeting.all().stream().mapToDouble(watch -> watch.centresApart).max().orElseThrow(),
                meeting.depth, meeting.allDamage, meeting.allClosing, Optional.ofNullable(worst.peak),
                Optional.ofNullable(worst.firstOver));
    }

    private double worn(JudgeBody body) {
        double total = 0.0;
        for (Map.Entry<BlockCell, Double> entry : body.wear.entrySet()) {
            BlockCell cell = entry.getKey();
            total += entry.getValue() * table.row(body.row(cell.x(), cell.y(), cell.z())).crushWork();
        }
        return total;
    }

    /** Settles what can only be said at the end, and gives the report. */
    public CrashReport finish() {
        double worn = 0.0;
        for (JudgeBody body : bodies.values()) {
            worn += worn(body);
        }
        for (Map.Entry<BlockCell, Double> entry : ground.wear.entrySet()) {
            worn += entry.getValue() * table.row(ground.row(entry.getKey())).crushWork();
        }
        double all = damage + worn;
        // What thrown blocks took along did not slow anybody, and heat is no damage. The engine's own sum is not
        // trusted: no more can have been paid than the motion that is gone.
        double removed = motionAtStart + outsideWork - takenOut - motionNow;
        double slowed = removed - thrown;
        // The same joule cannot break a joint and pay a second time for cell damage.
        double paid = Math.max(0.0, Math.min(slowed, paidForBreaking) - paidForCuts);
        double unpaidShare = all <= 0.0 ? 0.0 : Math.max(unpaid, all - paid) / all;
        double stake = outsideGiven;
        double push = outsidePush;
        for (Watch watch : watches) {
            stake += watch.stake;
            push += watch.push;
        }
        double energyError = stake <= 0.0 ? 0.0 : worstEnergy / stake;
        double momentumError = push <= 0.0 ? 0.0 : worstMomentum / push;
        if (!told.contains(Fault.Kind.NOT_A_NUMBER)) {
            for (Watch watch : (Iterable<Watch>) all()::iterator) {
                if (watch.touchedAt >= 0 && watch.separation > SEPARATION * watch.hitBefore + 1e-9) {
                    fault(Fault.Kind.BOUNCED, String.format(Locale.ROOT, "%s met at %.2f m/s and came apart at %.2f",
                            watch.meeting, watch.hitBefore, watch.separation));
                }
                if (watch.damage > 0.0 && watch.damageClosing < 0.5 * watch.damage) {
                    fault(Fault.Kind.BROKE_TOO_LATE, String.format(Locale.ROOT, "%s: only %.0f%% of the damage came"
                            + " while they were closing", watch.meeting, 100.0 * watch.damageClosing / watch.damage));
                }
            }
            if (unpaidShare > UNPAID) {
                fault(Fault.Kind.UNPAID_DAMAGE, String.format(Locale.ROOT, "%.1f MJ of damage, and %.1f%% of it slowed"
                        + " nobody", all / 1e6, 100.0 * unpaidShare));
            }
            if (energyError > RESIDUAL) {
                fault(Fault.Kind.ENERGY, String.format(Locale.ROOT, "%.3f MJ does not add up, of %.3f MJ at stake",
                        worstEnergy / 1e6, stake / 1e6));
            }
            if (momentumError > RESIDUAL) {
                fault(Fault.Kind.MOMENTUM, String.format(Locale.ROOT, "%.0f N s does not add up, of %.0f at stake",
                        worstMomentum, push));
            }
        }
        List<MeetingReport> meetings = watches.stream().map(CrashJudge::report).toList();
        return new CrashReport(scene.title(), table.label(), step, meetings, lost, lostByStep, ground.broken(),
                Math.max(0.0, worstOverlap), mostMarked, stake, all, unpaidShare, stake <= 0.0 ? 0.0 : thrown / stake,
                thrown, removed, energyError, momentumError, faults);
    }

}

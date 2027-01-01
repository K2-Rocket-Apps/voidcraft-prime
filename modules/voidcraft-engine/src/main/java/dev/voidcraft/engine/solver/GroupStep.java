package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.FirstTouch;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.MarkedOverlap;
import dev.voidcraft.engine.contact.PatchKind;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One step of the bodies that touch each other. It works on forks of the bodies and on copies of everything that is
 * remembered, so it can be thrown away and done again.
 *
 * <p>The step is cut into parts so short that no block moves more than a quarter of a block into another in one part.
 * Each part finds the blocks that are in each other half way through it, works out what they push, moves the bodies,
 * and takes the work of the pushes off the blocks that gave. Blocks whose work is used up are gone at once. Then every
 * block that is too deep in another is pushed in by quarters, or goes when even that does not make room.
 */
final class GroupStep {

    /** Two blocks may be in each other by this much, dents counted, after each part. */
    static final double DEEP = 0.2;
    /** How far a surface may move through another in one part. */
    static final double TRAVEL = 0.25;
    /** The same when neither side may break. */
    private static final double HARD_TRAVEL = 0.125;
    /** The same when blocks may have to wait: after such a part none of them is in another by a quarter block. */
    private static final double CAREFUL_TRAVEL = 0.04;
    /** From this wear on a block that has to make room counts as crushed and not as torn off. */
    private static final double NEARLY = 0.9;
    private static final int MOST_PARTS = 4096;
    /** A push that is nearer to straight up or down than 45 degrees has more than this share along that way. */
    static final double STEEP = Math.sqrt(0.5);
    /** After so many looks at a pile in which two bodies were put back, all of them are. */
    private static final int PUT_BACK = 4;
    /** So often the pushes are solved at most, until no shield face takes more than it has. */
    private static final int MOST_ROUNDS = 16;

    /** A rejected landing part. Replay the pressure against the accepted pose before changing any cell. */
    record LandingStop(int part, long body, BodyMotion accepted) {
    }

    private int partNumber;
    private List<LandingStop> landings = List.of();
    private List<LandingStop> rejected;
    private Set<Mover> stopped = Set.of();
    private int restored;

    List<LandingStop> rejectedLandings() {
        return rejected != null && rejected.size() > landings.size() ? rejected : null;
    }

    boolean retryLandings(List<LandingStop> retry) {
        landings = retry;
        return run() && restored == landings.size();
    }

    private void reject(Mover mover) {
        // A replay can change the poses and timing of later parts. Collect only the first
        // affected part and let the replay discover any later stops from the corrected poses.
        if (rejected == null) {
            rejected = new ArrayList<>(landings);
        } else if (rejected.get(rejected.size() - 1).part() != partNumber) {
            return;
        }
        long id = mover.number();
        for (LandingStop stop : rejected) {
            if (stop.part() == partNumber && stop.body() == id) {
                return;
            }
        }
        rejected.add(new LandingStop(partNumber, id, mover.body.motion()));
    }

    private final long step;
    private final Set<BodyId> restless;
    private final RegionConfig config;
    private final Materials materials;
    private final Giving giving;
    private final ContactBook book;
    final Marks marks;
    final Notes notes;
    /** The bodies in the order of their state, the ground last if it is near any of them. */
    private final List<Mover> movers;
    private final GroundCells ground;
    final List<Touching> pairs = new ArrayList<>();
    final List<MarkedOverlap> marked = new ArrayList<>();
    private final List<Ties.Tie> ties = new ArrayList<>();
    private StepLedger ledger;
    private List<Change> changes;
    /** The pieces that broke off and are bodies now. */
    private Breakup breakup;
    /** Whether a shield held anybody in this step. */
    private boolean shielded;
    /** Whether all of it went to rest at the end of the step. */
    boolean rests;
    /** How much of a step there is to do, and how much of it is left. It ends early when a block has to wait. */
    final double asked;
    private double left;
    /** Whether the bodies move in such small parts that any block may wait for the next step. */
    private final boolean careful;
    /** Whether a block that has to make room may wait now, and whether one does. */
    private boolean patient;
    private boolean full;
    /** Whether more blocks had to go in one part than one step may take off. */
    private boolean tooMany;
    private record Plate(Mover owner, BlockCell cell) {
    }

    /** Only hull cells pressed by several contacts in this part need a breakdown of their work. */
    private final Map<Plate, Map<Touching, Double>> shared = new HashMap<>();

    /** Contacts that were worked on. */
    private long contacts;
    /** Hull blocks that look different now. Ground writes are counted after reconciliation. */
    private int blocks;
    /** How often anything was changed. */
    private int deeds;

    /**
     * @param asked   how much of a whole step there is to do
     * @param careful whether to go in small parts, so that a block may wait for the next step anywhere in it
     */
    GroupStep(RegionSolver.Input input, double asked, boolean careful, RegionConfig config, Giving giving,
            ContactBook book, Marks marks, List<Mover> movers, GroundCells ground) {
        this.step = input.step();
        this.asked = asked;
        this.left = asked;
        this.careful = careful;
        this.patient = careful;
        this.restless = input.restless();
        this.config = config;
        this.materials = giving.materials;
        this.giving = giving;
        this.book = book;
        this.marks = marks;
        this.notes = new Notes(materials);
        this.movers = new ArrayList<>(movers);
        this.ground = ground;
        if (ground != null) {
            this.movers.add(new Mover(ground, movers.size()));
        }
        for (int a = 0; a < this.movers.size(); a++) {
            for (int b = a + 1; b < this.movers.size(); b++) {
                Mover one = this.movers.get(a);
                Mover other = this.movers.get(b);
                if (!one.still || !other.still) {
                    LiveContact contact = book.get(one, other);
                    pairs.add(new Touching(one, other, contact == null ? null : contact.copy()));
                }
            }
        }
        tie(input.joints());
    }

    /** Keeps the joints between two bodies of this group. */
    private void tie(List<Joint> joints) {
        for (Joint joint : joints) {
            Mover first = named(joint.first().body());
            Mover second = named(joint.second().body());
            if (first != null && second != null && !(first.still && second.still)) {
                ties.add(new Ties.Tie(joint, first, second));
            }
        }
    }

    private Mover named(BodyId id) {
        return movers.stream().filter(mover -> mover.body != null && mover.body.id().equals(id)).findFirst()
                .orElse(null);
    }

    /** The bodies of the group, without the ground. */
    List<Mover> bodies() {
        return movers.stream().filter(mover -> mover.body != null).toList();
    }

    Mover mover(int rank) {
        return movers.stream().filter(mover -> mover.body != null && mover.rank == rank).findFirst().orElseThrow();
    }

    long step() {
        return step;
    }

    boolean sawUnknownGround() {
        return ground != null && ground.sawUnknown();
    }

    /** What the group did to the ground in this step. */
    Map<BlockCell, GroundCells.Damage> groundChanges() {
        return ground == null ? Map.of() : ground.changed();
    }

    /** How much of a whole step was done. */
    double went() {
        return asked - left;
    }

    /** Contacts, and cells that came off or changed. */
    long work() {
        if (changes == null) {
            // An overfull attempt stopped before producing a change set. Its contacts were still solved.
            return contacts;
        }
        // Debris has one event per piece. Wreck events are emitted later, after they have body ids.
        long work = contacts + changes.size() - breakup.debris.size() + breakup.lost;
        for (Breakup.Piece piece : breakup.pieces) {
            work += piece.cells.count();
        }
        return work;
    }

    int hullBlocks() {
        return blocks;
    }

    /**
     * Does the step, or as much of it as one step may take blocks off. Returns false when that cannot be done like
     * this: then it has to be done again from the start, carefully.
     */
    boolean run() {
        double motionBefore = 0.0;
        WorldVector momentumBefore = WorldVector.ZERO;
        for (Mover mover : movers) {
            if (!mover.still) {
                motionBefore += mover.body.energy();
                momentumBefore = momentumBefore.plus(mover.body.momentum());
            }
        }
        mark();
        pairs.forEach(Hooks::check);
        makeWay();
        boolean first = true;
        double lasted = 0.0;
        for (int parts = 0; left > 0.0 && !full && parts < MOST_PARTS; parts++) {
            if (parts > 0) {
                strain(lasted);
            }
            double share = Math.min(left, share(left, first));
            // The last part takes all that is left, so that the parts always add up to the whole step.
            share = left - share < 1e-9 ? left : share;
            lasted = share * RegionConfig.STEP;
            part(lasted, first);
            left -= share;
            first = false;
            drop();
            if (careful) {
                look();
                settle();
                drop();
            }
            if (tooMany) {
                return false;
            }
        }
        look();
        settle();
        drop();
        if (tooMany) {
            return false;
        }
        strain(lasted);
        shieldsUp();
        feetOut();
        endMarks();
        changes = changes();
        breakUp();
        rest();
        report(motionBefore, momentumBefore);
        return true;
    }

    /** Looks what the pushes of a while did to the planes across the hulls that a hit may snap. */
    private void strain(double time) {
        for (Mover mover : movers) {
            if (!mover.still && !mover.gone && !(mover.strains.isEmpty() && mover.body.overloads().isEmpty())) {
                Touching pays = pays(mover);
                double hit = pays == null ? 0.0 : pays.contact.hit;
                // Most knocks can not pay for the weakest plane. Then nobody has to look at the others.
                mover.body.overloads(hit > materials.leastTear
                        && hit >= config.snapWork() * mover.body.weakestPlane()
                        ? new Snapping(mover.body, config.snapWork()).pass(mover.strains, time, hit) : List.of());
            }
            mover.strains.clear();
        }
    }

    /** Among impacts that loaded the hull this step, use the largest remaining hit.
     * An old contact can still be remembered while a slack line keeps both ships in the group.
     */
    private Touching pays(Mover mover) {
        Touching pays = null;
        for (Touching pair : pairs) {
            if (pair.strained && (pair.one == mover || pair.other == mover) && pair.snaps(mover)
                    && (pays == null || pair.contact.hit > pays.contact.hit)) {
                pays = pair;
            }
        }
        return pays;
    }

    /** What two have against each other now is the most that is left of their hit. */
    private void hits() {
        for (Touching pair : pairs) {
            if (pair.contact != null && pair.contact.hit > 0.0) {
                pair.contact.hit = Math.min(pair.contact.hit, Mover.left(pair.one, pair.other));
            }
        }
    }

    /**
     * Snaps a hull across the plane that has most beyond what it takes, when there is one. The hit pays for the joints
     * of it: that comes off all of the motion the two have against each other. Nobody is pushed by the rest: every
     * block goes on at the speed it has then.
     */
    private void snap(Mover mover) {
        Touching pays = mover.still || mover.gone || mover.body.overloads().isEmpty() ? null : pays(mover);
        Snapping.Cut cut = pays == null ? null
                : new Snapping(mover.body, config.snapWork()).weakest(pays.contact.hit);
        if (cut == null) {
            return;
        }
        Mover.Blow blow = Mover.brake(pays.one, pays.other, cut.joules());
        if (pays.one.still) {
            notes.away = notes.away.plus(blow.push());
        } else if (pays.other.still) {
            notes.away = notes.away.minus(blow.push());
        }
        notes.snapped(blow.joules());
        breakup.snap(mover, cut, pays.against(mover).id());
        hits();
    }

    /** How many more blocks this step may take off. */
    private int room() {
        return config.cellsPerGroupStep() - notes.lost.size();
    }

    /** A block that had to wait, and the pair it was broken in. */
    private record Next(Touching pair, LiveContact.Waiting block) {

        Mover owner() {
            return block.first() ? pair.first() : pair.second();
        }
    }

    /**
     * Goes on where the last step stopped: the blocks that had to wait come off, the first in cell order first, and
     * room is made where there was none. Nothing moves meanwhile.
     */
    private void makeWay() {
        List<Next> next = new ArrayList<>();
        boolean crowded = false;
        for (Touching pair : pairs) {
            if (pair.contact != null) {
                pair.contact.waiting.forEach(block -> next.add(new Next(pair, block)));
                pair.contact.waiting.clear();
                crowded |= pair.contact.crowded;
                pair.contact.crowded = false;
            }
        }
        if (next.isEmpty() && !crowded) {
            return;
        }
        next.sort(Comparator.comparing((Next one) -> one.block().cell(), BY_CELL)
                .thenComparingInt(one -> one.owner().rank)
                .thenComparing(one -> !one.block().reports()));
        // Assemble every contribution before removing the cell. A second reference to the
        // same cell then finds it gone, or waits on its own contact again if the budget ran out.
        for (Next one : next) {
            if (one.block().work() > 0) {
                var plate = new Plate(one.owner(), one.block().cell());
                shared.computeIfAbsent(plate, absent -> new LinkedHashMap<>()).put(one.pair(), one.block().work());
            }
        }
        for (Next one : next) {
            Mover owner = one.owner();
            LiveContact.Waiting block = one.block();
            BlockCell cell = block.cell();
            if (!there(owner, cell.x(), cell.y(), cell.z())) {
                continue;
            }
            if (room() > 0) {
                lose(one.pair(), owner, cell.x(), cell.y(), cell.z(), block.cause(), one.pair().against(owner),
                        block.row());
            } else {
                one.pair().contact.waiting.add(block);
                full = true;
            }
        }
        patient = true;
        look();
        settle();
        patient = careful;
        drop();
    }

    /** Takes a block off whose work is used up, or lets it wait when this step has taken off as many as it may. */
    private void takeOff(Touching pair, Mover owner, int x, int y, int z, LossCause cause, Mover breaker,
            int breakerRow, int depth) {
        if (room() > 0) {
            lose(pair, owner, x, y, z, cause, breaker, breakerRow);
            return;
        }
        double wear = 1.0 - 1e-6;
        carry(pair, owner, x, y, z, wear - owner.cells.wearAt(x, y, z), breaker);
        damage(pair, owner, x, y, z, wear, depth);
        var cell = new BlockCell(x, y, z);
        var work = shared.isEmpty() ? null : shared.remove(new Plate(owner, cell));
        if (work != null && work.containsKey(pair)) {
            work.forEach((contact, joules) -> contact.contact.waiting.add(new LiveContact.Waiting(
                    owner == contact.first(), cell, cause, breakerRow, joules, contact == pair)));
        } else {
            pair.contact.waiting.add(new LiveContact.Waiting(owner == pair.first(), cell, cause, breakerRow));
        }
        full = true;
    }

    /** A shield face that ran out comes back when no ship is in the box any more. */
    private void shieldsUp() {
        for (Mover mover : movers) {
            for (Shield shield : mover.shields) {
                if (shield.down != 0 && pairs.stream().noneMatch(pair -> (pair.one == mover || pair.other == mover)
                        && !(pair.contact == null ? giving.rule(pair.first(), pair.second())
                        : pair.contact.answer.rule()).noShieldContact() && ship(pair.against(mover))
                        && Faces.inside(mover, shield, pair.against(mover)))) {
                    shield.down = 0;
                }
            }
        }
    }

    private static boolean ship(Mover mover) {
        return mover.body != null && !mover.gone && mover.body.kind() == BodyKind.HULL;
    }

    /** The feet follow what goes away from them. Nobody is pushed by that. */
    private void feetOut() {
        for (Mover mover : movers) {
            if (!mover.still && !mover.gone && !mover.body.feet().isEmpty()) {
                Map<BlockCell, Double> against = new HashMap<>();
                for (Touching pair : pairs) {
                    if (pair.one == mover || pair.other == mover) {
                        against(pair, pair.one == mover, against);
                    }
                }
                mover.body.feetOut(went() * RegionConfig.STEP, cell -> against.getOrDefault(cell, 0.0))
                        .forEach(cell -> looksDifferent(mover, cell));
            }
        }
    }

    /** How far the other body is in the cell of each foot, as if the foot was all the way out. */
    private static void against(Touching pair, boolean one, Map<BlockCell, Double> against) {
        Mover mover = one ? pair.one : pair.other;
        for (int at = 0; at < pair.count; at++) {
            int[] c = pair.cells;
            int i = 6 * at;
            int own = one ? i : i + 3;
            if (mover.body.foot(c[own], c[own + 1], c[own + 2]) != null
                    && there(pair.one, c[i], c[i + 1], c[i + 2]) && there(pair.other, c[i + 3], c[i + 4], c[i + 5])) {
                double deep = deep(pair, at, one ? 0 : depth(pair.one, c[i], c[i + 1], c[i + 2]),
                        one ? depth(pair.other, c[i + 3], c[i + 4], c[i + 5]) : 0);
                against.merge(new BlockCell(c[own], c[own + 1], c[own + 2]), deep, Math::max);
            }
        }
    }

    private void looksDifferent(Mover owner, BlockCell cell) {
        notes.damaged.computeIfAbsent(owner, missing -> new LinkedHashMap<>()).put(cell, null);
    }

    /** Takes the pieces that hang on nothing any more out of their bodies, and counts the wrecks of this crash. */
    private void breakUp() {
        int made = 0;
        for (Touching pair : pairs) {
            made = pair.contact == null ? made : Math.max(made, pair.contact.wrecks);
        }
        breakup = new Breakup(step, config, movers, made);
        // Detached pieces carry their own motion away. Only what the remaining
        // bodies can still lose to each other is available to tear a joint.
        hits();
        movers.forEach(this::snap);
        changes.addAll(breakup.debris);
        for (Breakup.Loose crumb : breakup.crumbs) {
            crumb.cells().forEach(cell -> Hooks.lost(pairs, crumb.parent(), cell));
            Set<BlockCell> cells = new HashSet<>(crumb.cells());
            for (Touching pair : pairs) {
                if (pair.contact != null) {
                    pair.contact.waiting.removeIf(block -> cells.contains(block.cell())
                            && (block.first() ? pair.first() : pair.second()) == crumb.parent());
                }
            }
        }
        blocks += breakup.lost;
        notes.spend(EnergyLine.DEBRIS, breakup.joules);
        notes.away = notes.away.plus(breakup.momentum);
        boolean calm = notes.lost.isEmpty() && breakup.pieces.isEmpty();
        for (Touching pair : pairs) {
            if (pair.contact != null) {
                pair.contact.crash(made + breakup.pieces.size(), calm);
            }
        }
    }

    /**
     * Puts the whole group to rest when it lies on something and none of it has moved for a while. One that lies on
     * another cannot sleep while that one is awake. What little motion is left becomes heat.
     */
    private void rest() {
        boolean borne = ties.stream().anyMatch(tie -> tie.there() && (tie.first().still || tie.second().still))
                || pairs.stream().anyMatch(pair -> pair.contact != null && (pair.one.still || pair.other.still));
        // A shield may go off at any moment, so nobody goes to sleep against one.
        rests = breakup.pieces.isEmpty() && left == 0.0 && !shielded;
        for (Mover mover : movers) {
            if (!mover.still && !mover.gone) {
                rests &= Rest.calm(mover, !restless.contains(mover.body.id()))
                        && (borne || mover.outside.supports());
            }
        }
        for (Mover mover : movers) {
            if (rests && !mover.still && !mover.gone) {
                notes.spend(EnergyLine.HEAT, mover.body.energy());
                notes.away = notes.away.plus(mover.body.momentum());
                mover.body.rest();
            }
        }
    }

    /** The pieces that broke off and are bodies now. */
    List<Breakup.Piece> pieces() {
        return breakup.pieces;
    }

    /** Whether there is nothing to tell of this group: a body that only lost blocks to the caller. */
    boolean idle() {
        List<Mover> bodies = bodies();
        return bodies.size() == 1 && !bodies.get(0).gone && breakup.pieces.isEmpty() && breakup.debris.isEmpty()
                && ties.isEmpty() && marked.isEmpty() && pairs.stream().allMatch(pair -> pair.contact == null);
    }

    /** What the step changed in the cells of the bodies and of the ground, and the debris. */
    List<Change> told() {
        return changes;
    }

    /**
     * Whether its bodies only hang on each other in space and move as one now. When they turn, every step takes a
     * little speed from them at their hooks, and that wears blocks. It does not take them apart.
     */
    boolean hangs() {
        return breakup.pieces.isEmpty() && changes.stream().allMatch(change -> change instanceof Change.CellDamaged)
                && movers.stream().noneMatch(mover -> mover.still || mover.gone)
                && Coasts.together(movers.stream().map(mover -> mover.body).toList(), false).isPresent();
    }

    /** Finds the blocks that are in each other where the bodies are now. */
    private void look() {
        for (Mover mover : movers) {
            if (mover.body != null && !mover.gone) {
                mover.look(mover.body.motion());
            }
        }
        for (Touching pair : pairs) {
            if (!pair.one.gone && !pair.other.gone) {
                pair.look(marks, 0.0);
            }
        }
    }

    private void report(double motionBefore, WorldVector momentumBefore) {
        double motion = 0.0;
        double work = 0.0;
        WorldVector momentum = WorldVector.ZERO;
        WorldVector impulse = WorldVector.ZERO;
        for (Mover mover : movers) {
            if (!mover.still) {
                work += mover.outsideSum.joules();
                impulse = impulse.plus(mover.outsideSum.impulse());
                if (!mover.gone) {
                    motion += mover.body.energy();
                    momentum = momentum.plus(mover.body.momentum());
                }
            }
        }
        for (Breakup.Piece piece : breakup.pieces) {
            motion += piece.body.energy();
            momentum = momentum.plus(piece.body.momentum());
        }
        ledger = new StepLedger(motionBefore, motion, work, notes.spent(), notes.unpaid, momentumBefore, momentum,
                impulse, notes.away);
    }

    ContactGroup group(GroundWork work, int patches) {
        List<ContactPatch> list = new ArrayList<>();
        PatchSum rest = notes.patches(step, patches, list);
        List<BodyId> ids = bodies().stream().map(mover -> mover.body.id()).sorted().toList();
        List<MarkedOverlap> overlaps = new ArrayList<>(marked);
        for (Breakup.Piece piece : breakup.pieces) {
            overlaps.replaceAll(overlap -> overlap.body().equals(piece.parent.body.id()) && piece.has(overlap.cell())
                    ? new MarkedOverlap(piece.body.id(), overlap.cell(), overlap.other(), overlap.since()) : overlap);
        }
        overlaps.sort(Marks.IN_ORDER);
        return new ContactGroup(ids, ledger, list, rest, notes.touches, overlaps, work);
    }

    /** Bodies that lost their last block take no further part. */
    private void drop() {
        pairs.removeIf(pair -> pair.one.gone || pair.other.gone);
    }

    /** How big a share of the whole step the next part may be. */
    private double share(double left, boolean first) {
        double seconds = left * RegionConfig.STEP;
        double least = left;
        for (Touching pair : pairs) {
            // Once both sides are crushing, a straight stroke is integrated along the normal.
            // New contacts and a rigid backing need the full bound even on the first face.
            boolean biting = pair.other.body != null && pair.contact != null
                    && pair.contact.answer.rule().first() == BreakRule.BREAKS
                    && pair.contact.answer.rule().second() == BreakRule.BREAKS
                    && (pair.hull || pair.contact.quiet == 0 && pair.contact.hooked());
            boolean bare = pair.one.shields.isEmpty() && pair.other.shields.isEmpty();
            Reach.Sweep sweep = Reach.sweep(pair.one, pair.other, seconds, first, true, biting && bare);
            if (sweep.total() > 0.0) {
                double most = careful ? CAREFUL_TRAVEL : hard(pair) ? HARD_TRAVEL : TRAVEL;
                double parts = sweep.total() / most;
                if (pair.other.body != null) {
                    Reach.Sweep hull = bare ? sweep : Reach.sweep(pair.one, pair.other, seconds, first, false, biting);
                    parts = Math.max(parts, hull.across() / Patches.SCRATCH);
                }
                // Two that close at 60 m/s go just four times as far in a step: rounding must not say how many parts.
                least = Math.min(least, left / Math.max(1.0, Math.ceil(parts - 1e-9)));
            }
        }
        return least;
    }

    /** Whether neither of the two may break; before the first touch nobody knows yet. */
    private boolean hard(Touching pair) {
        return Giving.hard(pair.contact != null ? pair.contact.answer.rule()
                : giving.rule(pair.first(), pair.second()), pair.other.ground != null);
    }

    private void part(double dt, boolean first) {
        Mover[] all = movers.stream().filter(mover -> !mover.gone).toArray(Mover[]::new);
        for (int index = 0; index < all.length; index++) {
            Mover mover = all[index];
            mover.index = index;
            if (!mover.still) {
                EngineBody body = mover.body;
                mover.free = new FreeMotion(body.motion(), body.mass(), dt, mover.outside, first);
                Mover.put(mover.before, mover.free.startVelocity(), mover.free.startSpin());
                mover.look(new FreeMotion(body.motion(), body.mass(), 0.5 * dt, mover.outside, first).finish());
            }
        }
        for (Touching pair : pairs) {
            // Blocks that meet in the second half of the part are not in each other yet half way through it.
            pair.look(marks, 0.5 * Math.min(TRAVEL, Reach.travel(pair.one, pair.other, dt, first)));
        }
        PushSolve solve = new PushSolve(all);
        Patches patches = new Patches(giving, solve);
        if (find(patches, dt)) {
            patches.clear();
            find(patches, dt);
        }
        Hooks hooks = new Hooks(giving);
        Faces faces = new Faces();
        for (Touching pair : pairs) {
            hooks.add(pair, solve, dt);
        }
        for (Touching pair : pairs) {
            find(faces, pair, patches, solve);
        }
        Ties held = new Ties();
        held.add(ties, solve, dt);
        if (solve.count > 0) {
            patches.limit();
            hooks.share(patches, dt);
            solve(all, solve, patches, hooks, faces, dt);
        }
        for (Mover mover : all) {
            if (!mover.still) {
                Mover.put(mover.after, mover.free.finish().velocity(), mover.free.finish().spin());
            }
        }
        shared.clear();
        partNumber++;
        stopped = Set.of();
        work(solve, patches, hooks, faces, held, dt);
        for (Mover mover : all) {
            if (!mover.still && !stopped.contains(mover)) {
                move(mover);
            }
        }
        hooks.hook();
        // Count every submitted contact, including a taut tow or both sides of a seated clamp.
        contacts += solve.count;
        List<Patches.Giver> givers = patches.order;
        if (givers.stream().filter(giver -> giver.worked > 0.0).count() > room()) {
            // Maybe not all of them can go in this step. The last ones in cell order wait.
            givers = new ArrayList<>(givers);
            givers.sort(Comparator.comparing((Patches.Giver giver) -> new BlockCell(giver.x, giver.y, giver.z), BY_CELL)
                    .thenComparingInt(giver -> giver.owner.rank));
        }
        for (Patches.Giver giver : givers) {
            if (giver.in > 0.0) {
                BlockCell cell = new BlockCell(giver.x, giver.y, giver.z);
                if (giver.owner.body.footIn(cell, giver.foot.in() + giver.in)) {
                    looksDifferent(giver.owner, cell);
                }
            }
            if (!giver.holds && giver.worked > 0.0) {
                wear(giver);
            }
        }
        for (Hooks.Pull pull : hooks.pulls) {
            if (pull.joules > 0.0) {
                tear(pull);
            }
        }
        if (!stopped.isEmpty()) {
            look();
        }
        settle();
    }

    /** Finds the patches of every pair. Returns true when a contact began in which somebody holds. */
    private boolean find(Patches patches, double dt) {
        boolean again = false;
        for (Touching pair : pairs) {
            int from = patches.list.size();
            patches.add(pair, dt);
            if (patches.list.size() > from) {
                pair.hull = true;
                pair.touched = true;
                if (pair.contact == null) {
                    begin(pair, patches.begin(pair, patches.list.subList(from, patches.list.size())));
                    again |= Giving.anyHolds(pair.contact.answer.rule());
                }
            }
        }
        return again;
    }

    /** Finds the shield faces that one of two bodies crosses. A touch may begin with them. */
    private void find(Faces faces, Touching pair, Patches patches, PushSolve solve) {
        if (pair.one.shields.isEmpty() && pair.other.shields.isEmpty()) {
            return;
        }
        int from = faces.list.size();
        faces.add(pair, solve, (pair.contact != null ? pair.contact.answer.rule()
                : giving.rule(pair.first(), pair.second())).noShieldContact());
        if (faces.list.size() > from) {
            pair.touched = true;
            if (pair.contact == null) {
                begin(pair, patches.begin(pair, faces.list.subList(from, faces.list.size()).stream()
                        .map(face -> face.patch).toList()));
            }
        }
    }

    private void begin(Touching pair, Patches.Begin begin) {
        pair.contact = new LiveContact(book.next(pair.one, pair.other), begin.answer());
        pair.contact.hit = begin.closingEnergy();
        notes.touches.add(new FirstTouch(pair.id(), step, begin.closingSpeed(), begin.closingEnergy()));
    }

    /** Solves the pushes, then again with what the blocks hold sideways, which depends on how hard they push. */
    private void solve(Mover[] all, PushSolve solve, Patches patches, Hooks hooks, Faces faces, double dt) {
        double[] kilograms = new double[all.length];
        double[][] light = new double[all.length][];
        double[][] heavy = new double[all.length][];
        for (Mover mover : all) {
            if (!mover.still) {
                kilograms[mover.index] = mover.body.mass().kilograms();
                heavy[mover.index] = Vec.inertia(mover.r, mover.body.mass());
                light[mover.index] = Vec.inverse(heavy[mover.index]);
                System.arraycopy(mover.before, 0, mover.after, 0, 6);
            }
        }
        boolean again = true;
        for (int round = 0; round < 3 || again && round < MOST_ROUNDS; round++) {
            for (Mover mover : all) {
                if (!mover.still) {
                    int at = mover.index;
                    double[] free = mover.drift;
                    WorldVector turning = mover.free.freeMomentum();
                    Mover.put(free, mover.free.freeVelocity(), WorldVector.ZERO);
                    for (int row = 0; row < 3; row++) {
                        free[3 + row] = light[at][3 * row] * turning.x() + light[at][3 * row + 1] * turning.y()
                                + light[at][3 * row + 2] * turning.z();
                    }
                    solve.body(at, kilograms[at], heavy[at], free, drag(mover, mover.free.straightDrag()),
                            drag(mover, mover.free.turningDrag()), mover.after);
                }
            }
            if (round > 0) {
                for (Patches.Patch patch : patches.list) {
                    solve.mostSlide[patch.number] = hold(patch, solve.push[patch.number], dt);
                }
                hooks.hold(solve);
            }
            solve.solve(all, kilograms, light);
            again = faces.limit(solve);
            again |= hooks.limit(solve);
            again |= push(all, solve, light, patches, null, dt);
            for (Mover mover : all) {
                if (!mover.still) {
                    mover.free.weaken();
                }
            }
        }
        push(all, solve, light, patches, hooks, dt);
    }

    private static double[] drag(Mover mover, ModelVector drag) {
        return Vec.turned(mover.r, new double[] {drag.x(), 0, 0, 0, drag.y(), 0, 0, 0, drag.z()});
    }

    /** The most two blocks hold each other back sideways: their grip, and never more than the softer one can bear. */
    private double hold(Patches.Patch patch, double push, double dt) {
        double grip = 0.5 * (materials.grip[patch.giver.row] + materials.grip[patch.holderRow]) * push;
        double shear = patch.giver.strength.shear();
        if (patch.owner.body != null && patch.holder.body != null
                && !giving.holds(patch.pair, patch.holder, patch.holderX, patch.holderY, patch.holderZ)) {
            shear = Math.min(shear, materials.shear[patch.holderRow]);
        }
        return patch.giver.holds ? grip : Math.min(grip, shear * patch.area * dt);
    }

    /** One total per directed pair in the order its first patch reached the solver. */
    private record Exchange(int mover, int other, double[] sum) {
    }

    private static final class Exchanges {
        final List<Exchange> order = new ArrayList<>();
        private final double[][][] sums;

        Exchanges(int count) {
            sums = new double[count][][];
        }

        double[] get(int from, int to) {
            if (sums[from] == null) {
                sums[from] = new double[sums.length][];
            }
            return sums[from][to];
        }

        double[] total(int from, int to) {
            double[] sum = get(from, to);
            if (sum == null) {
                sum = new double[6];
                sums[from][to] = sum;
                order.add(new Exchange(from, to, sum));
            }
            return sum;
        }
    }

    /** Hands the pushes to the bodies. With the patches they are the last word on this part, and are written down. */
    private boolean push(Mover[] all, PushSolve solve, double[][] light, Patches patches, Hooks hooks,
            double dt) {
        boolean note = hooks != null;
        double[][] sums = new double[all.length][6];
        Exchanges between = new Exchanges(all.length);
        int tooth = 0;
        for (int patch = 0; patch < solve.count; patch++) {
            double x = solve.push[patch] * solve.normal[3 * patch] + solve.slide[3 * patch];
            double y = solve.push[patch] * solve.normal[3 * patch + 1] + solve.slide[3 * patch + 1];
            double z = solve.push[patch] * solve.normal[3 * patch + 2] + solve.slide[3 * patch + 2];
            int one = solve.one[patch];
            int two = solve.two[patch];
            add(sums[one], solve.armOne, patch, -x, -y, -z);
            add(sums[two], solve.armTwo, patch, x, y, z);
            // The solve tries all hook points, even when no corner reached its anchor. A zero trial
            // is not contact evidence. Real face contacts and end-of-step engagement are recorded separately.
            if (note && tooth < hooks.pulls.size() && hooks.pulls.get(tooth).number == patch) {
                tooth++;
                if (x == 0 && y == 0 && z == 0) {
                    continue;
                }
            }
            if (note || !patches.list.isEmpty()) {
                add(between.total(one, two), solve.armOne, patch, -x, -y, -z);
                add(between.total(two, one), solve.armTwo, patch, x, y, z);
            }
        }
        for (Exchange pair : between.order) {
            faster(all[pair.mover()], light, pair.sum());
        }
        double[][] moves = new double[all.length][6];
        double[][] turns = new double[all.length][6];
        if (note) {
            when(solve, patches, between, moves, turns);
            // Hooks pull throughout the part. Their torque acts about the middle, too.
            for (Hooks.Pull pull : hooks.pulls) {
                int at = pull.number;
                double x = 0.5 * (solve.push[at] * solve.normal[3 * at] + solve.slide[3 * at]);
                double y = 0.5 * (solve.push[at] * solve.normal[3 * at + 1] + solve.slide[3 * at + 1]);
                double z = 0.5 * (solve.push[at] * solve.normal[3 * at + 2] + solve.slide[3 * at + 2]);
                add(turns[solve.one[at]], solve.armOne, at, x, y, z);
                add(turns[solve.two[at]], solve.armTwo, at, -x, -y, -z);
            }
        }
        for (Mover mover : all) {
            double[] sum = sums[mover.index];
            if (!mover.still) {
                mover.free.contacts(new WorldVector(sum[0], sum[1], sum[2]), new WorldVector(sum[3], sum[4], sum[5]));
                double[] move = moves[mover.index];
                double[] turn = turns[mover.index];
                mover.free.when(new WorldVector(move[0], move[1], move[2]).scaled(dt),
                        new WorldVector(turn[3], turn[4], turn[5]));
            } else if (note) {
                notes.away = notes.away.plus(new WorldVector(sum[0], sum[1], sum[2]));
            }
        }
        if (!note) {
            boolean changed = false;
            for (Patches.Patch patch : patches.list) {
                int one = patch.holder.index;
                int two = patch.owner.index;
                changed |= patches.timeArms(patch, between.get(one, two), between.get(two, one), dt);
            }
            return changed;
        }
        for (Exchange pair : between.order) {
            double[] sum = pair.sum();
            Mover mover = all[pair.mover()];
            if (!mover.still) {
                mover.pushed(all[pair.other()], new WorldVector(sum[0], sum[1], sum[2]),
                        new WorldVector(sum[3], sum[4], sum[5]));
            }
        }
        return false;
    }

    /** Makes a push and its turning into the speed and the spin they give a body. */
    private static void faster(Mover mover, double[][] light, double[] sum) {
        if (mover.still) {
            Arrays.fill(sum, 0.0);
            return;
        }
        double[] i = light[mover.index];
        double x = sum[3];
        double y = sum[4];
        double z = sum[5];
        for (int axis = 0; axis < 3; axis++) {
            sum[axis] /= mover.body.mass().kilograms();
            sum[3 + axis] = i[3 * axis] * x + i[3 * axis + 1] * y + i[3 * axis + 2] * z;
        }
    }

    /**
     * How much further the pushes moved and turned the bodies than pushes spread evenly over this part would have,
     * because they came early or late in it. Hooks come after the patches in the sums, and pull evenly.
     *
     * @param between the speed and spin that each body got from each other one
     */
    private static void when(PushSolve solve, Patches patches, Exchanges between, double[][] moves,
            double[][] turns) {
        for (int patch = 0; patch < patches.list.size(); patch++) {
            int one = solve.one[patch];
            int two = solve.two[patch];
            double[] a = between.get(one, two);
            double[] b = between.get(two, one);
            double move = 0.5 - patches.when(patches.list.get(patch), a, b, 0.5);
            patches.list.get(patch).offsetFromMiddle = move;
            double turn = -patches.when(patches.list.get(patch), a, b, 0.0);
            patches.list.get(patch).turnOffset = 0.5 + turn;
            double x = solve.push[patch] * solve.normal[3 * patch] + solve.slide[3 * patch];
            double y = solve.push[patch] * solve.normal[3 * patch + 1] + solve.slide[3 * patch + 1];
            double z = solve.push[patch] * solve.normal[3 * patch + 2] + solve.slide[3 * patch + 2];
            add(moves[one], solve.armOne, patch, -x * move, -y * move, -z * move);
            add(moves[two], solve.armTwo, patch, x * move, y * move, z * move);
            add(turns[one], solve.armOne, patch, -x * turn, -y * turn, -z * turn);
            add(turns[two], solve.armTwo, patch, x * turn, y * turn, z * turn);
            strain(solve, patches, patches.list.get(patch), a, b);
        }
    }

    /** Notes what a patch did to stop the two, for the planes across their hulls. */
    private static void strain(PushSolve solve, Patches patches, Patches.Patch patch, double[] holder, double[] owner) {
        boolean first = patch.pair.snaps(patch.holder);
        boolean second = patch.pair.snaps(patch.owner);
        if (!first && !second) {
            return;
        }
        int at = 3 * patch.number;
        double push = solve.push[patch.number] * patches.stopping(patch, holder, owner);
        double hold = patches.braking(patch, holder, owner);
        double x = push * solve.normal[at] + hold * solve.slide[at];
        double y = push * solve.normal[at + 1] + hold * solve.slide[at + 1];
        double z = push * solve.normal[at + 2] + hold * solve.slide[at + 2];
        if (x == 0.0 && y == 0.0 && z == 0.0) {
            return;
        }
        patch.pair.strained = true;
        if (first) {
            patch.holder.strain(solve.armOne, at, -x, -y, -z, patch.holderX, patch.holderY, patch.holderZ);
        }
        if (second) {
            patch.owner.strain(solve.armTwo, at, x, y, z, patch.giver.x, patch.giver.y, patch.giver.z);
        }
    }

    private static void add(double[] sum, double[] arms, int patch, double x, double y, double z) {
        double ax = arms[3 * patch];
        double ay = arms[3 * patch + 1];
        double az = arms[3 * patch + 2];
        sum[0] += x;
        sum[1] += y;
        sum[2] += z;
        sum[3] += ay * z - az * y;
        sum[4] += az * x - ax * z;
        sum[5] += ax * y - ay * x;
    }

    /**
     * Works out what each push cost: its newton seconds times how fast the two closed there on average, or came apart
     * where a hook pulled.
     */
    private void work(PushSolve solve, Patches patches, Hooks hooks, Faces faces, Ties held, double dt) {
        int count = patches.list.size();
        double[] pressed = new double[count];
        double[] rubbed = new double[count];
        double plus = 0.0;
        double minus = 0.0;
        for (int at = 0; at < count; at++) {
            Patches.Patch patch = patches.list.get(at);
            int number = patch.number;
            double[] before = solve.apart(number, patch.holder.before, patch.giver.owner.before);
            double[] after = solve.apart(number, patch.holder.after, patch.giver.owner.after);
            // A steady load acts for the whole part. Evaluate the relative speed due to that load
            // at the instant this impulse acted. The corresponding displacement is in FreeMotion.
            if (patch.offsetFromMiddle != 0) {
                if (!patch.holder.still) {
                    patch.holder.free.adjustMean(before, -patch.offsetFromMiddle);
                }
                if (!patch.owner.still) {
                    patch.owner.free.adjustMean(before, patch.offsetFromMiddle);
                }
            }
            if (!patch.holder.still) {
                patch.holder.free.adjustTurn(before, -patch.turnOffset, solve.armOne, number);
            }
            if (!patch.owner.still) {
                patch.owner.free.adjustTurn(before, patch.turnOffset, solve.armTwo, number);
            }
            for (int axis = 0; axis < 3; axis++) {
                double mean = 0.5 * (before[axis] + after[axis]);
                pressed[at] += solve.push[number] * solve.normal[3 * number + axis] * mean;
                rubbed[at] += solve.slide[3 * number + axis] * mean;
            }
            plus += Math.max(0.0, pressed[at]) + Math.max(0.0, rubbed[at]);
            minus += Math.min(0.0, pressed[at]) + Math.min(0.0, rubbed[at]);
        }
        for (Hooks.Pull pull : hooks.pulls) {
            pull.work(solve);
            plus += Math.max(0.0, pull.joules);
            minus += Math.min(0.0, pull.joules);
        }
        faces.work(solve);
        for (Faces.Face face : faces.list) {
            plus += Math.max(0.0, face.joules);
            minus += Math.min(0.0, face.joules);
        }
        double slipped = held.work(solve);
        plus += Math.max(0.0, slipped);
        minus += Math.min(0.0, slipped);
        // Some pushes give a little back when a body turns. That comes off the others, so that the sum is right.
        double keep = plus + minus > 0.0 ? (plus + minus) / plus : 0.0;
        if (keep == 0.0) {
            notes.spend(EnergyLine.HEAT, plus + minus);
        }
        if (!landings.isEmpty() && keep > 0) {
            for (LandingStop landing : landings) {
                if (landing.part() == partNumber) {
                    stopOnGround(landing, patches, pressed, rubbed, keep);
                }
            }
        }
        for (int at = 0; at < count; at++) {
            Patches.Patch patch = patches.list.get(at);
            work(solve, patch, hooks, keep * Math.max(0.0, pressed[at]), keep * Math.max(0.0, rubbed[at]), dt);
        }
        notes.spend(EnergyLine.HEAT, keep * Math.max(0.0, slipped));
        for (Faces.Face face : faces.list) {
            face.joules = keep * Math.max(0.0, face.joules);
        }
        shielded |= faces.pay(solve, notes);
        for (Hooks.Pull pull : hooks.pulls) {
            pull.joules = keep * Math.max(0.0, pull.joules);
            if (pull.creeps) {
                notes.spend(EnergyLine.HEAT, pull.joules);
                pull.joules = 0.0;
            } else if (pull.joules > 0.0) {
                BlockCell cell = pull.cell;
                pull.hook.taken += pull.joules;
                notes.paid(notes.named(pull.pair, pull.owner, cell.x(), cell.y(), cell.z(), pull.row,
                        pull.pair.against(pull.owner), pull.otherRow, pull.hook.first), true, pull.joules);
            }
        }
    }

    /**
     * Stop at the pose accepted by the clearance pass. Reprice the complete footprint before a cell
     * is worn, picked up or lost. Applying the whole difference to the first corner makes the other
     * columns pay for movement the solver has just cancelled.
     */
    private void stopOnGround(LandingStop landing, Patches patches, double[] pressed, double[] rubbed, double keep) {
        Touching groundPair = null;
        double total = 0;
        for (int i = 0; i < pressed.length; i++) {
            var pair = patches.list.get(i).pair;
            if (pair.other.ground != null && pair.one.number() == landing.body()) {
                groundPair = pair;
                total += Math.max(0, pressed[i]) + Math.max(0, rubbed[i]);
            }
        }
        if (groundPair == null || total <= 0) {
            return;
        }
        Mover mover = groundPair.one;
        if (stopped.isEmpty()) {
            stopped = new HashSet<>();
        }
        stopped.add(mover);
        restored++;
        move(mover);
        var brake = Mover.brake(mover, groundPair.other, Mover.left(mover, groundPair.other));
        notes.away = notes.away.minus(brake.push());
        double change = brake.joules() + mover.restore(landing.accepted());
        double available = keep * total + change;
        notes.unpaid += Math.max(0, -available);
        double fraction = Math.max(0, available) / (keep * total);
        for (int i = 0; i < pressed.length; i++) {
            if (patches.list.get(i).pair == groundPair) {
                pressed[i] *= fraction;
                rubbed[i] *= fraction;
            }
        }
    }

    private void work(PushSolve solve, Patches.Patch patch, Hooks hooks, double pressed, double rubbed, double dt) {
        Patches.Giver giver = patch.giver;
        int at = 3 * patch.number;
        double push = solve.push[patch.number];
        // What it holds sideways follows its push one round later, so it may have rubbed and not pushed.
        boolean onlyRubs = !(push > 0.0);
        if (onlyRubs) {
            push = new WorldVector(solve.slide[at], solve.slide[at + 1], solve.slide[at + 2]).length();
        }
        if (!(push > 0.0)) {
            return;
        }
        if (!onlyRubs && giver.owner.ground != null && solve.normal[at + 1] < -STEEP) {
            patch.holder.stoodOn.add(new BlockCell(giver.x, giver.y, giver.z));
        } else if (!onlyRubs && patch.holder.ground != null && solve.normal[at + 1] > STEEP) {
            giver.owner.stoodOn.add(new BlockCell(patch.holderX, patch.holderY, patch.holderZ));
        }
        if (pressed > 0 || rubbed > 0) {
            patch.pair.pressedIn = partNumber;
        }
        Notes.Spot spot = notes.spot(patch.pair, giver.owner, giver.x, giver.y, giver.z);
        double[] apart = solve.apart(patch.number, patch.holder.before, giver.owner.before);
        double closing = apart[0] * solve.normal[at] + apart[1] * solve.normal[at + 1]
                + apart[2] * solve.normal[at + 2];
        double sliding = Math.sqrt(Math.max(0.0, apart[0] * apart[0] + apart[1] * apart[1] + apart[2] * apart[2]
                - closing * closing));
        if (spot.push(push, patch.x, patch.y, patch.z, solve.normal[at], solve.normal[at + 1], solve.normal[at + 2],
                sliding, giver.row, patch.holderRow)) {
            BlockCell cell = giver.owner == patch.pair.first()
                    ? new BlockCell(giver.x, giver.y, giver.z)
                    : new BlockCell(patch.holderX, patch.holderY, patch.holderZ);
            spot.witness(cell, solve.normal[at], solve.normal[at + 1], solve.normal[at + 2]);
        }
        notes.rubbed(spot, rubbed);
        if (onlyRubs) {
            return;
        }
        if (giver.foot != null) {
            // It goes in as far as it has room, and what is left after that crushes it.
            double way = pressed / push * dt;
            double foot = way <= giver.foot.left() ? pressed : pressed * giver.foot.left() / way;
            spot.kind = PatchKind.GEAR;
            notes.spend(EnergyLine.FOOT_OR_PAD, foot);
            giver.in = Math.max(giver.in, Math.min(way, giver.foot.left()));
            pressed -= foot;
        }
        // A block that pushes with all it has gives way, whatever it holds while it stands still.
        if (patch.bears(solve, dt)) {
            notes.spend(EnergyLine.HEAT, pressed);
            return;
        }
        LiveContact contact = patch.pair.contact;
        if (giver.owner == patch.pair.first()) {
            contact.firstGave += pressed;
        } else {
            contact.secondGave += pressed;
        }
        notes.crushed(spot, giver.owner, giver.x, giver.y, giver.z, pressed);
        hooks.worn(patch, solve, pressed);
        if (pressed > 0 && giver.owner.ground == null && giver.most != null
                && (giver.most.pair != patch.pair || !shared.isEmpty())) {
            Plate plate = new Plate(giver.owner, new BlockCell(giver.x, giver.y, giver.z));
            var work = shared.get(plate);
            if (work == null && giver.most.pair != patch.pair) {
                // Until the second contact appeared, every patch here belonged to the first.
                work = new LinkedHashMap<>();
                work.put(giver.most.pair, giver.worked);
                shared.put(plate, work);
            }
            if (work != null) {
                work.merge(patch.pair, pressed, Double::sum);
            }
        }
        giver.worked += pressed;
        if (pressed > giver.mostWork) {
            giver.mostWork = pressed;
            giver.most = patch;
        }
    }

    private void move(Mover mover) {
        mover.free.report(mover.outsideSum);
        WorldVector own = mover.free.ownChange();
        WorldVector ownTurning = mover.free.ownTurning();
        BodyMotion start = mover.body.motion();
        Given given = new Given(mover.body);
        WorldVector left = mover.free.finish().velocity().minus(start.velocity()).minus(own);
        WorldVector turned = mover.free.finish().spin().minus(start.spin()).minus(ownTurning);
        given.own(own, ownTurning);
        // What the contacts of this part did comes last. The rest was weight, air or water.
        List<Mover.Push> pushes = mover.takePushes();
        for (Mover.Push push : pushes) {
            left = left.minus(push.velocity());
            turned = turned.minus(push.spin());
        }
        given.nature(left, turned);
        for (Mover.Push push : pushes) {
            given.push(push.other(), push.velocity(), push.spin());
        }
        mover.body.given(given.parts());
        mover.body.motion(mover.free.finish());
    }

    /** Takes the work off a block. What it had not left for goes to the block behind it. */
    private void wear(Patches.Giver giver) {
        Mover owner = giver.owner;
        if (!there(owner, giver.x, giver.y, giver.z)) {
            return;
        }
        double before = owner.cells.wearAt(giver.x, giver.y, giver.z);
        double wear = before + giver.worked / giver.strength.crush();
        Patches.Giver across = giver.across;
        boolean mixed = across != null && across.worked > 0;
        if (mixed) {
            // Count the soil cell once, even when both directions exhaust their shares.
            // Attribute the loss to the strongest contact, independently of visitation order.
            if (across.mostWork > giver.mostWork || across.mostWork == giver.mostWork && across.down) {
                return;
            }
            wear += across.worked / across.strength.crush();
        }
        Touching pair = giver.most.pair;
        if (wear < 1.0 - 1e-6) {
            if (mixed) {
                carry(across.most.pair, owner, giver.x, giver.y, giver.z, across.worked / across.strength.crush(),
                        across.most.holder);
            }
            carry(pair, owner, giver.x, giver.y, giver.z,
                    mixed ? giver.worked / giver.strength.crush() : wear - before, giver.most.holder);
            damage(pair, owner, giver.x, giver.y, giver.z, wear,
                    dent(depth(owner, giver.x, giver.y, giver.z), wear, giver.way));
            return;
        }
        if (wear > 1.0) {
            double excess = wear - 1.0;
            if (mixed) {
                double a = Math.max(0, giver.worked - giver.reserved()) / giver.strength.crush();
                double b = Math.max(0, across.worked - across.reserved()) / across.strength.crush();
                double side = a + b > 0 ? excess * (b / (a + b)) : 0;
                spill(across, side);
                excess -= side;
            }
            spill(giver, excess);
        }
        takeOff(pair, owner, giver.x, giver.y, giver.z, LossCause.CRUSHED, giver.most.holder, giver.most.holderRow,
                dent(depth(owner, giver.x, giver.y, giver.z), 1.0, giver.way));
    }

    private void spill(Patches.Giver giver, double excess) {
        Mover owner = giver.owner;
        Touching pair = giver.most.pair;
        if (giver.nextRow != 0 && excess > 0 && there(owner, giver.nextX, giver.nextY, giver.nextZ)) {
            double next = owner.cells.wearAt(giver.nextX, giver.nextY, giver.nextZ)
                    + excess * giver.strength.crush() / giver.next.crush();
            next = Math.min(1.0 - 1e-6, next);
            carry(pair, owner, giver.nextX, giver.nextY, giver.nextZ,
                    next - owner.cells.wearAt(giver.nextX, giver.nextY, giver.nextZ), giver.most.holder);
            damage(pair, owner, giver.nextX, giver.nextY, giver.nextZ, next,
                    dent(depth(owner, giver.nextX, giver.nextY, giver.nextZ), next, giver.way));
        }
    }

    /** What a hook took goes on the block that tears. One that is torn right through comes off, and the hook is out. */
    private void tear(Hooks.Pull pull) {
        Mover owner = pull.owner;
        BlockCell cell = pull.cell;
        if (!there(owner, cell.x(), cell.y(), cell.z())) {
            return;
        }
        double wear = owner.cells.wearAt(cell.x(), cell.y(), cell.z()) + pull.joules / materials.crush[pull.row];
        if (wear < 1.0 - 1e-6) {
            damage(pull.pair, owner, cell.x(), cell.y(), cell.z(), wear,
                    depth(owner, cell.x(), cell.y(), cell.z()));
        } else {
            pull.pair.contact.hooks.remove(pull.hook);
            takeOff(pull.pair, owner, cell.x(), cell.y(), cell.z(), LossCause.TORN, pull.pair.against(owner),
                    pull.otherRow, depth(owner, cell.x(), cell.y(), cell.z()));
        }
    }

    /**
     * Ground has to get out of the way as it is crushed, and the body that crushes it brings it to its own speed. So
     * it makes no difference how the body lies across the ground's blocks.
     */
    private void carry(Touching pair, Mover owner, int x, int y, int z, double share, Mover breaker) {
        if (owner.ground != null && share > 0.0) {
            breaker.load(owner, owner.middle(x, y, z), WorldVector.ZERO,
                    share * materials.kilograms[owner.cells.materialAt(x, y, z)], pair.loads(breaker));
        }
    }

    /** Crushing pushes the face it comes from in as well, by the quarter the wear has got to. */
    private static int dent(int depth, double wear, double[] way) {
        int axis = Patches.front(way[0], way[1], way[2]);
        int face = way[axis] > 0.0 ? Boxes.LOW[axis] : Boxes.LOW[axis] + 1;
        int quarters = Math.max(1, Math.min(3, (int) Math.ceil(4.0 * wear - 1e-6)));
        return way[axis] == 0.0 || depth != 0 && (depth >> 3 != face || (depth & 7) >= quarters) ? depth
                : face << 3 | quarters;
    }

    private static boolean there(Mover owner, int x, int y, int z) {
        return !owner.gone && owner.cells.solid(x, y, z);
    }

    private static int depth(Mover owner, int x, int y, int z) {
        CellSection section = owner.cells.section(x >> 4, y >> 4, z >> 4);
        return section == null ? 0 : section.depth(CellSection.index(x, y, z));
    }

    private void damage(Touching pair, Mover owner, int x, int y, int z, double wear, int depth) {
        deeds++;
        if (owner.ground != null) {
            owner.ground.damage(x, y, z, wear, depth, pair.one.number());
        } else {
            owner.body.damage(x, y, z, wear, depth);
        }
        notes.damaged.computeIfAbsent(owner, missing -> new LinkedHashMap<>()).put(new BlockCell(x, y, z), pair);
    }

    /**
     * A block goes. It leaves with the speed it had on its ship, and what broke it brings it to its own speed. Both
     * pay for that: the one with the weight it loses, the other with a push at that place. A crushed block of ground
     * has been brought along as it was crushed, but for the last bit. When one is torn off the edge of a hole, what is
     * not crushed of it falls back into the hole.
     */
    private void lose(Touching pair, Mover owner, int x, int y, int z, LossCause cause, Mover breaker, int breakerRow) {
        deeds++;
        int row = owner.cells.materialAt(x, y, z);
        BlockCell cell = new BlockCell(x, y, z);
        Change change = owner.ground != null
                ? new Change.GroundLost(step, breaker.body.id(), cell, materials.table.row(row).block(), cause,
                        Optional.of(pair.contact.answer))
                : new Change.CellLost(step, owner.body.id(), cell, materials.table.row(row).block(), cause,
                        Optional.of(pair.id()), Optional.of(pair.contact.answer));
        if (cause == LossCause.TORN) {
            notes.torn(owner, x, y, z);
        }
        notes.lost(pair, owner, x, y, z, row, breaker, breakerRow, change);
        WorldPoint middle = owner.middle(x, y, z);
        WorldVector speed = owner.speedAt(middle);
        double motion = motion(owner);
        WorldVector momentum = momentum(owner);
        double kilograms = owner.ground == null ? materials.kilograms[row]
                : cause == LossCause.TORN ? 0.0 : materials.kilograms[row] * (1.0 - owner.cells.wearAt(x, y, z));
        if (owner.ground != null) {
            owner.ground.remove(x, y, z, breaker.number());
        } else {
            owner.gone = owner.body.cellCount() == 1;
            owner.body.remove(cell);
            owner.lost.put(cell, breaker);
            Hooks.lost(pairs, owner, cell);
        }
        var work = shared.isEmpty() ? null : shared.remove(new Plate(owner, cell));
        if (work != null && work.containsKey(pair)) {
            // One loss event, but each ship accelerates the fraction it actually broke loose.
            double total = 0;
            for (double joules : work.values()) {
                total += joules;
            }
            for (var entry : work.entrySet()) {
                Touching contact = entry.getKey();
                Mover ship = contact.against(owner);
                if (!ship.still && !ship.gone) {
                    ship.load(owner, middle, speed, kilograms * (entry.getValue() / total), contact.loads(ship));
                }
            }
        } else if (!breaker.still && !breaker.gone && kilograms > 0.0) {
            breaker.load(owner, middle, speed, kilograms, pair.loads(breaker));
        }
        if (!owner.still) {
            notes.away = notes.away.plus(momentum.minus(momentum(owner)));
            notes.spend(EnergyLine.DEBRIS, motion - motion(owner));
        }
        Map<BlockCell, Touching> list = notes.damaged.get(owner);
        if (list != null) {
            list.remove(cell);
        }
    }

    private static double motion(Mover mover) {
        return mover.still || mover.gone ? 0.0 : mover.body.energy();
    }

    private static WorldVector momentum(Mover mover) {
        return mover.still || mover.gone ? WorldVector.ZERO : mover.body.momentum();
    }

    /** One pair of blocks of the last look in which the block that has to make room gives. */
    private record Against(Touching pair, int at, boolean oneGives, boolean down) {
    }

    /** One block that has to make room. */
    private static final class Pressed {

        final Mover owner;
        final int x;
        final int y;
        final int z;
        final List<Against> against = new ArrayList<>();
        double penetration;

        Pressed(Mover owner, int x, int y, int z) {
            this.owner = owner;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /** Makes room where blocks are too deep in each other, and brings what came loose up to speed. */
    private void settle() {
        makeRoom();
        for (int round = 0; pairs.stream().anyMatch(pair -> pair.putBack); round++) {
            if (round == PUT_BACK) {
                movers.forEach(Mover::backToRoom);
            }
            // Two bodies that were put back lie elsewhere now, against every other one that touches them as well.
            look();
            if (round == PUT_BACK) {
                break;
            }
            makeRoom();
        }
        movers.forEach(Mover::roomy);
        for (Mover mover : movers) {
            for (Mover.Brought brought : mover.bring()) {
                notes.away = notes.away.minus(brought.push());
                notes.spend(brought.from().ground != null ? EnergyLine.BROKEN_GROUND : EnergyLine.DEBRIS,
                        brought.joules());
            }
        }
    }

    /**
     * A block that has to go before its work is used up costs the rest of it now: one blow against the way the two
     * still move past each other there. When that stops them at that place and is not enough, the rest comes off the
     * whole of their motion against each other. Only when they move as one body is anything left unpaid.
     */
    private double pay(Touching pair, Pressed cell, double owed) {
        WorldPoint place = cell.owner.middle(cell.x, cell.y, cell.z);
        Mover.Blow blow = Mover.blow(pair.one, pair.other, place, owed);
        if (pair.loads(pair.one)) {
            pair.one.strain(place, blow.push());
        }
        if (pair.loads(pair.other)) {
            pair.other.strain(place, blow.push().scaled(-1.0));
        }
        double paid = blow.joules();
        WorldVector push = blow.push();
        if (paid < owed) {
            blow = Mover.brake(pair.one, pair.other, owed - paid);
            paid += blow.joules();
            push = push.plus(blow.push());
        }
        if (pair.one.still) {
            notes.away = notes.away.plus(push);
        } else if (pair.other.still) {
            notes.away = notes.away.minus(push);
        }
        notes.unpaid += Math.max(0.0, owed - paid);
        return paid;
    }

    /** Makes room until no two blocks of the last look are too deep in each other. */
    private void makeRoom() {
        for (int round = 0; round < 12; round++) {
            Map<Mover, Map<Long, Pressed>> givers = new LinkedHashMap<>();
            boolean any = false;
            for (Touching pair : pairs) {
                for (int at = 0; at < pair.count; at++) {
                    if (gather(givers, pair, at)) {
                        any = true;
                    }
                }
            }
            if (!any) {
                return;
            }
            List<Pressed> tooDeep = new ArrayList<>();
            givers.values().forEach(cells -> cells.values().stream().filter(cell -> cell.penetration > DEEP)
                    .forEach(tooDeep::add));
            if (patient && tooDeep.size() > room()) {
                tooDeep.sort(Comparator.comparing((Pressed cell) -> new BlockCell(cell.x, cell.y, cell.z), BY_CELL)
                        .thenComparingInt(cell -> cell.owner.rank));
            } else if (ground != null && tooDeep.size() > 1) {
                // One hull dent can also clear the shallow side overlaps of neighbouring columns.
                // Keep the existing cell order for ties and for a limited batch of removals.
                tooDeep.sort(Comparator.comparingDouble((Pressed cell) -> cell.penetration).reversed());
            }
            boolean last = round >= 8;
            int before = deeds;
            for (Pressed cell : tooDeep) {
                if (there(cell.owner, cell.x, cell.y, cell.z)) {
                    makeRoom(cell, last);
                }
            }
            if (tooMany || full && deeds == before) {
                return;
            }
        }
    }

    /** Notes a pair under the block that gives. Returns whether that block is too deep and can make room. */
    private boolean gather(Map<Mover, Map<Long, Pressed>> givers, Touching pair, int at) {
        int[] c = pair.cells;
        int i = 6 * at;
        if (!there(pair.one, c[i], c[i + 1], c[i + 2]) || !there(pair.other, c[i + 3], c[i + 4], c[i + 5])) {
            return false;
        }
        // A vertical contact can straddle the corners of four packed columns. The lines between
        // cell centres then look lateral. Use the clearance direction both for giving and for cost.
        var overlap = Boxes.contact(depth(pair.one, c[i], c[i + 1], c[i + 2]),
                depth(pair.other, c[i + 3], c[i + 4], c[i + 5]),
                pair.apart[3 * at], pair.apart[3 * at + 1], pair.apart[3 * at + 2], pair.r);
        double deep = overlap.depth();
        boolean down = pair.other.ground != null && overlap.down();
        if (deep > DEEP && pair.contact == null) {
            begin(pair, new Patches.Begin(LiveContact.answer(giving.rule(pair.first(), pair.second()), 0.0, 0.0), 0.0,
                    0.0));
            pair.touched = true;
        }
        boolean oneHolds = giving.holds(pair, pair.one, c[i], c[i + 1], c[i + 2]);
        boolean otherHolds = giving.holds(pair, pair.other, c[i + 3], c[i + 4], c[i + 5]);
        if (oneHolds && otherHolds) {
            return false;
        }
        boolean oneGives = giving.oneGives(pair, oneHolds, giving.one(pair, at),
                pair.one.cells.wearAt(c[i], c[i + 1], c[i + 2]), otherHolds, giving.other(pair, at, down),
                pair.other.cells.wearAt(c[i + 3], c[i + 4], c[i + 5]));
        Mover owner = oneGives ? pair.one : pair.other;
        int from = oneGives ? i : i + 3;
        Pressed cell = givers.computeIfAbsent(owner, missing -> new LinkedHashMap<>()).computeIfAbsent(
                owner.key(c[from], c[from + 1], c[from + 2]),
                missing -> new Pressed(owner, c[from], c[from + 1], c[from + 2]));
        cell.against.add(new Against(pair, at, oneGives, down));
        cell.penetration = Math.max(cell.penetration, deep);
        return deep > DEEP;
    }

    private static double deep(Touching pair, int at, int depthOne, int depthOther) {
        return Boxes.deep(depthOne, depthOther, pair.apart[3 * at], pair.apart[3 * at + 1], pair.apart[3 * at + 2],
                pair.r);
    }

    /** Pushes a face of a block in by as few quarters as make room, or takes the block off when none do. */
    private void makeRoom(Pressed cell, boolean last) {
        int now = depth(cell.owner, cell.x, cell.y, cell.z);
        // Earlier edits or a pair put back in this same round may already have made room.
        Against worst = worst(cell, now);
        if (deep(worst, now) <= DEEP) {
            return;
        }
        int best = 0;
        double bestDeep = 0.0;
        if (!last) {
            // A face that is in already goes further. It cannot come out again, so no other face can go in then.
            for (int face = now == 0 ? 0 : now >> 3; face < (now == 0 ? 6 : (now >> 3) + 1); face++) {
                for (int quarters = now == 0 ? 1 : (now & 7) + 1; quarters <= 3; quarters++) {
                    int depth = face << 3 | quarters;
                    double deepest = deepest(cell, depth);
                    if (deepest <= DEEP) {
                        if (best == 0 || quarters < (best & 7)
                                || quarters == (best & 7) && deepest < bestDeep - 1e-9) {
                            best = depth;
                            bestDeep = deepest;
                        }
                        break;
                    }
                }
            }
        }
        double wear = cell.owner.cells.wearAt(cell.x, cell.y, cell.z);
        Touching pair = worst.pair();
        if (best != 0) {
            damage(pair, cell.owner, cell.x, cell.y, cell.z, wear, best);
            return;
        }
        int row = cell.owner.cells.materialAt(cell.x, cell.y, cell.z);
        boolean crushed = wear >= NEARLY;
        Strength strength = giving.strength(cell.owner, cell.x, cell.y, cell.z, row, worst.down());
        double owed = crushed ? (1.0 - wear) * strength.crush()
                : Math.max(0.0, strength.tear() - wear * strength.crush());
        Mover breaker = pair.against(cell.owner);
        int from = 6 * worst.at() + (worst.oneGives() ? 3 : 0);
        if (room() <= 0) {
            full |= patient;
            pair.contact.crowded = patient;
            tooMany |= !patient;
            return;
        }
        int breakerRow = breaker.cells.materialAt(pair.cells[from], pair.cells[from + 1], pair.cells[from + 2]);
        var witness = new BlockCell(pair.cells[from], pair.cells[from + 1], pair.cells[from + 2]);
        Notes.Spot spot = notes.named(pair, cell.owner, cell.x, cell.y, cell.z, row, breaker, breakerRow, witness);
        if (owed > 0.0) {
            if (owed > Mover.left(pair.one, pair.other) && !pair.one.gone && !pair.other.gone) {
                stop(pair, cell, spot, wear, strength.crush());
                return;
            }
            notes.paid(spot, !crushed, pay(pair, cell, owed));
        }
        lose(pair, cell.owner, cell.x, cell.y, cell.z, crushed ? LossCause.CRUSHED : LossCause.TORN, breaker,
                breakerRow);
    }

    /**
     * The two have not enough motion left to break a block that is in the way. So they never got as far as this: the
     * block takes what is left as wear, and the two lie as they did when the blocks last had room.
     */
    private void stop(Touching pair, Pressed cell, Notes.Spot spot, double wear, double crush) {
        double left = Mover.left(pair.one, pair.other);
        double paid = pay(pair, cell, left);
        // Braking uses the actual momentum. The work of a load on the part of the move we
        // returned cannot crush the block, even if some of it was already spent by the push.
        double correction = Mover.putBack(pair.one, pair.other);
        if (correction != 0 && pair.other.ground != null && pair.pressedIn == partNumber
                && !stopped.contains(pair.one)) {
            reject(pair.one);
        }
        paid += correction;
        if (paid < 0) {
            double refund = notes.retract(spot, cell.owner, cell.x, cell.y, cell.z, -paid);
            notes.unpaid += Math.max(0, -paid - refund);
            if (cell.owner == pair.first()) {
                pair.contact.firstGave -= refund;
            } else {
                pair.contact.secondGave -= refund;
            }
            paid = -refund;
        } else {
            notes.paid(spot, false, paid);
        }
        damage(pair, cell.owner, cell.x, cell.y, cell.z, Math.min(1.0 - 1e-6, wear + paid / crush),
                depth(cell.owner, cell.x, cell.y, cell.z));
        pair.putBack = true;
        pair.count = 0;
    }

    private double deepest(Pressed cell, int depth) {
        double deepest = 0.0;
        for (Against against : cell.against) {
            deepest = Math.max(deepest, deep(against, depth));
        }
        return deepest;
    }

    private Against worst(Pressed cell, int depth) {
        Against worst = null;
        double most = -1.0;
        for (Against against : cell.against) {
            double deep = deep(against, depth);
            if (worst == null || deep > most) {
                most = deep;
                worst = against;
            }
        }
        return worst;
    }

    private static double deep(Against against, int depth) {
        Touching pair = against.pair();
        int from = 6 * against.at() + (against.oneGives() ? 3 : 0);
        Mover other = against.oneGives() ? pair.other : pair.one;
        int x = pair.cells[from];
        int y = pair.cells[from + 1];
        int z = pair.cells[from + 2];
        if (pair.putBack || !there(other, x, y, z)) {
            return 0.0;
        }
        return against.oneGives() ? deep(pair, against.at(), depth, depth(other, x, y, z))
                : deep(pair, against.at(), depth(other, x, y, z), depth);
    }

    /** Marks the blocks that are in each other before anything moved, where somebody changed something. */
    private void mark() {
        for (Touching pair : pairs) {
            if (pair.one.changed || pair.other.changed || pair.other.ground != null) {
                pair.look(marks, 0.0);
                for (int at = 0; at < pair.count; at++) {
                    int[] c = pair.cells;
                    int i = 6 * at;
                    int a = depth(pair.one, c[i], c[i + 1], c[i + 2]);
                    int b = depth(pair.other, c[i + 3], c[i + 4], c[i + 5]);
                    if (deep(pair, at, a, b) > DEEP + 1e-6 && !marks.drove(pair.one, c[i], c[i + 1], c[i + 2],
                            pair.other, c[i + 3], c[i + 4], c[i + 5])) {
                        marks.add(pair.other, c[i + 3], c[i + 4], c[i + 5], pair.one, step);
                        if (pair.other.body != null) {
                            marks.add(pair.one, c[i], c[i + 1], c[i + 2], pair.other, step);
                        }
                    }
                }
            }
        }
    }

    /** Ends the marks of blocks that are in nothing any more, and reports the others. */
    private void endMarks() {
        marks.end(pairs, marked);
        for (Touching pair : pairs) {
            for (int at = 0; at < pair.count; at++) {
                int[] c = pair.cells;
                int i = 6 * at;
                if (there(pair.one, c[i], c[i + 1], c[i + 2]) && there(pair.other, c[i + 3], c[i + 4], c[i + 5])
                        && deep(pair, at, depth(pair.one, c[i], c[i + 1], c[i + 2]),
                        depth(pair.other, c[i + 3], c[i + 4], c[i + 5])) > DEEP) {
                    marks.motionDid(pair.one, c[i], c[i + 1], c[i + 2], pair.other, c[i + 3], c[i + 4], c[i + 5]);
                }
            }
        }
    }

    /** What the step changed in the cells of the bodies and of the ground, against what they were before. */
    private List<Change> changes() {
        List<Change> changes = new ArrayList<>();
        notes.damaged.forEach((owner, cells) -> cells.forEach((cell, pair) -> {
            if (!there(owner, cell.x(), cell.y(), cell.z())) {
                return;
            }
            double wear = owner.cells.wearAt(cell.x(), cell.y(), cell.z());
            CellDepth depth = owner.cells.depthAt(cell.x(), cell.y(), cell.z());
            if (owner.ground != null) {
                GroundCells.Damage old = owner.ground.before(cell);
                boolean dented = old == null ? depth.quarters() != 0 : !old.depth().equals(depth);
                if (dented || wear != (old == null ? 0.0 : old.wear())) {
                    changes.add(new Change.GroundDamaged(step, pair.one.body.id(), cell, wear, depth));
                }
            } else {
                boolean dented = !owner.was.depthAt(cell.x(), cell.y(), cell.z()).equals(depth);
                if (dented || owner.was.wearAt(cell.x(), cell.y(), cell.z()) != wear) {
                    changes.add(new Change.CellDamaged(step, owner.body.id(), cell, wear, depth));
                    blocks += dented ? 1 : 0;
                }
            }
        }));
        changes.addAll(notes.lost);
        for (Change change : notes.lost) {
            if (change instanceof Change.CellLost) {
                blocks++;
            }
        }
        return changes;
    }

    static final Comparator<BlockCell> BY_CELL = Comparator.comparingInt(BlockCell::y).thenComparingInt(BlockCell::z)
            .thenComparingInt(BlockCell::x);
}

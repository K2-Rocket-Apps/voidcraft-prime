package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.weapon.OwnHullLine;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherPowerHeatMath;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Decides which mounts one bank fire fires, and how each is aimed (Issue #272, ADR-0071).
 *
 * <p>Pure: it reads the candidate mounts it is handed, the seat's believed target point and a
 * line-of-fire question, and returns a plan. It changes nothing and fires nothing; the bank-fire
 * handler carries the plan out through the weapon and launcher systems, whose own checks still apply.
 *
 * <p>A mount fires only when every one of these holds, checked in this order — cheapest first, so a
 * cooling mount is never traced — and the first that fails is the mount's refusal:
 * <ol>
 *   <li><b>operational</b>: not destroyed, disabled or inoperative ({@code MOUNT OFFLINE});</li>
 *   <li><b>ready</b>: the fire path's own heat, cycle and charge maths, and for a launcher its magazine
 *       ({@code NOT READY}, {@code NO CHARGE}, {@code OVERHEATED}, {@code MAGAZINE EMPTY} ...);</li>
 *   <li><b>a target, where one is needed</b>: every mount under {@link AimMode#DESIGNATION}, and a
 *       launcher under either mode, because its round steers by it ({@code NO TARGET DESIGNATED});</li>
 *   <li><b>in arc</b>, under {@link AimMode#DESIGNATION}: the line from the mount to the believed
 *       target within the mount's own arc — a phaser array's class arc, a turret's tolerance, a spinal
 *       mount's axis — or, for a launcher, within {@value #TUBE_BEARING_DEGREES} degrees of its facing
 *       ({@code NOT BEARING});</li>
 *   <li><b>within the fan-out</b>: at most {@link #MAXIMUM_FAN_OUT} traces per command, so at most
 *       that many mounts fire ({@code HELD});</li>
 *   <li><b>a clear line</b>: the line the mount would fire along meets none of its own ship's blocks
 *       ({@code OWN HULL IN LINE}).</li>
 * </ol>
 *
 * <p><b>Phaser strips</b> (ADR-0090). Phaser arrays whose cells touch — any of the 26 neighbouring
 * cells — and that face the same way are one strip, as a strip of emitters along a hull is one array in
 * a gunner's eyes. Under {@link AimMode#DESIGNATION} a strip fires once: from the segment nearest the
 * target that is ready, bears and has a clear line, which is the part of the strip that can hit. The
 * others hold their charge, so the next press fires the strip again from the next-best segment while
 * the first cools. A strip none of whose segments can fire is refused once, for the reason that
 * stopped the segment that came nearest to firing. Under {@link AimMode#BORESIGHT} every segment fires
 * along its own facing, as any mount does.
 *
 * <p>A phaser array or turret under {@link AimMode#DESIGNATION} is aimed along the line to the target;
 * a spinal mount always along its axis, which is what its zero arc means; a launcher along its facing,
 * its round steering to the named target from there. Under {@link AimMode#BORESIGHT} every mount fires
 * along its own facing. {@link AimMode#DESIGNATION_OR_BORESIGHT} is settled here, once per command,
 * by whether the seat's target is known ({@link AimMode#resolve}).
 */
public final class WeaponBankPlanner {

    /**
     * The most lines one bank-fire command traces, and so the most mounts it fires: enough for every
     * strip and mount of a capital hull that bears on one target, with a strip's second try.
     */
    public static final int MAXIMUM_FAN_OUT = 96;

    /** How far off a tube's facing a target may lie and the tube still bear on it, in degrees. */
    public static final int TUBE_BEARING_DEGREES = 45;

    /**
     * How far a launch's line is traced for the own-hull interlock, in metres. A round flies straight
     * along its tube's facing until it arms and turns; it does not path-plan around its own ship after
     * that (ADR-0071's stated limit), so the tube's own line out of the hull is the part that can be
     * checked, and a salvo is the tubes whose bearing already points them clear.
     */
    public static final double LAUNCH_LINE_METRES = 96.0;

    /** How many targets a spread press tries one gun at before refusing it (ADR-0106). */
    static final int MAX_TRIES_PER_GUN = 2;

    private WeaponBankPlanner() {
    }

    /** Whether one line from one mount is clear of its own ship: the own-hull interlock's question. */
    @FunctionalInterface
    public interface LineOfFire {

        /**
         * @param candidate the mount
         * @param aim the line it would fire along, ship-local
         * @return what the trace found
         */
        OwnHullLine.Verdict trace(Candidate candidate, ModelVector aim);
    }

    /**
     * One mount a command named.
     *
     * @param key the mount
     * @param mount which of the console's numberings it is slotted in
     * @param slot its slot there, 0 when unknown
     * @param bank its bank
     * @param muzzle its cell centre, ship-local
     * @param forward its placed forward, ship-local
     * @param arcMilliDegrees how far off its forward it may aim; for a launcher, how far off it a target
     *     may lie and the tube still bear
     * @param rangeMetres how far its line is traced
     * @param blocked why it cannot fire whatever the aim — offline or not ready — empty when it can
     */
    /**
     * Where to aim, and how far the target's hull may reach from there toward a mount (ADR-0095).
     *
     * @param point the target's believed position, in the firing ship's model space
     * @param reachMetres how far its skin may lie nearer a mount than that point; infinite when nobody
     *     measured it, and then every mount that bears is taken to reach
     */
    public record Aim(ModelPoint point, double reachMetres, Optional<Box> box) {

        public Aim {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(box, "box");
            if (Double.isNaN(reachMetres) || reachMetres < 0.0) {
                throw new IllegalArgumentException("reach must not be negative, got " + reachMetres);
            }
        }

        /**
         * An aim with a reach and no box.
         *
         * @param point the target's believed position
         * @param reachMetres how far its skin may lie nearer a mount than that point
         */
        public Aim(ModelPoint point, double reachMetres) {
            this(point, reachMetres, Optional.empty());
        }

        /**
         * A point whose hull nobody measured.
         *
         * @param point the point
         * @return an aim every bearing mount reaches
         */
        public static Aim unmeasured(ModelPoint point) {
            return new Aim(point, Double.POSITIVE_INFINITY);
        }

        /**
         * Where one mount is laid (ADR-0095 D7): on the believed position when that bears and reaches, as every
         * aim was before; else, when the target's hull box is known, on the part of it nearest its bore, so a
         * turret that bears on any of a capital hull lays on that part of it.
         *
         * @param candidate the mount
         * @return the point to lay it on, in the firing ship's model space
         */
        ModelPoint pointFor(Candidate candidate) {
            if (box.isEmpty() || (bears(candidate.muzzle(), candidate.forward(), candidate.arcMilliDegrees(), point)
                    && reachesPosition(candidate))) {
                // Laid on the believed position whenever that bears and reaches, as every aim was before: a box
                // is a bound, and one fitted loosely round a small hull is mostly empty space.
                return point;
            }
            return box.orElseThrow().layOn(candidate.muzzle(), candidate.forward(), candidate.rangeMetres());
        }

        /** Whether a mount's shot reaches the target's nearest skin. */
        boolean reaches(Candidate candidate) {
            ModelPoint laid = pointFor(candidate);
            if (laid == point) {
                return reachesPosition(candidate);
            }
            // Laid on the box: the point is where the shot meets it, so its distance is the whole of the test.
            return laid.minus(candidate.muzzle()).length() <= candidate.rangeMetres();
        }

        private boolean reachesPosition(Candidate candidate) {
            return point.minus(candidate.muzzle()).length() - reachMetres <= candidate.rangeMetres();
        }
    }

    /**
     * A target's hull box in the firing ship's model space (ADR-0095): its centre, its half-extents along its
     * own axes, and those axes as unit vectors on the firing ship's.
     *
     * @param centre the box's centre
     * @param halfExtents half its size along each of its own axes, positive
     * @param xAxis its own x axis, a unit vector
     * @param yAxis its own y axis, a unit vector
     * @param zAxis its own z axis, a unit vector
     */
    public record Box(ModelPoint centre, ModelVector halfExtents, ModelVector xAxis, ModelVector yAxis,
            ModelVector zAxis) {

        /**
         * The deepest a mount looks along its bore for the box, as a share of its reach: a box whose near face
         * lies within reach is laid on inside it, where a line to the box's centre would have run far past it.
         */
        public static final double LAY_DEPTH_SHARE = 0.9;

        public Box {
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(halfExtents, "halfExtents");
            Objects.requireNonNull(xAxis, "xAxis");
            Objects.requireNonNull(yAxis, "yAxis");
            Objects.requireNonNull(zAxis, "zAxis");
            if (!(halfExtents.x() > 0.0) || !(halfExtents.y() > 0.0) || !(halfExtents.z() > 0.0)) {
                throw new IllegalArgumentException("half-extents must be positive, got " + halfExtents);
            }
        }

        /**
         * Where a mount lays on the box: the point of its bore level with the box's centre, but no deeper than
         * {@link #LAY_DEPTH_SHARE} of its reach, brought into the box, and then where the line to that point
         * enters the box. A bore through the box lays along the bore itself, on the face it meets first; one
         * that passes beside it lays on the nearest face within its reach. The distance to the point is how far
         * the shot must travel to strike the box.
         *
         * @param muzzle the mount's muzzle
         * @param forward its bore, any length
         * @param reachMetres how far its shot travels
         * @return the point, in the same space
         */
        public ModelPoint layOn(ModelPoint muzzle, ModelVector forward, double reachMetres) {
            Objects.requireNonNull(muzzle, "muzzle");
            Objects.requireNonNull(forward, "forward");
            double length = forward.length();
            ModelVector toCentre = centre.minus(muzzle);
            double along = length > 0.0 ? Math.max(0.0, dot(toCentre, forward) / length) : 0.0;
            along = Math.min(along, LAY_DEPTH_SHARE * reachMetres);
            ModelPoint onBore = length > 0.0 ? muzzle.plus(forward.scaled(along / length)) : centre;
            ModelVector local = onBore.minus(centre);
            double x = clamp(dot(local, xAxis), halfExtents.x());
            double y = clamp(dot(local, yAxis), halfExtents.y());
            double z = clamp(dot(local, zAxis), halfExtents.z());
            ModelPoint inside = centre.plus(xAxis.scaled(x)).plus(yAxis.scaled(y)).plus(zAxis.scaled(z));
            return entry(muzzle, inside);
        }

        /** Where the line from a point outside the box to a point on or in it first enters it. */
        private ModelPoint entry(ModelPoint from, ModelPoint to) {
            ModelVector direction = to.minus(from);
            ModelVector offset = from.minus(centre);
            double enter = 0.0;
            double leave = 1.0;
            ModelVector[] axes = {xAxis, yAxis, zAxis};
            double[] halves = {halfExtents.x(), halfExtents.y(), halfExtents.z()};
            for (int axis = 0; axis < 3; axis++) {
                double o = dot(offset, axes[axis]);
                double d = dot(direction, axes[axis]);
                if (Math.abs(d) < 1.0e-12) {
                    if (Math.abs(o) > halves[axis]) {
                        return to;
                    }
                    continue;
                }
                double t1 = (-halves[axis] - o) / d;
                double t2 = (halves[axis] - o) / d;
                enter = Math.max(enter, Math.min(t1, t2));
                leave = Math.min(leave, Math.max(t1, t2));
            }
            return enter <= leave ? from.plus(direction.scaled(enter)) : to;
        }

        private static double dot(ModelVector a, ModelVector b) {
            return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
        }

        private static double clamp(double value, double half) {
            return Math.max(-half, Math.min(half, value));
        }
    }

    public record Candidate(
            ComponentKey key,
            FireMount mount,
            int slot,
            WeaponBank bank,
            ModelPoint muzzle,
            ModelVector forward,
            int arcMilliDegrees,
            double rangeMetres,
            Optional<FireRefusal> blocked) {

        public Candidate {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(mount, "mount");
            Objects.requireNonNull(bank, "bank");
            Objects.requireNonNull(muzzle, "muzzle");
            Objects.requireNonNull(forward, "forward");
            Objects.requireNonNull(blocked, "blocked");
            if (bank.family().mount() != mount) {
                throw new IllegalArgumentException(
                        "a " + bank.family() + " mount is slotted as " + bank.family().mount());
            }
            if (arcMilliDegrees < 0 || !(rangeMetres > 0.0) || forward.length() == 0.0) {
                throw new IllegalArgumentException("a candidate needs an arc, a reach and a facing");
            }
        }

        /** @return whether its round steers to a target, so it cannot fire without one */
        public boolean guided() {
            return mount == FireMount.LAUNCHER;
        }
    }

    /**
     * One shot the plan fires.
     *
     * @param candidate the mount
     * @param aim the line it fires along, ship-local
     * @param target which of a spread press's targets it is laid on (ADR-0106); 0, the designation, otherwise
     */
    public record Shot(Candidate candidate, ModelVector aim, int target) {
        public Shot {
            Objects.requireNonNull(candidate, "candidate");
            Objects.requireNonNull(aim, "aim");
            if (target < 0) {
                throw new IllegalArgumentException("a target index is not negative, got " + target);
            }
        }

        /**
         * A shot at the designation.
         *
         * @param candidate the mount
         * @param aim the line it fires along, ship-local
         */
        public Shot(Candidate candidate, ModelVector aim) {
            this(candidate, aim, 0);
        }
    }

    /**
     * One mount the plan does not fire, and why.
     *
     * @param candidate the mount
     * @param reason why, in a gunner's words
     */
    public record Refusal(Candidate candidate, FireRefusal reason) {
        public Refusal {
            Objects.requireNonNull(candidate, "candidate");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * What one command does.
     *
     * @param shots the mounts it fires, in the order named
     * @param refusals the mounts it does not, in the order named
     * @param traces how many lines it traced, at most {@link #MAXIMUM_FAN_OUT}
     */
    public record Plan(List<Shot> shots, List<Refusal> refusals, int traces) {
        public Plan {
            shots = List.copyOf(Objects.requireNonNull(shots, "shots"));
            refusals = List.copyOf(Objects.requireNonNull(refusals, "refusals"));
        }
    }

    /**
     * Plans one command.
     *
     * @param candidates the mounts the command named, in the order they should be considered
     * @param target where the seat believes its designation is, ship-local; empty when it has none
     * @param requested how the command asked for the mounts to be aimed
     * @param line the own-hull question
     * @return the plan
     */
    public static Plan plan(List<Candidate> candidates, Optional<ModelPoint> target, AimMode requested,
            LineOfFire line) {
        return planAt(candidates, Objects.requireNonNull(target, "target").map(Aim::unmeasured), requested, line);
    }

    /**
     * Plans one command at a target whose hull's reach is known (ADR-0095): a mount that bears but whose
     * shot cannot reach the target's nearest skin is refused {@link FireRefusal#OUT_OF_RANGE}.
     *
     * @param candidates the mounts the command named, in the order they should be considered
     * @param target the designation, ship-local, with its reach; empty when the seat has none
     * @param requested how the command asked for the mounts to be aimed
     * @param line the own-hull question
     * @return the plan
     */
    public static Plan planAt(List<Candidate> candidates, Optional<Aim> target, AimMode requested,
            LineOfFire line) {
        return plan(candidates, target, requested, line, 0);
    }

    /**
     * One target of a spread press (ADR-0106): where it is, and whether a tube may launch at it.
     *
     * @param aim where the seat believes it is, ship-local, with its reach
     * @param tubes whether a tube may launch at it: a round steers by a lock, so a target is offered to the tubes
     *     only when the ship holds one that can guide a round onto it (the designation always is)
     */
    public record SpreadTarget(Aim aim, boolean tubes) {
        public SpreadTarget {
            Objects.requireNonNull(aim, "aim");
        }
    }

    /**
     * {@link AimMode#EVERY_HOSTILE} and {@link AimMode#TRACKED}: one press at a designation and every other target
     * beside it, its fire spread evenly over all of them (ADR-0106, amending ADR-0093). The tubes stay on the
     * designation, as {@link #planSpread} with the designation alone offered to them.
     *
     * @param candidates the mounts a selector named, in slot order
     * @param targets where the seat believes each target is, ship-local: its designation first, then the
     *     others nearest first; empty plans as a designation press with nothing designated
     * @param line the own-hull trace
     * @return the shots at every target together, and each unfired mount's refusal at the first target
     */
    public static Plan planAtEach(List<Candidate> candidates, List<ModelPoint> targets, LineOfFire line) {
        Objects.requireNonNull(targets, "targets");
        return planAtEachAim(candidates, targets.stream().map(Aim::unmeasured).toList(), line);
    }

    /**
     * {@link #planAtEach} at targets whose hulls' reach is known (ADR-0095): a mount out of range of one target
     * is free to fire at another, as one that does not bear on it is.
     *
     * @param candidates the mounts a selector named, in slot order
     * @param targets each target, ship-local, with its reach: the designation first
     * @param line the own-hull trace
     * @return the plan
     */
    public static Plan planAtEachAim(List<Candidate> candidates, List<Aim> targets, LineOfFire line) {
        Objects.requireNonNull(targets, "targets");
        List<SpreadTarget> spread = new ArrayList<>(targets.size());
        for (int index = 0; index < targets.size(); index++) {
            spread.add(new SpreadTarget(targets.get(index), index == 0));
        }
        return planSpread(candidates, spread, line);
    }

    /**
     * Spreads one press over several targets (ADR-0106): every target in reach is under fire, and the guns are
     * shared out as evenly as their arcs allow.
     *
     * <ul>
     *   <li>A <b>gun</b> is an energy mount, a whole phaser strip, or a tube. Each fires at most once.</li>
     *   <li>A gun's <b>choices</b> are the targets it bears on and reaches, with a segment ready to fire; a tube's
     *       are the targets it bears on that are offered to the tubes ({@link SpreadTarget#tubes()}).</li>
     *   <li>The guns with the fewest choices are given a target first, so a gun that can reach only one target
     *       takes it and leaves the guns that reach everything to cover the rest.</li>
     *   <li>Each gun takes, of its choices, the target fewest guns of its kind (energy or tube) are on so far, the
     *       earlier-listed on a tie; a line through its own hull tries its next choice.</li>
     *   <li>Every target shares one {@link #MAXIMUM_FAN_OUT} of traces, so a press still traces at most that
     *       many lines, however many targets it names.</li>
     * </ul>
     *
     * A gun with no choice at all is answered as a designation press at the first target answers it. Each
     * {@link Shot#target()} is the index of the target it was laid on.
     *
     * @param candidates the mounts a selector named, in slot order
     * @param targets the designation first, then the others; empty plans as a designation press with nothing
     *     designated, and one target as a designation press at it
     * @param line the own-hull trace
     * @return the plan
     */
    public static Plan planSpread(List<Candidate> candidates, List<SpreadTarget> targets, LineOfFire line) {
        return planSpread(candidates, targets, line, 0);
    }

    /**
     * {@link #planSpread} with its ties turned (ADR-0106): of the targets fewest guns are on, a gun takes the first at
     * or after {@code rotation}, counting round the list. A press finds only the guns that have cycled since the
     * last one, often a single gun; were ties always to go to the designation, a hull whose guns cycle out of step
     * would put almost every shot on it. Turning the ties with each press shares those lone shots round every
     * target in reach.
     *
     * @param candidates the mounts a selector named, in slot order
     * @param targets the designation first, then the others
     * @param line the own-hull trace
     * @param rotation which target ties go to first; any value, taken modulo the number of targets
     * @return the plan
     */
    public static Plan planSpread(List<Candidate> candidates, List<SpreadTarget> targets, LineOfFire line,
            long rotation) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(line, "line");
        if (targets.isEmpty()) {
            return plan(candidates, Optional.empty(), AimMode.DESIGNATION, line, 0);
        }
        if (targets.size() == 1) {
            return plan(candidates, Optional.of(targets.get(0).aim()), AimMode.DESIGNATION, line, 0);
        }
        Map<Integer, List<Candidate>> strips = strips(candidates);
        Map<Candidate, Integer> slotOf = new IdentityHashMap<>();
        for (int index = 0; index < candidates.size(); index++) {
            slotOf.put(candidates.get(index), index);
        }
        // The guns: each lone mount, and each whole strip once.
        List<List<Candidate>> guns = new ArrayList<>();
        Set<Candidate> grouped = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (int index = 0; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            if (grouped.contains(candidate)) {
                continue;
            }
            List<Candidate> strip = strips.get(index);
            List<Candidate> gun = strip == null ? List.of(candidate) : strip;
            grouped.addAll(gun);
            guns.add(gun);
        }
        List<List<Integer>> choices = new ArrayList<>(guns.size());
        List<Integer> order = new ArrayList<>();
        List<Candidate> unchosen = new ArrayList<>();
        for (int gun = 0; gun < guns.size(); gun++) {
            List<Integer> open = new ArrayList<>();
            for (int target = 0; target < targets.size(); target++) {
                if (canTake(guns.get(gun), targets.get(target))) {
                    open.add(target);
                }
            }
            choices.add(open);
            if (open.isEmpty()) {
                unchosen.addAll(guns.get(gun));
            } else {
                order.add(gun);
            }
        }
        order.sort(java.util.Comparator.comparingInt((Integer gun) -> choices.get(gun).size())
                .thenComparingInt(gun -> slotOf.get(guns.get(gun).get(0))));
        int[] energyOn = new int[targets.size()];
        int[] tubesOn = new int[targets.size()];
        List<Shot> shots = new ArrayList<>();
        List<Refusal> refusals = new ArrayList<>();
        int traces = 0;
        for (int gun : order) {
            List<Candidate> members = guns.get(gun);
            int[] on = members.get(0).guided() ? tubesOn : energyOn;
            List<Integer> ranked = new ArrayList<>(choices.get(gun));
            int first = (int) Math.floorMod(rotation, (long) targets.size());
            ranked.sort(java.util.Comparator.comparingInt((Integer target) -> on[target])
                    .thenComparingInt(target -> Math.floorMod(target - first, targets.size())));
            FireRefusal why = null;
            boolean fired = false;
            int tries = 0;
            for (int target : ranked) {
                // A gun whose own hull is in the way tries one other target, not every one: the fan-out is shared
                // by every gun of the press, and a strip traces each of its segments per target.
                if (tries++ >= MAX_TRIES_PER_GUN) {
                    break;
                }
                if (traces >= MAXIMUM_FAN_OUT) {
                    why = FireRefusal.FAN_OUT_LIMIT;
                    break;
                }
                Aim aim = targets.get(target).aim();
                List<Shot> tried = new ArrayList<>(1);
                List<Refusal> refused = new ArrayList<>(1);
                if (members.size() > 1) {
                    traces = fireStrip(members, aim, line, traces, tried, refused);
                } else {
                    traces = fireOne(members.get(0), aim, line, traces, tried, refused);
                }
                if (!tried.isEmpty()) {
                    Shot shot = tried.get(0);
                    shots.add(new Shot(shot.candidate(), shot.aim(), target));
                    on[target]++;
                    fired = true;
                    break;
                }
                why = refused.isEmpty() ? FireRefusal.OWN_HULL_IN_LINE : refused.get(0).reason();
            }
            if (!fired) {
                refusals.add(new Refusal(members.get(0), why == null ? FireRefusal.FAN_OUT_LIMIT : why));
            }
        }
        if (!targets.get(0).tubes()) {
            // A tube the designation is not offered to (a TRACKED press's designation inside the arming run) and
            // that bears on nothing else is refused as not bearing, as a tube with no lock on a target is.
            for (Candidate candidate : List.copyOf(unchosen)) {
                if (candidate.guided() && candidate.blocked().isEmpty()) {
                    unchosen.remove(candidate);
                    refusals.add(new Refusal(candidate, FireRefusal.NOT_BEARING));
                }
            }
        }
        if (!unchosen.isEmpty()) {
            // No target it can fire at: answered as a designation press at the first target answers it. None of
            // these bears on and reaches it with a mount ready, so this traces nothing.
            Plan rest = plan(unchosen, Optional.of(targets.get(0).aim()), AimMode.DESIGNATION, line, traces);
            refusals.addAll(rest.refusals());
            traces = rest.traces();
        }
        shots.sort(java.util.Comparator.comparingInt(Shot::target)
                .thenComparingInt(shot -> slotOf.get(shot.candidate())));
        refusals.sort(java.util.Comparator.comparingInt(refusal -> slotOf.get(refusal.candidate())));
        return new Plan(shots, refusals, traces);
    }

    /** Whether any mount of one gun is ready, bears on a target and reaches it: whether the target is its choice. */
    private static boolean canTake(List<Candidate> gun, SpreadTarget target) {
        for (Candidate member : gun) {
            if (member.blocked().isPresent()) {
                continue;
            }
            if (member.guided() && !target.tubes()) {
                continue;
            }
            Aim aim = target.aim();
            if (!bears(member.muzzle(), member.forward(), member.arcMilliDegrees(), aim.pointFor(member))) {
                continue;
            }
            if (member.guided() || aim.reaches(member)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fires one lone mount at a target exactly as a designation press would: bearing, reach, fan-out and its own
     * hull checked in that order.
     *
     * @return the traces spent so far, this mount's included
     */
    private static int fireOne(Candidate candidate, Aim aimed, LineOfFire line, int traces, List<Shot> shots,
            List<Refusal> refusals) {
        if (candidate.blocked().isPresent()) {
            refusals.add(new Refusal(candidate, candidate.blocked().orElseThrow()));
            return traces;
        }
        ModelPoint aimPoint = aimed.pointFor(candidate);
        if (!bears(candidate.muzzle(), candidate.forward(), candidate.arcMilliDegrees(), aimPoint)) {
            refusals.add(new Refusal(candidate, FireRefusal.NOT_BEARING));
            return traces;
        }
        if (!candidate.guided() && !aimed.reaches(candidate)) {
            refusals.add(new Refusal(candidate, FireRefusal.OUT_OF_RANGE));
            return traces;
        }
        ModelVector direction = !candidate.guided() && candidate.arcMilliDegrees() > 0
                ? aimPoint.minus(candidate.muzzle())
                : candidate.forward();
        if (traces >= MAXIMUM_FAN_OUT) {
            refusals.add(new Refusal(candidate, FireRefusal.FAN_OUT_LIMIT));
            return traces;
        }
        traces++;
        if (!line.trace(candidate, direction).clear()) {
            refusals.add(new Refusal(candidate, FireRefusal.OWN_HULL_IN_LINE));
            return traces;
        }
        shots.add(new Shot(candidate, direction));
        return traces;
    }

    private static Plan plan(List<Candidate> candidates, Optional<Aim> target, AimMode requested,
            LineOfFire line, int tracesSoFar) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(requested, "requested");
        Objects.requireNonNull(line, "line");
        if (requested == AimMode.EVERY_HOSTILE || requested == AimMode.TRACKED) {
            throw new IllegalArgumentException("a " + requested + " press is planned with planSpread");
        }
        AimMode aim = requested.resolve(target.isPresent());
        List<Shot> shots = new ArrayList<>();
        List<Refusal> refusals = new ArrayList<>();
        int traces = tracesSoFar;
        Map<Integer, List<Candidate>> strips = aim == AimMode.DESIGNATION && target.isPresent()
                ? strips(candidates)
                : Map.of();
        Set<Candidate> planned = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        // ADR-0095 D9: every mount, and every whole strip, is tried in order of how squarely it faces the target,
        // so the fan-out's traces go first to the mounts likeliest to have a clear line, not to whichever strip
        // on the far side of a capital hull happens to hold the lowest slot. The answers are put back in slot
        // order afterwards.
        List<Integer> order = new ArrayList<>(candidates.size());
        for (int index = 0; index < candidates.size(); index++) {
            order.add(index);
        }
        if (aim == AimMode.DESIGNATION && target.isPresent()) {
            double[] facing = new double[candidates.size()];
            for (int index = 0; index < candidates.size(); index++) {
                Candidate each = candidates.get(index);
                ModelVector toward = target.orElseThrow().pointFor(each).minus(each.muzzle());
                facing[index] = toward.length() > 0.0 ? angleMilliDegrees(each.forward(), toward) : 0.0;
            }
            order.sort(java.util.Comparator.comparingDouble(index -> facing[index]));
        }
        Map<Candidate, Integer> slotOf = new IdentityHashMap<>();
        for (int index = 0; index < candidates.size(); index++) {
            slotOf.put(candidates.get(index), index);
        }
        for (int index : order) {
            Candidate candidate = candidates.get(index);
            if (planned.contains(candidate)) {
                continue;
            }
            List<Candidate> strip = strips.get(index);
            if (strip != null) {
                planned.addAll(strip);
                traces = fireStrip(strip, target.orElseThrow(), line, traces, shots, refusals);
                continue;
            }
            if (candidate.blocked().isPresent()) {
                refusals.add(new Refusal(candidate, candidate.blocked().orElseThrow()));
                continue;
            }
            if (target.isEmpty() && (aim == AimMode.DESIGNATION || candidate.guided())) {
                refusals.add(new Refusal(candidate, FireRefusal.NO_DESIGNATION));
                continue;
            }
            ModelVector direction = candidate.forward();
            if (aim == AimMode.DESIGNATION) {
                ModelPoint aimPoint = target.orElseThrow().pointFor(candidate);
                ModelVector toTarget = aimPoint.minus(candidate.muzzle());
                if (!bears(candidate.muzzle(), candidate.forward(), candidate.arcMilliDegrees(), aimPoint)) {
                    refusals.add(new Refusal(candidate, FireRefusal.NOT_BEARING));
                    continue;
                }
                if (!candidate.guided() && !target.orElseThrow().reaches(candidate)) {
                    refusals.add(new Refusal(candidate, FireRefusal.OUT_OF_RANGE));
                    continue;
                }
                // A turreted mount — a phaser array or a beam turret — is laid on the target; a spinal
                // mount and a tube fire along their facing, which the bearing check just put on it.
                if (!candidate.guided() && candidate.arcMilliDegrees() > 0) {
                    direction = toTarget;
                }
            }
            if (traces >= MAXIMUM_FAN_OUT) {
                refusals.add(new Refusal(candidate, FireRefusal.FAN_OUT_LIMIT));
                continue;
            }
            traces++;
            if (!line.trace(candidate, direction).clear()) {
                refusals.add(new Refusal(candidate, FireRefusal.OWN_HULL_IN_LINE));
                continue;
            }
            shots.add(new Shot(candidate, direction));
        }
        shots.sort(java.util.Comparator.comparingInt(shot -> slotOf.get(shot.candidate())));
        refusals.sort(java.util.Comparator.comparingInt(refusal -> slotOf.get(refusal.candidate())));
        return new Plan(shots, refusals, traces);
    }

    /**
     * Fires one strip at a target: its segments tried nearest the target first, the first that is
     * ready, bears and has a clear line firing along the line to it.
     *
     * @return the traces spent so far, this strip's included
     */
    private static int fireStrip(List<Candidate> strip, Aim aimed, LineOfFire line, int traces,
            List<Shot> shots, List<Refusal> refusals) {
        ModelPoint target = aimed.point();
        List<Candidate> nearestFirst = new ArrayList<>(strip);
        nearestFirst.sort(java.util.Comparator.comparingDouble(segment -> target.minus(segment.muzzle()).length()));
        // What stopped the segment that came nearest to firing: bearing but in its own hull's way, then
        // bearing but not ready, then held by the fan-out, then bearing but out of reach, then not bearing.
        FireRefusal why = null;
        int rank = Integer.MAX_VALUE;
        for (Candidate segment : nearestFirst) {
            ModelPoint laid = aimed.pointFor(segment);
            boolean bearing = bears(segment.muzzle(), segment.forward(), segment.arcMilliDegrees(), laid);
            if (!bearing) {
                if (rank > 5) {
                    rank = 5;
                    why = FireRefusal.NOT_BEARING;
                }
                continue;
            }
            if (!aimed.reaches(segment)) {
                if (rank > 4) {
                    rank = 4;
                    why = FireRefusal.OUT_OF_RANGE;
                }
                continue;
            }
            if (segment.blocked().isPresent()) {
                if (rank > 2) {
                    rank = 2;
                    why = segment.blocked().orElseThrow();
                }
                continue;
            }
            if (traces >= MAXIMUM_FAN_OUT) {
                if (rank > 3) {
                    rank = 3;
                    why = FireRefusal.FAN_OUT_LIMIT;
                }
                break;
            }
            traces++;
            ModelVector toTarget = laid.minus(segment.muzzle());
            if (line.trace(segment, toTarget).clear()) {
                shots.add(new Shot(segment, toTarget));
                return traces;
            }
            if (rank > 1) {
                rank = 1;
                why = FireRefusal.OWN_HULL_IN_LINE;
            }
        }
        refusals.add(new Refusal(nearestFirst.get(0), why == null ? FireRefusal.NOT_BEARING : why));
        return traces;
    }

    /**
     * The phaser strips among some candidates: phaser arrays whose cells touch, including across an
     * edge or a corner, and that face the same way, as far as touching carries.
     *
     * @return each strip of two or more segments, its members in the order named, keyed by the index of
     *     every member; a lone array is no strip and has no entry
     */
    static Map<Integer, List<Candidate>> strips(List<Candidate> candidates) {
        int count = candidates.size();
        int[] parent = new int[count];
        Map<Long, Integer> byCell = new HashMap<>();
        for (int index = 0; index < count; index++) {
            parent[index] = index;
            Candidate candidate = candidates.get(index);
            if (candidate.bank().family() == BankFamily.PHASER) {
                byCell.putIfAbsent(cellKey(candidate.muzzle(), 0, 0, 0), index);
            }
        }
        if (byCell.size() < 2) {
            return Map.of();
        }
        for (int index = 0; index < count; index++) {
            Candidate candidate = candidates.get(index);
            if (candidate.bank().family() != BankFamily.PHASER) {
                continue;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        Integer other = byCell.get(cellKey(candidate.muzzle(), dx, dy, dz));
                        if (other != null && other != index && sameFacing(candidate, candidates.get(other))) {
                            union(parent, index, other);
                        }
                    }
                }
            }
        }
        Map<Integer, List<Candidate>> byRoot = new HashMap<>();
        for (int index = 0; index < count; index++) {
            if (candidates.get(index).bank().family() == BankFamily.PHASER) {
                byRoot.computeIfAbsent(find(parent, index), root -> new ArrayList<>()).add(candidates.get(index));
            }
        }
        Map<Integer, List<Candidate>> strips = new HashMap<>();
        for (int index = 0; index < count; index++) {
            if (candidates.get(index).bank().family() != BankFamily.PHASER) {
                continue;
            }
            List<Candidate> members = byRoot.get(find(parent, index));
            if (members.size() > 1) {
                strips.put(index, members);
            }
        }
        return strips;
    }

    private static boolean sameFacing(Candidate a, Candidate b) {
        return a.forward().dot(b.forward()) >= 0.999 * a.forward().length() * b.forward().length();
    }

    private static long cellKey(ModelPoint point, int dx, int dy, int dz) {
        long x = (long) Math.floor(point.x()) + dx + (1L << 20);
        long y = (long) Math.floor(point.y()) + dy + (1L << 20);
        long z = (long) Math.floor(point.z()) + dz + (1L << 20);
        return (x & 0x1F_FFFFL) << 42 | (y & 0x1F_FFFFL) << 21 | (z & 0x1F_FFFFL);
    }

    private static int find(int[] parent, int index) {
        int root = index;
        while (parent[root] != root) {
            root = parent[root];
        }
        while (parent[index] != root) {
            int next = parent[index];
            parent[index] = root;
            index = next;
        }
        return root;
    }

    private static void union(int[] parent, int a, int b) {
        int rootA = find(parent, a);
        int rootB = find(parent, b);
        if (rootA != rootB) {
            parent[Math.max(rootA, rootB)] = Math.min(rootA, rootB);
        }
    }

    /**
     * One energy-weapon mount as a candidate: its bank, arc and reach from its class's tuning, and
     * whether the fire path's own maths would refuse it now.
     *
     * @param record the mount's committed record; must carry a weapon extension
     * @param bank its bank
     * @param slot its W slot, 0 when unknown
     * @return the candidate
     */
    public static Candidate weapon(ComponentRecord record, WeaponBank bank, int slot) {
        Objects.requireNonNull(record, "record");
        WeaponExtension extension = (WeaponExtension) record.extension().orElseThrow(
                () -> new IllegalArgumentException(record.key() + " carries no weapon extension"));
        WeaponTuning tuning = WeaponTuning.forKind(extension.kind(), record.grade());
        Optional<FireRefusal> blocked;
        if (!operational(record.operatingState())) {
            blocked = Optional.of(FireRefusal.INOPERATIVE);
        } else {
            WeaponResult<WeaponState> attempt = WeaponPowerHeatMath.fire(extension.state(), tuning);
            blocked = attempt.isAvailable()
                    ? Optional.empty()
                    : Optional.of(switch (attempt.fault().orElseThrow().code()) {
                        case ON_COOLDOWN -> FireRefusal.COOLDOWN;
                        case INSUFFICIENT_CHARGE -> FireRefusal.NO_CHARGE;
                        case OVERHEATED -> FireRefusal.OVERHEATED;
                        case INOPERATIVE -> FireRefusal.INOPERATIVE;
                        case WEAPON_UNKNOWN -> FireRefusal.MOUNT_UNAVAILABLE;
                        case OUT_OF_ARC -> FireRefusal.OUT_OF_ARC;
                        case OWN_HULL_IN_LINE -> FireRefusal.OWN_HULL_IN_LINE;
                        case CLOAKED -> FireRefusal.CLOAKED;
                        case STEALTH_RECOVERY -> FireRefusal.STEALTH_RECOVERY;
                    });
        }
        return new Candidate(record.key(), FireMount.WEAPON, slot, bank, record.placement().cell().centreInModel(),
                record.placement().forward(), tuning.arcToleranceMilliDegrees(), tuning.maxRangeCells(), blocked);
    }

    /**
     * One launcher as a candidate, with the magazine feeding it: whether the launch path's own checks,
     * in its own order, would refuse it now.
     *
     * @param record the launcher's committed record; must carry a launcher extension
     * @param magazine the magazine feeding it, when one does
     * @param bank its bank
     * @param slot its L slot, 0 when unknown
     * @return the candidate
     */
    public static Candidate launcher(ComponentRecord record, Optional<ComponentRecord> magazine, WeaponBank bank,
            int slot) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(magazine, "magazine");
        LauncherExtension extension = (LauncherExtension) record.extension().orElseThrow(
                () -> new IllegalArgumentException(record.key() + " carries no launcher extension"));
        return new Candidate(record.key(), FireMount.LAUNCHER, slot, bank, record.placement().cell().centreInModel(),
                record.placement().forward(), TUBE_BEARING_DEGREES * 1000, LAUNCH_LINE_METRES,
                launcherBlocked(record, extension, magazine));
    }

    private static Optional<FireRefusal> launcherBlocked(
            ComponentRecord record, LauncherExtension extension, Optional<ComponentRecord> magazine) {
        if (!operational(record.operatingState())) {
            return Optional.of(FireRefusal.INOPERATIVE);
        }
        if (!LauncherTuning.chambers(extension.chamberedKind(), record.grade())) {
            return Optional.of(FireRefusal.REJECTED);
        }
        LauncherTuning tuning = LauncherTuning.forKind(extension.chamberedKind(), record.grade());
        LauncherResult<LauncherState> attempt = LauncherPowerHeatMath.launch(extension.state(), tuning);
        if (!attempt.isAvailable()) {
            return Optional.of(switch (attempt.fault().orElseThrow().code()) {
                case ON_COOLDOWN -> FireRefusal.COOLDOWN;
                case OVERHEATED -> FireRefusal.OVERHEATED;
                case UNPOWERED -> FireRefusal.NO_POWER;
                default -> FireRefusal.INOPERATIVE;
            });
        }
        if (magazine.isEmpty()
                || !(magazine.orElseThrow().extension().orElse(null) instanceof MagazineExtension loaded)) {
            return Optional.of(FireRefusal.NO_MAGAZINE);
        }
        if (!operational(magazine.orElseThrow().operatingState())) {
            return Optional.of(FireRefusal.INOPERATIVE);
        }
        if (!LauncherTuning.chambers(loaded.loadedKind(), record.grade())) {
            return Optional.of(FireRefusal.REJECTED);
        }
        if (loaded.state().roundsLoaded() == 0) {
            return Optional.of(FireRefusal.MAGAZINE_EMPTY);
        }
        return Optional.empty();
    }

    private static boolean operational(ComponentOperatingState state) {
        return state == ComponentOperatingState.OPERATIONAL || state == ComponentOperatingState.DEGRADED;
    }

    /**
     * Whether a mount bears on a point: the line from its muzzle to the point lies within its arc of
     * its facing. The one bearing rule the planner fires by and the readiness report counts by.
     *
     * @param muzzle the mount's cell centre, ship-local
     * @param forward its facing, ship-local
     * @param arcMilliDegrees its arc, in thousandths of a degree
     * @param target the point, ship-local
     * @return true when it bears
     */
    public static boolean bears(ModelPoint muzzle, ModelVector forward, int arcMilliDegrees, ModelPoint target) {
        ModelVector toTarget = target.minus(muzzle);
        return toTarget.length() > 0.0 && angleMilliDegrees(forward, toTarget) <= arcMilliDegrees;
    }

    /**
     * The arc a tube bears within, in thousandths of a degree ({@value #TUBE_BEARING_DEGREES} degrees).
     *
     * @return the arc
     */
    public static int tubeArcMilliDegrees() {
        return TUBE_BEARING_DEGREES * 1000;
    }

    /**
     * The angle between two ship-local directions, in thousandths of a degree: the measure the weapon
     * and launcher systems' own arc checks use.
     *
     * @param a one direction, not zero
     * @param b the other, not zero
     * @return the angle
     */
    public static double angleMilliDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos)))) * 1000.0;
    }
}

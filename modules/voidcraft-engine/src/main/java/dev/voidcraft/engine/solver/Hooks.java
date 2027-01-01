package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The hooks of a group in one part of a step. Where a contact has worn a block of one of two hulls, the two are hooked
 * in each other: while they move apart there, the hook pulls back with the shear strength of the softer block, and with
 * what that leaves over it holds them sideways. In the sums a hook is a patch that is turned round, so it never pulls
 * harder than what stops the two parting.
 */
final class Hooks {

    /** The last work of a block belongs to all the teeth pulling on it together. */
    private static final class Budget {
        final double left;
        double asked;
        double pressed;

        Budget(double left) {
            this.left = left;
        }
    }

    /** One hook that may pull in this part. */
    static final class Pull {

        final Touching pair;
        final Hook hook;
        /** Its number in the sums, where the body whose face was driven in goes first. */
        final int number;
        final Mover driver;
        final Mover taker;
        /** The body whose block tears, that block, and what the two blocks are. */
        final Mover owner;
        final BlockCell cell;
        final int row;
        final int otherRow;
        /** Shear impulse over a full part and work available before it tears free. */
        final double maximum;
        final Budget tooth;
        double request;
        final WorldVector gap;
        final double slack;
        final double force;
        final Budget budget;
        double wanted;
        boolean active;
        private Crossing crossing;
        private double lower;
        private double upper = Double.POSITIVE_INFINITY;
        private double out;
        private double in;
        /** Joules it took in this part, and whether the two stood still there but for what a hold always gives. */
        double joules;
        boolean creeps;

        Pull(Touching pair, Hook hook, int number, Mover driver, boolean driverTears, int row, int otherRow,
                double maximum, Budget tooth, WorldVector gap, double slack, double force, Budget budget) {
            this.pair = pair;
            this.hook = hook;
            this.number = number;
            this.driver = driver;
            this.taker = pair.against(driver);
            this.owner = driverTears ? driver : taker;
            this.cell = hook.of(owner == pair.first());
            this.row = row;
            this.otherRow = otherRow;
            this.maximum = maximum;
            this.tooth = tooth;
            this.gap = gap;
            this.slack = slack;
            this.force = force;
            this.budget = budget;
        }

        /**
         * Slide at a corner can turn the tooth back into the hull. Switching all traction on and off
         * would then give two different answers on alternating rounds. Bracket the impulse at which
         * the tooth just stops withdrawing. A tooth already closing without grip stays free.
         */
        void traction(PushSolve solve) {
            double speed = solve.closing(number);
            double tried = solve.most[number];
            if (!solve.shear[number]) {
                active = speed >= -PushSolve.SOFT;
                return;
            }
            if (speed < -PushSolve.SOFT) {
                if (tried <= lower) {
                    lower = 0;
                    out = 0;
                }
                upper = tried;
                in = -speed;
            } else if (upper == Double.POSITIVE_INFINITY) {
                return;
            } else if (speed > PushSolve.SOFT) {
                if (tried >= upper) {
                    // Other constraints in the group moved the transition.
                    upper = Double.POSITIVE_INFINITY;
                    return;
                }
                lower = tried;
                out = speed;
            } else {
                wanted = Math.min(wanted, tried);
                return;
            }
            // Bisect until a solve with traction lies on each side. Interpolate inside that bracket.
            double share = out == 0 ? 0.5 : Math.min(0.9, Math.max(0.1, out / (out + in)));
            wanted = Math.min(wanted, lower + share * (upper - lower));
            active = wanted > 0;
        }

        /** Records the work and returns the mean speed out of the bite, including sideways slip. */
        double work(PushSolve solve) {
            return work(solve, new double[3], new double[3]);
        }

        double work(PushSolve solve, double[] before, double[] after) {
            solve.apart(number, driver.before, taker.before, before);
            solve.apart(number, driver.after, taker.after, after);
            double parting = 0.0;
            double sliding = 0.0;
            joules = 0.0;
            for (int axis = 0; axis < 3; axis++) {
                double mean = 0.5 * (before[axis] + after[axis]);
                parting += mean * solve.normal[3 * number + axis];
                sliding += mean * mean;
                joules += mean * solve.slide[3 * number + axis];
            }
            joules += solve.push[number] * parting;
            sliding = Math.sqrt(Math.max(0.0, sliding - parting * parting));
            creeps = parting <= PushSolve.SOFT && sliding <= PushSolve.SOFT;
            double speed = parting > 0.0 ? Math.hypot(parting, sliding) : sliding;
            wanted = maximum;
            if (speed > 0) {
                // Solve |gap + distance * direction| = depth for the exit ahead.
                // A point near the rim can still travel a full chord on its way back in.
                double inward = Math.min(0.0, parting);
                // Taking up slack is free along the normal. Sliding during that time still
                // moves the tooth towards the rim. Start the chord where traction begins.
                double free = slack > LOOSE && parting > 0 && force > 0
                        ? Math.min(maximum / force, slack / parting) : 0;
                double projected = 0;
                double squared = 0;
                for (int axis = 0; axis < 3; axis++) {
                    double mean = 0.5 * (before[axis] + after[axis]);
                    double normal = solve.normal[3 * number + axis];
                    double slip = mean - inward * normal;
                    double offset = axis == 0 ? gap.x() : axis == 1 ? gap.y() : gap.z();
                    offset += free * (mean - parting * normal);
                    projected += slip * offset;
                    squared += offset * offset;
                }
                double along = projected / speed;
                double left = hook.depth * hook.depth - squared;
                double distance = left <= 0 ? 0 : Math.sqrt(along * along + left) - along;
                wanted = Math.min(maximum, Math.min(tooth.left, force * distance) / speed);
            }
            // A partially paid press can carry this point past its buried anchor.
            // Only the time after the point reaches the anchor contributes traction.
            if (slack > LOOSE) {
                if (crossing == null) {
                    crossing = new Crossing();
                }
                double available = parting > 0 ? Math.max(0, maximum - force * slack / parting) : 0;
                double delivered = solve.push[number] * solve.push[number];
                for (int axis = 0; axis < 3; axis++) {
                    double side = solve.slide[3 * number + axis];
                    delivered += side * side;
                }
                double tried = solve.most[number];
                double bound = Math.min(tried, Math.sqrt(delivered));
                wanted = Math.min(wanted, crossing.limit(available, tried, bound, parting, maximum, force * slack));
            }
            return speed;
        }
    }

    /**
     * A hook that would stop the ships before reaching its anchor cannot have held for the full step.
     * Interpolate the zero of (full impulse - applied impulse) * mean speed - force * free travel.
     * Keep the signed distance even if the last solve did not cross the gap at all.
     */
    private static final class Crossing {
        private double low;
        private double high = Double.POSITIVE_INFINITY;
        private double over;
        private double under;

        double limit(double available, double tried, double delivered, double speed, double full, double free) {
            if (Math.abs(available - tried) <= Faces.CLOSE * tried) {
                return available;
            }
            if (available < tried) {
                // A soft stop uses only part of the cap. No larger trial can move the anchor closer.
                high = Math.max(available, delivered);
                under = free - (full - high) * speed;
                if (high <= low || under <= 0) {
                    over = 0;
                }
            } else {
                low = tried;
                over = (full - low) * speed - free;
                if (low >= high) {
                    under = 0;
                }
            }
            if (over <= 0 || under <= 0) {
                return available;
            }
            return low + (high - low) * (over / (over + under));
        }
    }

    /** Two blocks can catch on more than one face of the same corner. */
    private record Blocks(BlockCell first, BlockCell second, boolean firstDrives, int face) {
    }

    /** The patch that wore one of two blocks most in this part. */
    private static final class Worn {

        private Patches.Patch patch;
        private double joules;
        /** The middle of the patch and the way it was pushed, in the axes of the body whose face it is. */
        private double[] place;
        private double[] way;
    }

    /** A hook with less than this share of its depth or of its work left is out. */
    private static final double LOOSE = 1e-6;

    private final Giving giving;
    private final Materials materials;
    private final Map<Mover, Map<BlockCell, Budget>> budgets = new HashMap<>();
    /** Initial projected depths on a face that has unpaid travel, for this part only. */
    private final Map<Hook, double[]> startDepths = new HashMap<>();
    private final List<Press> presses = new ArrayList<>();
    private final List<Compression> compression = new ArrayList<>();
    final List<Pull> pulls = new ArrayList<>();
    private final Map<Touching, Map<Blocks, Worn>> worn = new LinkedHashMap<>();

    Hooks(Giving giving) {
        this.giving = giving;
        this.materials = giving.materials;
    }

    private static Mover driver(Touching pair, Hook hook) {
        return hook.firstDrives ? pair.first() : pair.second();
    }

    /** Lets the hooks go whose block is not there any more, because the caller took it or it is on a piece now. */
    static void check(Touching pair) {
        if (pair.contact != null) {
            pair.contact.hooks.removeIf(hook -> gone(pair.first(), hook.of(true))
                    || gone(pair.second(), hook.of(false)));
        }
    }

    private static boolean gone(Mover owner, BlockCell cell) {
        return cell != null && !owner.cells.solid(cell.x(), cell.y(), cell.z());
    }

    /** Test the final poses against the same release conditions as the next solve, without advancing memory. */
    static boolean engaged(Hook original, EngineBody first, EngineBody second, Materials materials) {
        if (!original.holds() || first == null || second == null) {
            return false;
        }
        EngineBody driver = original.firstDrives ? first : second;
        EngineBody taker = original.firstDrives ? second : first;
        BlockCell a = original.of(original.firstDrives);
        BlockCell b = original.of(!original.firstDrives);
        int driving = driver.materialAt(a.x(), a.y(), a.z());
        int caught = taker.materialAt(b.x(), b.y(), b.z());
        if (driving == 0 || caught == 0) {
            return false;
        }
        int row = materials.shear[driving] < materials.shear[caught] ? driving : caught;
        if (remainingWork(original, materials.tear[row]) <= 0) {
            return false;
        }
        Hook copy = original.copy();
        withdrawal(copy, driver, taker, null);
        if (copy.holds()) {
            for (int i = 0; i < 4; i++) {
                if ((copy.clear & (1 << i)) == 0 && copy.gap(i) <= LOOSE) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double remainingWork(Hook hook, double tear) {
        double work = tear * hook.area - hook.taken;
        return work <= LOOSE * tear * hook.area ? 0 : work;
    }

    private static ModelPoint point(double[] at) {
        return new ModelPoint(at[0], at[1], at[2]);
    }

    private static WorldVector[] withdrawal(Hook hook, EngineBody driver, EngineBody taker,
            double[] start) {
        // Measure from the real start poses. Extrapolating back from the free half-step
        // counts part of an outside acceleration even when the hook has cancelled it.
        WorldVector apart = driver.motion().toRegion(point(hook.place))
                .minus(taker.motion().toRegion(point(hook.deepest)));
        WorldVector ahead = driver.motion().rotation().rotate(
                new ModelVector(hook.way[0], hook.way[1], hook.way[2]));
        double along = apart.dot(ahead);
        if (hook.span == null) {
            anchor(hook, driver, taker, hook.area / 12, 0, hook.area / 12);
        }
        Hook.Span span = hook.span;
        WorldVector du = driver.motion().rotation().rotate(span.u())
                .minus(taker.motion().rotation().rotate(span.caughtU()));
        WorldVector dv = driver.motion().rotation().rotate(span.v())
                .minus(taker.motion().rotation().rotate(span.caughtV()));
        if (along > 1.0) {
            // It has gone past the block it was in and did not wear it.
            hook.of(!hook.firstDrives, null);
        }
        // An orphaned tooth may meet the next plate. Retain only the parts that
        // have not withdrawn while the missing end was moving freely.
        WorldVector[] offsets = new WorldVector[4];
        // A tilt can bring one edge back to its anchor while the opposite edge is still inside.
        double[] remaining = hook.slack > 0 ? new double[4] : null;
        for (int point = 0; point < 4; point++) {
            if ((hook.clear & (1 << point)) != 0) {
                continue;
            }
            double a = (point & 1) == 0 ? -1 : 1;
            double b = (point & 2) == 0 ? -1 : 1;
            WorldVector gap = apart.plus(du.scaled(a)).plus(dv.scaled(b));
            if (start != null) {
                start[point] = gap.dot(ahead);
            }
            offsets[point] = gap.minus(ahead.scaled(Math.max(0.0, gap.dot(ahead))));
            if (hook.depth - offsets[point].length() <= LOOSE) {
                hook.clear |= 1 << point;
            } else if (remaining != null) {
                remaining[point] = Math.min(hook.gap(point), Math.max(0, gap.dot(ahead)));
            }
        }
        if (remaining != null) {
            hook.distances(remaining);
        }
        return offsets;
    }

    /** Adds what the hooks of two bodies can pull with in this part, and lets those go that are out or torn out. */
    void add(Touching pair, PushSolve solve, double dt) {
        if (pair.contact != null) {
            pair.contact.hooks.removeIf(hook -> !add(pair, hook, solve, dt));
        }
    }

    /** Returns whether the hook is still in. */
    private boolean add(Touching pair, Hook hook, PushSolve solve, double dt) {
        Mover driver = driver(pair, hook);
        Mover taker = pair.against(driver);
        // Withdrawal is measured in the rotating axes of the driven face. The derivative
        // there is the difference of the two velocities at the caught point. Evaluating
        // at the driver instead adds (spinDriver - spinTaker) cross the current gap.
        // Use that same caught point for both impulses so the total torque is zero.
        double[] at = placed(taker, hook.deepest);
        double[] way = turned(driver, hook.way);
        double[] start = hook.slack > 0 ? new double[4] : null;
        WorldVector[] offsets = withdrawal(hook, driver.body, taker.body, start);
        if (start != null) {
            startDepths.put(hook, start);
        }
        Hook.Span span = hook.span;
        if (!hook.holds() || hook.clear == 15) {
            return hook.clear != 15 && (hook.first != null || hook.second != null);
        }
        int driverRow = row(driver, hook.of(driver == pair.first()));
        int takerRow = row(taker, hook.of(taker == pair.first()));
        boolean driverTears = materials.shear[driverRow] < materials.shear[takerRow];
        int row = driverTears ? driverRow : takerRow;
        double work = remainingWork(hook, materials.tear[row]);
        if (work <= 0) {
            return false;
        }
        Mover owner = driverTears ? driver : taker;
        BlockCell cell = hook.of(owner == pair.first());
        // The block comes off when its own work is used up, also when a crash has taken some of that.
        Budget budget = budgets.computeIfAbsent(owner, missing -> new HashMap<>()).computeIfAbsent(cell,
                missing -> new Budget((1.0 - owner.cells.wearAt(cell.x(), cell.y(), cell.z())) * materials.crush[row]));
        // Each sample pulls only until it has withdrawn, even when the centroid is stationary.
        Budget tooth = new Budget(work);
        double force = materials.shear[row] * hook.area / 4;
        double most = force * dt;
        double[] u = turn(taker, span.caughtU());
        double[] v = turn(taker, span.caughtV());
        for (int point = 0; point < 4; point++) {
            if ((hook.clear & (1 << point)) != 0) {
                continue;
            }
            double a = (point & 1) == 0 ? -1 : 1;
            double b = (point & 2) == 0 ? -1 : 1;
            double x = at[0] + a * u[0] + b * v[0];
            double y = at[1] + a * u[1] + b * v[1];
            double z = at[2] + a * u[2] + b * v[2];
            int number = solve.patch(driver.index, taker.index, -way[0], -way[1], -way[2], most);
            solve.arm(solve.armOne, number, x - driver.centre[0], y - driver.centre[1], z - driver.centre[2]);
            solve.arm(solve.armTwo, number, x - taker.centre[0], y - taker.centre[1], z - taker.centre[2]);
            turning(solve, number, driver, solve.armOne, 0.5 * dt);
            turning(solve, number, taker, solve.armTwo, -0.5 * dt);
            pulls.add(new Pull(pair, hook, number, driver, driverTears, row, driverTears ? takerRow : driverRow,
                    most, tooth, offsets[point], hook.gap(point), force, budget));
        }
        return hook.clear != 15;
    }

    private static double[] turn(Mover driver, ModelVector arm) {
        return turned(driver, new double[] {arm.x(), arm.y(), arm.z()});
    }

    private static ModelVector axis(int axis, double arm) {
        return new ModelVector(axis == 0 ? arm : 0, axis == 1 ? arm : 0, axis == 2 ? arm : 0);
    }

    private static void anchor(Hook hook, EngineBody driver, EngineBody taker, double uu, double uv,
            double vv) {
        int axis = Patches.front(hook.way[0], hook.way[1], hook.way[2]);
        // The columns of the symmetric square root give four equal samples (+/- u +/- v)
        // with the measured patch's second moments, including its orientation.
        double root = Math.sqrt(Math.max(0, uu * vv - uv * uv));
        double scale = Math.sqrt(uu + vv + 2 * root);
        int i = (axis + 1) % 3;
        int j = (axis + 2) % 3;
        ModelVector u = axis(i, (uu + root) / scale).plus(axis(j, uv / scale));
        ModelVector v = axis(i, uv / scale).plus(axis(j, (vv + root) / scale));
        hook.span = new Hook.Span(u, v,
                taker.motion().rotation().unrotate(driver.motion().rotation().rotate(u)),
                taker.motion().rotation().unrotate(driver.motion().rotation().rotate(v)));
        hook.clear = 0;
    }

    static void turning(PushSolve solve, int number, Mover mover, double[] arms, double time) {
        int at = 3 * number;
        double dot = 0.0;
        double speed2 = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            double spin = mover.before[3 + axis];
            dot += spin * arms[at + axis];
            speed2 += spin * spin;
        }
        if (speed2 == 0.0) {
            return;
        }
        // The relative velocity uses the end spin, with the same impulse arm on both sides.
        WorldVector delta = mover.remainingSpin();
        double sign = Math.signum(time);
        solve.lead[at] += sign * (delta.y() * arms[at + 2] - delta.z() * arms[at + 1]);
        solve.lead[at + 1] += sign * (delta.z() * arms[at] - delta.x() * arms[at + 2]);
        solve.lead[at + 2] += sign * (delta.x() * arms[at + 1] - delta.y() * arms[at]);
        // The centres travel at the mean velocity. Solve the corresponding midpoint
        // rotation (I - h [spin]x) v = spin x arm for the end velocity of the arm.
        // A first-order extrapolation alone grows its length on every turn.
        double half = Math.abs(time);
        double weight = time / (1.0 + half * half * speed2);
        for (int axis = 0; axis < 3; axis++) {
            int j = (axis + 1) % 3;
            int k = (axis + 2) % 3;
            double sideways = mover.before[3 + j] * arms[at + k] - mover.before[3 + k] * arms[at + j];
            double inward = mover.before[3 + axis] * dot - arms[at + axis] * speed2;
            solve.lead[at + axis] += weight * (inward - half * speed2 * sideways);
        }
    }

    /** Compression is paid first. Only the work remaining on that same cell can be taken by the teeth. */
    private static final class Compression {
        private final Budget front;
        private final Budget behind;
        private final double left;
        private double work;

        Compression(Patches.Giver giver, Budget front, Budget behind) {
            this.front = front;
            this.behind = behind;
            this.left = (1.0 - giver.wear) * giver.strength.crush();
        }

        void reserve() {
            if (front != null) {
                front.pressed += Math.min(work, left);
            }
            if (behind != null) {
                behind.pressed += Math.max(0, work - left);
            }
            work = 0;
        }
    }

    private record Press(Patches.Patch patch, Compression load, double dt) {
        void reserve(PushSolve solve) {
            int n = patch.number;
            double impulse = solve.push[n];
            if (impulse <= 0 || patch.bears(solve, dt)) {
                return;
            }
            double[] before = solve.apart(n, patch.holder.before, patch.owner.before);
            double[] after = solve.apart(n, patch.holder.after, patch.owner.after);
            double pressed = 0;
            for (int axis = 0; axis < 3; axis++) {
                double mean = 0.5 * (before[axis] + after[axis]);
                pressed += impulse * solve.normal[3 * n + axis] * mean;
            }
            if (patch.giver.foot != null) {
                pressed -= impulse * patch.giver.foot.left() / dt;
            }
            load.work += Math.max(0, pressed);
        }
    }

    /** Find the shared cells once. The work on them is recomputed as the solve converges. */
    void share(Patches patches, double dt) {
        if (pulls.isEmpty()) {
            return;
        }
        Map<Patches.Giver, Compression> loaded = new HashMap<>();
        for (Patches.Giver giver : patches.order) {
            Map<BlockCell, Budget> byCell = budgets.get(giver.owner);
            if (byCell != null && !giver.holds) {
                Budget front = byCell.get(new BlockCell(giver.x, giver.y, giver.z));
                Budget behind = giver.nextRow == 0 ? null
                        : byCell.get(new BlockCell(giver.nextX, giver.nextY, giver.nextZ));
                if (front != null || behind != null) {
                    Compression load = new Compression(giver, front, behind);
                    loaded.put(giver, load);
                    compression.add(load);
                }
            }
        }
        for (Patches.Patch patch : patches.list) {
            Compression load = loaded.get(patch.giver);
            if (load != null) {
                presses.add(new Press(patch, load, dt));
            }
        }
    }

    /**
     * A pull can bring the two to rest before the hook runs out. Use the same mean velocity that
     * pays for the tear. Using the entry speed alone lets them go early when the pull slows them.
     */
    boolean limit(PushSolve solve) {
        boolean again = false;
        for (Pull pull : pulls) {
            pull.tooth.asked = 0.0;
            pull.budget.asked = 0.0;
            pull.budget.pressed = 0.0;
        }
        for (Press press : presses) {
            press.reserve(solve);
        }
        for (Compression load : compression) {
            load.reserve();
        }
        double[] before = new double[3];
        double[] after = new double[3];
        for (Pull pull : pulls) {
            double speed = pull.work(solve, before, after);
            pull.traction(solve);
            pull.request = pull.active ? pull.wanted * speed : 0;
            pull.tooth.asked += pull.request;
            again |= pull.active != solve.shear[pull.number];
        }
        // Each point has a quarter of the shear force. Only points still pulling
        // share the remaining tear work, in proportion to what they can spend.
        for (Pull pull : pulls) {
            double share = pull.tooth.asked > pull.tooth.left ? pull.tooth.left / pull.tooth.asked : 1.0;
            pull.wanted *= share;
            pull.budget.asked += pull.request * share;
        }
        for (Pull pull : pulls) {
            Budget budget = pull.budget;
            double left = Math.max(0, budget.left - budget.pressed);
            double most = budget.asked > left ? pull.wanted * (left / budget.asked) : pull.wanted;
            if (Math.abs(most - solve.most[pull.number]) > Faces.CLOSE * most) {
                solve.most[pull.number] = most;
                again = true;
            }
        }
        return again;
    }

    /** A hook only resists slip while the tooth is still or withdrawing. */
    void hold(PushSolve solve) {
        for (Pull pull : pulls) {
            solve.shear[pull.number] = pull.active;
        }
    }

    private static int row(Mover owner, BlockCell cell) {
        return owner.cells.materialAt(cell.x(), cell.y(), cell.z());
    }

    /** Where a place in a body's axes is, with the body where the contacts are looked for. */
    private static double[] placed(Mover mover, double[] place) {
        double[] at = turned(mover, place);
        for (int axis = 0; axis < 3; axis++) {
            at[axis] += mover.pivot[axis];
        }
        return at;
    }

    private static double[] turned(Mover mover, double[] way) {
        double[] r = mover.r;
        return new double[] {r[0] * way[0] + r[1] * way[1] + r[2] * way[2], r[3] * way[0] + r[4] * way[1]
                + r[5] * way[2], r[6] * way[0] + r[7] * way[1] + r[8] * way[2]};
    }

    /** The other way round: a direction of the region in a body's axes. */
    private static double[] back(Mover mover, double x, double y, double z) {
        double[] r = mover.r;
        return new double[] {r[0] * x + r[3] * y + r[6] * z, r[1] * x + r[4] * y + r[7] * z,
            r[2] * x + r[5] * y + r[8] * z};
    }

    /** Notes a patch that wore a block, by so many joules. Its two blocks are hooked from now on. */
    void worn(Patches.Patch patch, PushSolve solve, double joules) {
        Touching pair = patch.pair;
        if (!(joules > 0.0) || pair.other.ground != null || pair.contact.answer.rule().noShieldContact()
                || giving.holds(pair, patch.holder, patch.holderX, patch.holderY, patch.holderZ)) {
            return;
        }
        Mover holder = patch.holder;
        int at = 3 * patch.number;
        double[] way = back(holder, solve.normal[at], solve.normal[at + 1], solve.normal[at + 2]);
        Worn most = worn.computeIfAbsent(pair, missing -> new LinkedHashMap<>())
                .computeIfAbsent(blocks(patch, Hook.face(way)), missing -> new Worn());
        if (joules > most.joules) {
            most.joules = joules;
            most.patch = patch;
            most.place = back(holder, patch.biteX - holder.pivot[0], patch.biteY - holder.pivot[1],
                    patch.biteZ - holder.pivot[2]);
            most.way = way;
        }
    }

    private static Blocks blocks(Patches.Patch patch, int face) {
        BlockCell holder = new BlockCell(patch.holderX, patch.holderY, patch.holderZ);
        BlockCell giver = new BlockCell(patch.giver.x, patch.giver.y, patch.giver.z);
        return patch.holder == patch.pair.first() ? new Blocks(holder, giver, true, face)
                : new Blocks(giver, holder, false, face);
    }

    /**
     * Hooks the blocks that were worn in this part, now that the bodies have moved. Two blocks that are hooked already
     * are so again, deeper. An unbacked tooth has to make a fresh bite.
     */
    void hook() {
        worn.forEach((pair, wears) -> {
            Map<Blocks, Hook> known = new HashMap<>();
            for (Hook hook : pair.contact.hooks) {
                if (hook.holds()) {
                    known.put(new Blocks(hook.first, hook.second, hook.firstDrives, Hook.face(hook.way)), hook);
                }
            }
            Free free = null;
            for (Map.Entry<Blocks, Worn> wear : wears.entrySet()) {
                Blocks blocks = wear.getKey();
                Hook hook = known.remove(blocks);
                if (hook == null) {
                    // Reversing which block gives does not create a fresh bite at the same interface.
                    Worn spot = wear.getValue();
                    double[] way = turned(spot.patch.holder, spot.way);
                    double[] reverse = back(spot.patch.owner, -way[0], -way[1], -way[2]);
                    hook = known.remove(new Blocks(blocks.first(), blocks.second(), !blocks.firstDrives(),
                            Hook.face(reverse)));
                }
                if (hook == null) {
                    if (free == null) {
                        free = new Free(pair);
                    }
                    hook = free.take(blocks);
                    if (hook == null) {
                        hook = new Hook();
                        pair.contact.hooks.add(hook);
                    } else {
                        // A continuous backing plate already received its bite in lost().
                        // This tooth crossed a gap. Its old depth and the work booked against
                        // the missing plate do not belong to the contact it has just made.
                        hook.place = null;
                        hook.taken = 0;
                    }
                    hook.first = blocks.first();
                    hook.second = blocks.second();
                }
                drive(hook, wear.getValue());
            }
            pair.contact.hooks.changed();
        });
        worn.clear();
    }

    /** Only orphaned teeth can move to another plate. An intact bite can pull long after pressure ends. */
    private static final class Free {

        private final HookList.ByBlock firsts;
        private final HookList.ByBlock seconds;

        Free(Touching pair) {
            HookList.number(pair.contact.hooks);
            List<Hook> free = pair.contact.hooks.stream().filter(hook -> !hook.holds()).toList();
            firsts = new HookList.ByBlock(true, free);
            seconds = new HookList.ByBlock(false, free);
        }

        /** Takes the deepest of the hooks one of two blocks has, the first of equal ones, or gives null. */
        Hook take(Blocks blocks) {
            Hook best = deepest(firsts.of(blocks.first()), null);
            best = deepest(seconds.of(blocks.second()), best);
            if (best != null) {
                firsts.remove(best);
                seconds.remove(best);
            }
            return best;
        }

        private static Hook deepest(List<Hook> hooks, Hook before) {
            Hook best = before;
            for (Hook hook : hooks) {
                if (best == null || hook.depth > best.depth || hook.depth == best.depth && hook.order < best.order) {
                    best = hook;
                }
            }
            return best;
        }
    }

    /**
     * A turning plate can withdraw at its centre but keep driving a corner in. Project the new
     * contact onto the arms stored on both hulls when the first patch was struck.
     */
    private static ModelVector corner(Hook.Span span, ModelVector delta) {
        ModelVector area = span.u().cross(span.v());
        double square = area.dot(area);
        if (!(square > 0)) {
            return ModelVector.ZERO;
        }
        double u = delta.cross(span.v()).dot(area) / square;
        double v = span.u().cross(delta).dot(area) / square;
        return span.caughtU().scaled(u).plus(span.caughtV().scaled(v));
    }

    /** A new press pays for travel at the four corners, keeping the part already paid for at each one. */
    private void unpaid(Hook hook, double advance, ModelVector inward, double paid) {
        double[] start = startDepths.get(hook);
        double[] gaps = new double[4];
        double u = hook.span.caughtU().dot(inward);
        double v = hook.span.caughtV().dot(inward);
        for (int i = 0; i < 4; i++) {
            if ((hook.clear & (1 << i)) == 0) {
                double end = advance + ((i & 1) == 0 ? u : -u) + ((i & 2) == 0 ? v : -v);
                double travel = start == null ? end : Math.min(end, hook.gap(i) + Math.max(0, end - start[i]));
                gaps[i] = Math.max(0, travel - paid);
            }
        }
        hook.distances(gaps);
    }

    /** A pivot can advance one edge while the opposite edge is still buried in its old dent. */
    private static boolean withdrawingEdge(Hook hook, Mover driver, Mover taker) {
        Hook end = hook.copy();
        double[] travel = new double[4];
        withdrawal(end, driver.body, taker.body, travel);
        for (int i = 0; i < travel.length; i++) {
            if ((end.clear & (1 << i)) == 0 && travel[i] <= 0.0) {
                return true;
            }
        }
        return false;
    }

    /** Hooks two blocks where they lie now. */
    private void drive(Hook hook, Worn wear) {
        Patches.Patch patch = wear.patch;
        Touching pair = patch.pair;
        // A block that takes all its crush work is one block shorter.
        double pressure = materials.push[patch.giver.row];
        double depth = wear.joules / (pressure * patch.face);
        double volume = hook.depth * hook.area + wear.joules / pressure;
        double gap = 0;
        ModelVector carried = null;
        if (hook.place != null) {
            Mover driver = driver(pair, hook);
            WorldVector further = now(driver, hook.place).minus(now(pair.against(driver), hook.deepest));
            WorldVector normal = driver.body.motion().rotation().rotate(
                    new ModelVector(hook.way[0], hook.way[1], hook.way[2]));
            double advance = further.dot(normal);
            if (hook.span != null) {
                ModelVector inward = pair.against(driver).body.motion().rotation().unrotate(normal);
                double spread = Math.abs(hook.span.caughtU().dot(inward))
                        + Math.abs(hook.span.caughtV().dot(inward));
                if (advance > 0) {
                    // The middle is going in. A retreating edge still has to keep its own gap.
                    // Moving its centroid to the new pressure patch would erase sideways withdrawal.
                    // Spread this press's work over the retained area, up to the actual advance.
                    // Returning to full contact cannot make the previous gap free to embed.
                    double area = Math.max(hook.area, patch.face);
                    double paid = wear.joules / (materials.push[patch.giver.row] * area);
                    if (advance + spread > paid || hook.slack > 0.0) {
                        unpaid(hook, advance, inward, paid);
                    }
                    advance = Math.min(advance, paid);
                    hook.depth += advance;
                    // A narrow initial dent and a wider press have different depths. Keep the old
                    // anchors and represent the paid volume at the deepest point, up to the face area.
                    if (patch.face > hook.area && hook.depth > 0) {
                        hook.area = Math.min(patch.face, volume / hook.depth);
                    }
                    hook.deepest = new double[] {hook.deepest[0] + advance * inward.x(),
                            hook.deepest[1] + advance * inward.y(), hook.deepest[2] + advance * inward.z()};
                    return;
                }
                if (driver == patch.holder) {
                    if (advance + spread > 0 && withdrawingEdge(hook, driver, pair.against(driver))) {
                        // Keep the old four points until the retreating edge clears. A fresh
                        // centroid would assign the advancing corner's slack to both edges.
                        double area = Math.max(hook.area, patch.face);
                        unpaid(hook, advance, inward, wear.joules / (pressure * area));
                        if (patch.face > hook.area && hook.depth > 0) {
                            hook.area = Math.min(patch.face, volume / hook.depth);
                        }
                        return;
                    }
                    ModelVector delta = point(wear.place).minus(point(hook.place));
                    ModelVector shift = corner(hook.span, delta);
                    advance -= shift.dot(inward);
                    // Follow the same point in the caught plate. Starting from its current world
                    // position instead would forgive all the sideways travel since the first bite.
                    if (advance > 0) {
                        gap = Math.max(0, advance - depth);
                        advance = Math.min(advance, depth);
                        carried = new ModelVector(hook.deepest[0], hook.deepest[1], hook.deepest[2])
                                .plus(shift).plus(inward.scaled(advance));
                    }
                }
            }
            // Only a deeper bite can move the anchors. A smaller recontact while withdrawing
            // cannot erase the embedded face or undo its sideways slip.
            if (advance <= 0 && hook.depth + advance >= depth) {
                // More of the plate can take load without a deeper tooth. Moving the old anchors
                // to that wider face would forgive the distance already withdrawn across it.
                if (patch.face > hook.area && hook.depth > 0) {
                    hook.area = Math.min(patch.face, volume / hook.depth);
                }
                return;
            }
            depth = Math.max(depth, hook.depth + advance);
        }
        hook.depth = depth;
        hook.uniform(gap);
        // A new footprint can extend far beyond the original dent. Its extra area did not
        // inherit the old depth for free when a corner moved in while the centre withdrew.
        hook.area = hook.place == null || depth <= 0 ? patch.face : Math.min(patch.face, volume / depth);
        hook.firstDrives = patch.holder == pair.first();
        hook.place = wear.place;
        hook.way = wear.way;
        BodyMotion taker = patch.giver.owner.body.motion();
        ModelVector deepest = carried != null ? carried
                : taker.rotation().unrotate(now(patch.holder, wear.place).minus(taker.pivot()));
        hook.deepest = new double[] {deepest.x(), deepest.y(), deepest.z()};
        anchor(hook, patch.holder.body, patch.giver.owner.body, patch.uu, patch.uv, patch.vv);
    }

    private static WorldPoint now(Mover mover, double[] place) {
        return mover.body.motion().toRegion(point(place));
    }

    /**
     * A block is gone. What was hooked in it is so in the block behind it from now on, the way it was driven in. When
     * there is none the hook holds nothing until its block meets the next one.
     */
    static void lost(List<Touching> pairs, Mover owner, BlockCell cell) {
        for (Touching pair : pairs) {
            if (pair.contact != null && !pair.contact.hooks.isEmpty() && (pair.one == owner || pair.other == owner)) {
                pair.contact.hooks.lost(owner == pair.first(), cell, hook ->
                        behind(owner, cell, driver(pair, hook), hook.way), (a, b) -> reversed(pair, a, b),
                        (front, back) -> joinDepth(pair, owner, front, back));
            }
        }
    }

    /** The same face may already have started crushing the backing plate before the front one came away. */
    private static void joinDepth(Touching pair, Mover owner, Hook front, Hook back) {
        Mover driver = driver(pair, front);
        if (driver == owner || front.firstDrives != back.firstDrives || back.depth == 0) {
            return;
        }
        // The final motion of this step came after the last withdrawal check. A backing
        // plate already pulled clear cannot pay off the gap in front when that plate breaks.
        refresh(front, driver.body, owner.body);
        refresh(back, driver.body, owner.body);
        double spent = front.taken;
        front.taken += back.taken * Math.min(1, front.area / back.area);
        back.taken += spent * Math.min(1, back.area / front.area);
        // HookList keeps whichever geometry is deeper after this transfer, in either order.
        if ((front.clear | back.clear) != 0 && sameSamples(front, back)) {
            front.clear |= back.clear;
            back.clear = front.clear;
        }
        if (back.clear == 15 || front.clear == 15) {
            return;
        }
        // Only fill unpaid travel, and only with the depth actually paid for on the continuing face.
        WorldVector normal = driver.body.motion().rotation().rotate(
                new ModelVector(front.way[0], front.way[1], front.way[2]));
        double gap = now(driver, front.place).minus(now(owner, front.deepest)).dot(normal);
        // The driver may have advanced on the backing plate alone since the last press on the front.
        double paid = Math.min(gap, back.depth * Math.min(1, back.area / front.area));
        if (paid > 0) {
            ModelVector inward = owner.body.motion().rotation().unrotate(normal);
            double[] left = new double[4];
            for (int i = 0; i < 4; i++) {
                left[i] = Math.max(0, front.gap(i) - paid);
            }
            front.distances(left);
            front.depth += paid;
            front.deepest = new double[] {front.deepest[0] + paid * inward.x(),
                    front.deepest[1] + paid * inward.y(), front.deepest[2] + paid * inward.z()};
        }
    }

    private static void refresh(Hook hook, EngineBody driver, EngineBody taker) {
        // Avoid changing the block index while HookList is iterating over it.
        Hook copy = hook.copy();
        withdrawal(copy, driver, taker, null);
        hook.span = copy.span;
        hook.clear = copy.holds() ? copy.clear : 15;
    }

    private static boolean sameSamples(Hook front, Hook back) {
        if (front.span == null || back.span == null) {
            return false;
        }
        return point(front.place).minus(point(back.place)).length() <= LOOSE
                && front.span.u().minus(back.span.u()).length() <= LOOSE
                && front.span.v().minus(back.span.v()).length() <= LOOSE;
    }

    /** A change of driver reverses the normal and changes the frame in which it is stored. */
    private static boolean reversed(Touching pair, Hook a, Hook b) {
        WorldVector normal = driver(pair, a).body.motion().rotation()
                .rotate(new ModelVector(a.way[0], a.way[1], a.way[2]));
        ModelVector other = driver(pair, b).body.motion().rotation().unrotate(normal.scaled(-1));
        return Hook.face(new double[] {other.x(), other.y(), other.z()}) == Hook.face(b.way);
    }

    private static BlockCell behind(Mover owner, BlockCell cell, Mover driver, double[] way) {
        WorldVector ahead = driver.body.motion().rotation().rotate(new ModelVector(way[0], way[1], way[2]));
        ModelVector in = owner.body.motion().rotation().unrotate(owner == driver ? ahead.scaled(-1.0) : ahead);
        int axis = Patches.front(in.x(), in.y(), in.z());
        double along = axis == 0 ? in.x() : axis == 1 ? in.y() : in.z();
        int side = along > 0.0 ? 1 : -1;
        BlockCell next = new BlockCell(cell.x() + (axis == 0 ? side : 0), cell.y() + (axis == 1 ? side : 0),
                cell.z() + (axis == 2 ? side : 0));
        return gone(owner, next) ? null : next;
    }
}

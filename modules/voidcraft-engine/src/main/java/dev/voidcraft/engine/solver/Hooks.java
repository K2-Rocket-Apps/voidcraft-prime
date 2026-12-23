package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The hooks of a group in one part of a step. Where a contact has worn a block of one of two hulls, the two are hooked
 * in each other: while they move apart there, the hook pulls back with the shear strength of the softer block, and with
 * what that leaves over it holds them sideways. In the sums a hook is a patch that is turned round, so it never pulls
 * harder than what stops the two parting.
 */
final class Hooks {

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
        /** Joules it took in this part, and whether the two stood still there but for what a hold always gives. */
        double joules;
        boolean creeps;

        Pull(Touching pair, Hook hook, int number, Mover driver, boolean driverTears, int row, int otherRow) {
            this.pair = pair;
            this.hook = hook;
            this.number = number;
            this.driver = driver;
            this.taker = pair.against(driver);
            this.owner = driverTears ? driver : taker;
            this.cell = hook.of(owner == pair.first());
            this.row = row;
            this.otherRow = otherRow;
        }

        /** Works out what it took: its newton seconds times how fast the two came apart there on average. */
        void work(PushSolve solve) {
            double[] before = solve.apart(number, driver.before, taker.before);
            double[] after = solve.apart(number, driver.after, taker.after);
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
        }
    }

    /** Two blocks of two bodies that are pressed together, the one of the first body of the contact first. */
    private record Blocks(BlockCell first, BlockCell second) {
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
        double[] at = placed(driver, hook.place);
        double[] deepest = placed(taker, hook.deepest);
        double[] way = turned(driver, hook.way);
        double[] apart = new double[3];
        double along = 0.0;
        double closing = 0.0;
        double fast = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            double speed = speed(driver, axis, at);
            // The bodies are looked at half way through this part, and what counts is where they are at its start.
            apart[axis] = at[axis] - deepest[axis] - 0.5 * dt * (speed - speed(taker, axis, deepest));
            along += apart[axis] * way[axis];
            double against = speed - speed(taker, axis, at);
            closing += against * way[axis];
            fast += against * against;
        }
        // How fast the place moves out: all of its speed but what goes deeper in.
        fast = Math.sqrt(Math.max(0.0, fast - (closing > 0.0 ? closing * closing : 0.0)));
        double out = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            double by = apart[axis] - Math.max(0.0, along) * way[axis];
            out += by * by;
        }
        double left = hook.depth - Math.sqrt(out);
        if (left <= LOOSE) {
            return false;
        }
        if (along > 1.0) {
            // It has gone past the block it was in and did not wear it.
            hook.of(taker == pair.first(), null);
        }
        if (!hook.holds()) {
            return hook.first != null || hook.second != null;
        }
        int driverRow = row(driver, hook.of(driver == pair.first()));
        int takerRow = row(taker, hook.of(taker == pair.first()));
        boolean driverTears = materials.shear[driverRow] < materials.shear[takerRow];
        int row = driverTears ? driverRow : takerRow;
        double work = materials.tear[row] * hook.area - hook.taken;
        if (work <= LOOSE * materials.tear[row] * hook.area) {
            return false;
        }
        Mover owner = driverTears ? driver : taker;
        BlockCell cell = hook.of(owner == pair.first());
        // The block comes off when its own work is used up, also when a crash has taken some of that.
        work = Math.min(work, (1.0 - owner.cells.wearAt(cell.x(), cell.y(), cell.z())) * materials.crush[row]);
        double most = materials.shear[row] * hook.area * dt;
        if (fast > 0.0) {
            // It lets go in this part, so it pulls for a share of it only.
            most *= Math.min(1.0, Math.min(left / (fast * dt), work / (most * fast)));
        }
        int number = solve.patch(driver.index, taker.index, -way[0], -way[1], -way[2], most);
        solve.arm(solve.armOne, number, at[0] - driver.centre[0], at[1] - driver.centre[1], at[2] - driver.centre[2]);
        solve.arm(solve.armTwo, number, at[0] - taker.centre[0], at[1] - taker.centre[1], at[2] - taker.centre[2]);
        pulls.add(new Pull(pair, hook, number, driver, driverTears, row, driverTears ? takerRow : driverRow));
        return true;
    }

    /** What a hook has left holds the two back sideways, but not while they close there. */
    void hold(PushSolve solve) {
        for (Pull pull : pulls) {
            double most = solve.most[pull.number];
            double push = solve.push[pull.number];
            solve.mostSlide[pull.number] = solve.closing(pull.number) < -PushSolve.SOFT ? 0.0
                    : Math.sqrt(Math.max(0.0, most * most - push * push));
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

    private static double speed(Mover mover, int axis, double[] at) {
        return Patches.speed(mover, axis, at[0], at[1], at[2]);
    }

    /** Notes a patch that wore a block, by so many joules. Its two blocks are hooked from now on. */
    void worn(Patches.Patch patch, PushSolve solve, double joules) {
        Touching pair = patch.pair;
        if (!(joules > 0.0) || pair.other.ground != null || pair.contact.answer.rule().noShieldContact()
                || giving.holds(pair, patch.holder, patch.holderX, patch.holderY, patch.holderZ)) {
            return;
        }
        Worn most = worn.computeIfAbsent(pair, missing -> new LinkedHashMap<>()).computeIfAbsent(blocks(patch),
                missing -> new Worn());
        if (joules > most.joules) {
            Mover holder = patch.holder;
            int at = 3 * patch.number;
            most.joules = joules;
            most.patch = patch;
            most.place = back(holder, patch.x - holder.pivot[0], patch.y - holder.pivot[1], patch.z - holder.pivot[2]);
            most.way = back(holder, solve.normal[at], solve.normal[at + 1], solve.normal[at + 2]);
        }
    }

    private static Blocks blocks(Patches.Patch patch) {
        BlockCell holder = new BlockCell(patch.holderX, patch.holderY, patch.holderZ);
        BlockCell giver = new BlockCell(patch.giver.x, patch.giver.y, patch.giver.z);
        return patch.holder == patch.pair.first() ? new Blocks(holder, giver) : new Blocks(giver, holder);
    }

    /**
     * Hooks the blocks that were worn in this part, now that the bodies have moved. Two blocks that are hooked already
     * are so again, deeper. A block that has gone on from the one it was hooked in takes its hook along.
     */
    void hook(List<Patches.Patch> patches) {
        worn.forEach((pair, wears) -> {
            Map<Blocks, Hook> known = new HashMap<>();
            for (Hook hook : pair.contact.hooks) {
                known.put(new Blocks(hook.of(true), hook.of(false)), hook);
            }
            List<Hook> free = null;
            for (Map.Entry<Blocks, Worn> wear : wears.entrySet()) {
                Blocks blocks = wear.getKey();
                Hook hook = known.get(blocks);
                if (hook == null) {
                    if (free == null) {
                        free = free(pair, patches);
                    }
                    hook = take(free, blocks);
                    if (hook == null) {
                        hook = new Hook();
                        pair.contact.hooks.add(hook);
                    }
                    hook.first = blocks.first();
                    hook.second = blocks.second();
                }
                drive(hook, wear.getValue());
            }
        });
        worn.clear();
    }

    /** The hooks of two bodies whose two blocks are not pressed together any more. */
    private static List<Hook> free(Touching pair, List<Patches.Patch> patches) {
        Set<Blocks> pressed = new HashSet<>();
        for (Patches.Patch patch : patches) {
            if (patch.pair == pair) {
                pressed.add(blocks(patch));
            }
        }
        List<Hook> free = new ArrayList<>(pair.contact.hooks);
        free.removeIf(hook -> pressed.contains(new Blocks(hook.of(true), hook.of(false))));
        return free;
    }

    /** Takes the deepest of the free hooks one of two blocks has, or gives null. */
    private static Hook take(List<Hook> free, Blocks blocks) {
        Hook best = null;
        for (Hook hook : free) {
            if ((blocks.first().equals(hook.first) || blocks.second().equals(hook.second))
                    && (best == null || hook.depth > best.depth)) {
                best = hook;
            }
        }
        free.remove(best);
        return best;
    }

    /** Hooks two blocks where they lie now. */
    private void drive(Hook hook, Worn wear) {
        Patches.Patch patch = wear.patch;
        Touching pair = patch.pair;
        // A block that takes all its crush work is one block shorter.
        double depth = wear.joules / (materials.push[patch.giver.row] * patch.face);
        if (hook.place != null) {
            Mover driver = driver(pair, hook);
            WorldVector further = now(driver, hook.place).minus(now(pair.against(driver), hook.deepest));
            depth = Math.max(depth, hook.depth + further.dot(driver.body.motion().rotation().rotate(
                    new ModelVector(hook.way[0], hook.way[1], hook.way[2]))));
        }
        hook.depth = depth;
        hook.area = patch.face;
        hook.firstDrives = patch.holder == pair.first();
        hook.place = wear.place;
        hook.way = wear.way;
        BodyMotion taker = patch.giver.owner.body.motion();
        ModelVector deepest = taker.rotation().unrotate(now(patch.holder, wear.place).minus(taker.pivot()));
        hook.deepest = new double[] {deepest.x(), deepest.y(), deepest.z()};
    }

    private static WorldPoint now(Mover mover, double[] place) {
        return mover.body.motion().toRegion(new ModelPoint(place[0], place[1], place[2]));
    }

    /**
     * A block is gone. What was hooked in it is so in the block behind it from now on, the way it was driven in. When
     * there is none the hook holds nothing until its block meets the next one.
     */
    static void lost(List<Touching> pairs, Mover owner, BlockCell cell) {
        for (Touching pair : pairs) {
            if (pair.contact != null && !pair.contact.hooks.isEmpty() && (pair.one == owner || pair.other == owner)) {
                lost(pair, owner, cell);
            }
        }
    }

    private static void lost(Touching pair, Mover owner, BlockCell cell) {
        boolean first = owner == pair.first();
        List<Hook> hooks = pair.contact.hooks;
        for (int at = 0; at < hooks.size(); at++) {
            Hook hook = hooks.get(at);
            if (cell.equals(hook.of(first))) {
                BlockCell next = behind(owner, cell, driver(pair, hook), hook.way);
                hook.of(first, next);
                boolean known = hook.first == null && hook.second == null;
                for (Hook other : hooks) {
                    if (other != hook && hook.holds() && hook.first.equals(other.first)
                            && hook.second.equals(other.second)) {
                        other.depth = Math.max(other.depth, hook.depth);
                        known = true;
                    }
                }
                if (known) {
                    hooks.remove(at--);
                }
            }
        }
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

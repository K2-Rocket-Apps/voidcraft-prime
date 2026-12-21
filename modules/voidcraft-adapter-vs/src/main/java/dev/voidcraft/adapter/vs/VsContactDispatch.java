package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.ForceWindow;
import dev.voidcraft.adapter.vs.contact.HostLoads;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.world.PhysLevel;

/** Physics thread only. One isolated survey in one dispatch, in the survey's order. */
final class VsContactDispatch implements AutoCloseable {
    private final PhysLevel level;
    private final String dimension;
    private final long step;
    private final LongSupplier current;
    private final Map<Long, ShipHandle> survey;
    private final LongFunction<ShipHandle> live;
    private ForceWindow window;
    private boolean closed;
    private Runnable completion;

    // The first claimed and first released intervals can both change
    // ownership during submit. Read the confirmed filters only afterward.
    void afterReaction(Runnable observer) {
        if (closed || window != null || completion != null)
            throw new IllegalStateException("late or duplicate dispatch observer");
        completion = java.util.Objects.requireNonNull(observer);
    }

    // VS visits multiple dimensions before draining a batch. A global
    // firing counter would expire the previous dimension prematurely.
    static VsContactDispatch at(PhysLevel level, DimensionKey key, Map<DimensionKey, Long> steps,
            long step, Map<Long, ShipHandle> survey, LongFunction<ShipHandle> live) {
        return new VsContactDispatch(level, step, () -> steps.getOrDefault(key, 0L), survey, live);
    }

    private VsContactDispatch(PhysLevel level, long step, LongSupplier current,
            Map<Long, ShipHandle> survey, LongFunction<ShipHandle> live) {
        this.level = level;
        dimension = level.getDimension();
        this.step = step;
        this.current = current;
        // The structural survey may predate this callback by several
        // server ticks. Never adopt a new incarnation from the live map.
        this.survey = Map.copyOf(survey);
        this.live = live;
    }

    @FunctionalInterface
    interface PairStep {
        boolean run(PhysLevel level, long step, PhysShip left, PhysShip right, HostLoads a, HostLoads b);
    }

    // Preserve survey order even when VS drains the higher id first. Check
    // the structural owner's identities against this dispatch before arming.
    boolean armPair(VsContactFilters.Pair pair, long leftId, PairStep solve, Runnable rejected) {
        return armPair(pair, leftId, solve, rejected, () -> {});
    }

    boolean armPair(VsContactFilters.Pair pair, long leftId, PairStep solve, Runnable rejected, Runnable drained) {
        if (closed || pair.second() == null || !dimension.equals(pair.dimension())
                || !pair.first().equals(survey.get(pair.firstId()))
                || !pair.second().equals(survey.get(pair.secondId()))
                || leftId != pair.firstId() && leftId != pair.secondId()) return false;
        long rightId = leftId == pair.firstId() ? pair.secondId() : pair.firstId();
        var left = level.getShipById(leftId);
        var right = level.getShipById(rightId);
        return left != null && right != null && left.getId() == leftId && right.getId() == rightId
                && arm(left, right, (a, b) -> solve.run(level, step, left, right, a, b), rejected, drained);
    }

    boolean arm(PhysShip first, PhysShip second, BiPredicate<HostLoads, HostLoads> submit, Runnable rejected) {
        return second != null && arm(first, second, submit, rejected, () -> {});
    }

    @FunctionalInterface
    interface GroundStep {
        boolean run(PhysLevel level, long step, PhysShip hull, HostLoads loads);
    }

    // A ray can hit another vessel. Only a separately published dimension
    // binding can authorize the static endpoint. Re-read it at the actual
    // queue drain, just as for a dynamic body's incarnation.
    boolean armGround(VsContactFilters.Pair pair, Function<String, Long> groundId,
            GroundStep solve, Runnable rejected, Runnable drained) {
        if (closed || pair.second() != null || !dimension.equals(pair.dimension())
                || !pair.first().equals(survey.get(pair.firstId())) || !registered(pair, groundId)) return false;
        var hull = level.getShipById(pair.firstId());
        return hull != null && hull.getId() == pair.firstId()
                && arm(hull, null, (loads, ignored) -> registered(pair, groundId)
                        && solve.run(level, step, hull, loads), rejected, drained);
    }

    private boolean registered(VsContactFilters.Pair pair, Function<String, Long> groundId) {
        Long id = groundId.apply(dimension);
        return id != null && id == pair.secondId() && live.apply(id) == null;
    }

    private boolean arm(PhysShip first, PhysShip second, BiPredicate<HostLoads, HostLoads> submit,
            Runnable rejected, Runnable drained) {
        if (closed || window != null || !(first instanceof ForceWindow.Body left)
                || second != null && !(second instanceof ForceWindow.Body)
                || survey.size() != (second == null ? 1 : 2)) return false;
        var a = new Binding(first, first.getId(), survey.get(first.getId()));
        var b = second == null ? null : new Binding(second, second.getId(), survey.get(second.getId()));
        if (!valid(a, b)) return false;
        window = ForceWindow.arm(left, (ForceWindow.Body) second, () -> valid(a, b), submit, rejected,
                completion == null ? drained : () -> {
                    completion.run();
                    drained.run();
                });
        return window != null;
    }

    // Both directions matter. VS may recycle an id, and a reload can
    // advance the model epoch without changing the VS object.
    private record Binding(PhysShip body, long id, ShipHandle ship) {}

    private boolean present(Binding member) {
        return member.ship != null && level.getShipById(member.id) == member.body
                && member.body.getId() == member.id && !member.body.isStatic()
                && member.ship.equals(live.apply(member.id));
    }

    // The physics owner calls this before arming a replacement. Skipping a
    // host queue (for example on unload) leaves no second drain to cancel us.
    void expire() {
        if (!closed && step != current.getAsLong()) close();
    }

    private boolean valid(Binding a, Binding b) {
        return !closed && step > 0 && step == current.getAsLong() && dimension.equals(level.getDimension())
                && present(a) && (b == null || a.id != b.id && present(b) && !a.ship.ship().equals(b.ship.ship()));
    }

    @Override
    public void close() {
        closed = true;
        if (window != null) window.cancel();
    }
}

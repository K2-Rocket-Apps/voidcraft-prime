package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Issue #679 (D3): the structural shock of one pulse, spent on the health of the components near the contact.
 *
 * <p>The shock is an explicit share of the pulse's work, reserved before the crush is planned, so crush plus shock
 * never exceeds the episode's pending joules. It travels breadth-first from the contact's exterior cells through
 * occupied cells only, at most {@link #MAX_RADIUS} steps and {@link #MAX_CELLS} cells, in a fixed order. Each cell
 * passes on a share of what reached it: {@link #RIB_TRANSMISSION} through a structural rib or bulkhead, {@link
 * #TRANSMISSION} through anything else, and nothing across air, so a gap stops it. A component cell takes integrity
 * points by its block's sensitivity and its own crush work per point, never its last point: shock alone removes no
 * block. Each strike's joules come out of what is left of the share, nearest first, so the share is never exceeded.
 */
@CalledOn(ThreadRole.GAME)
public final class StructuralShock {
    /** The furthest a wave travels, in steps from the contact. */
    public static final int MAX_RADIUS = 8;
    /** The most cells one wave reads. */
    public static final int MAX_CELLS = 256;
    /** The most components one wave strikes. */
    public static final int MAX_STRIKES = 8;
    /** Thousandths of the arriving energy an ordinary occupied cell passes on. */
    public static final int TRANSMISSION = 600;
    /** Thousandths a structural rib or bulkhead passes on: stiff structure carries the wave further. */
    public static final int RIB_TRANSMISSION = 850;

    private static final int[][] STEPS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * One component cell the wave reached and how much integrity it loses.
     *
     * @param expected the cell's material when planned
     * @param integrity its integrity before and after, never destroyed
     * @param components the components there and their health before and after
     * @param work the joules this strike spends
     * @param distance its steps from the contact
     */
    public record Strike(Sample expected, BlockIntegrityChange integrity, List<ComponentStrike> components,
            Joules work, int distance) {
        public Strike {
            Objects.requireNonNull(expected, "expected");
            Objects.requireNonNull(integrity, "integrity");
            Objects.requireNonNull(work, "work");
            components = List.copyOf(components);
            if (integrity.destroyed() || work.value() <= 0 || distance < 0) {
                throw new IllegalArgumentException("a shock strike destroys nothing and spends work");
            }
        }

        /** @return the cell struck */
        public BlockCell cell() {
            return integrity.cell();
        }
    }

    /**
     * @param strikes the components struck, nearest first
     * @param spent the joules the strikes spend, at most the share
     * @param visited the cells read
     * @param capped whether the wave stopped at its cell or strike cap
     */
    public record Result(List<Strike> strikes, Joules spent, int visited, boolean capped) {
        public static final Result NONE = new Result(List.of(), Joules.ZERO, 0, false);

        public Result {
            strikes = List.copyOf(strikes);
        }
    }

    private StructuralShock() {
    }

    /**
     * @param view the resident hull
     * @param mechanical the cell pricing
     * @param target the struck hull
     * @param revision the hull revision the crush is planned on
     * @param seeds the contact's exterior cells
     * @param share the joules reserved for shock
     * @param tick now
     * @return the strikes, within the share
     */
    public static Result plan(ContactCrushView view, MechanicalCellDamage mechanical, ShipHandle target,
            Revision revision, List<BlockCell> seeds, long share, TickStamp tick) {
        return plan(view, mechanical, target, revision, seeds, share, tick, Set.of());
    }

    /**
     * @param view the resident hull
     * @param mechanical the cell pricing
     * @param target the struck hull
     * @param revision the hull revision the crush is planned on
     * @param seeds the contact's exterior cells
     * @param share the joules reserved for shock
     * @param tick now
     * @param crushed the cells the same slice's crush already changes: the wave passes through them and strikes none
     * @return the strikes, within the share
     */
    public static Result plan(ContactCrushView view, MechanicalCellDamage mechanical, ShipHandle target,
            Revision revision, List<BlockCell> seeds, long share, TickStamp tick, Set<BlockCell> crushed) {
        Objects.requireNonNull(crushed, "crushed");
        if (share <= 0 || seeds.isEmpty()) {
            return Result.NONE;
        }
        Map<BlockCell, Long> energy = new HashMap<>();
        Set<BlockCell> seen = new HashSet<>();
        List<BlockCell> level = new ArrayList<>();
        for (BlockCell seed : seeds.stream().distinct().sorted(ORDER).toList()) {
            seen.add(seed);
            level.add(seed);
            energy.put(seed, share);
        }
        List<Strike> strikes = new ArrayList<>();
        long remaining = share;
        int visited = 0;
        boolean capped = false;
        for (int distance = 0; distance <= MAX_RADIUS && !level.isEmpty() && remaining > 0; distance++) {
            List<BlockCell> next = new ArrayList<>();
            for (BlockCell cell : level) {
                if (visited >= MAX_CELLS || strikes.size() >= MAX_STRIKES) {
                    capped = true;
                    break;
                }
                visited++;
                var sampled = view.sample(target, revision, cell, tick);
                if (!sampled.isAvailable()) {
                    continue;
                }
                var data = sampled.orElseThrow();
                if (!data.surface().occupied() || data.protectedCell()) {
                    continue;
                }
                long arrived = energy.get(cell);
                if (!data.occupants().isEmpty() && remaining > 0 && !crushed.contains(cell)) {
                    Strike strike = strike(mechanical, target, cell, data, Math.min(arrived, remaining), distance);
                    if (strike != null) {
                        strikes.add(strike);
                        remaining -= strike.work().value();
                    }
                }
                long passed = arrived * transmission(data.material().type()) / 1000;
                if (passed <= 0 || distance == MAX_RADIUS) {
                    continue;
                }
                for (int[] step : STEPS) {
                    BlockCell neighbour = cell.offset(step[0], step[1], step[2]);
                    if (seen.add(neighbour)) {
                        next.add(neighbour);
                        energy.put(neighbour, passed);
                    } else if (energy.containsKey(neighbour) && next.contains(neighbour)
                            && energy.get(neighbour) < passed) {
                        energy.put(neighbour, passed);
                    }
                }
            }
            if (capped) {
                break;
            }
            next.sort(ORDER);
            level = next;
        }
        return new Result(strikes, new Joules(share - remaining), visited, capped);
    }

    private static Strike strike(MechanicalCellDamage mechanical, ShipHandle target, BlockCell cell,
            ContactCrushView.Cell data, long available, int distance) {
        int sensitivity = sensitivity(data.material().type());
        if (sensitivity <= 0) {
            return null;
        }
        var quote = mechanical.shockQuote(target.ship(), cell, data.material(), data.protectedCell());
        if (quote.isEmpty() || quote.get().before() <= 1) {
            return null;
        }
        long perPoint = quote.get().joulesPerPoint();
        long effective = available * sensitivity / 1000;
        long points = Math.min(quote.get().before() - 1L, effective / perPoint);
        if (points <= 0) {
            return null;
        }
        // The joules those points cost at this sensitivity, rounded up: never more than arrived.
        long work = (points * perPoint * 1000 + sensitivity - 1) / sensitivity;
        int before = quote.get().before();
        var integrity = new BlockIntegrityChange(cell, data.material().type(), quote.get().maximum(), before,
                before - (int) points);
        var components = ContactCrushPlanner.strikes(data, integrity);
        if (components.isEmpty()) {
            return null;
        }
        return new Strike(data.material(), integrity, components, new Joules(work), distance);
    }

    /**
     * @param type a block type
     * @return the thousandths of arriving energy it passes on
     */
    public static int transmission(BlockTypeId type) {
        return LocalSupport.STRUCTURAL.contains(type) ? RIB_TRANSMISSION : TRANSMISSION;
    }

    /**
     * How much of the arriving shock a component block takes, in thousandths, by what it is. Delicate machinery takes
     * most; plain runs of conduit little.
     *
     * @param type the component's block
     * @return its sensitivity, 0..1000
     */
    public static int sensitivity(BlockTypeId type) {
        String path = type.path();
        if (path.contains("reactor")) {
            return 1000;
        }
        if (path.contains("computer") || path.contains("array") || path.contains("sensor")) {
            return 900;
        }
        if (path.contains("engine") || path.contains("thruster") || path.contains("gravity")) {
            return 800;
        }
        if (path.contains("emitter") || path.contains("cloak") || path.contains("transporter")) {
            return 700;
        }
        if (path.contains("console") || path.contains("station") || path.contains("seat")
                || path.contains("chair")) {
            return 600;
        }
        if (path.contains("conduit") || path.contains("breaker")) {
            return 300;
        }
        return 500;
    }

    private static final Comparator<BlockCell> ORDER = Comparator.comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);
}

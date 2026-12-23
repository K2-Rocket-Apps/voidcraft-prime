package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the outside forces gave one body in one step, added up over the parts the step was cut into. */
public final class OutsideSum {

    private final Map<String, OutsideTotal> totals = new LinkedHashMap<>();

    void add(String name, WorldVector impulse, WorldVector turning, double joules) {
        totals.merge(name, new OutsideTotal(name, impulse, turning, joules), (one, more) -> new OutsideTotal(name,
                one.impulse().plus(more.impulse()), one.turning().plus(more.turning()),
                one.joules() + more.joules()));
    }

    double joules() {
        double sum = 0.0;
        for (OutsideTotal total : totals.values()) {
            sum += total.joules();
        }
        return sum;
    }

    WorldVector impulse() {
        WorldVector sum = WorldVector.ZERO;
        for (OutsideTotal total : totals.values()) {
            sum = sum.plus(total.impulse());
        }
        return sum;
    }

    public List<OutsideTotal> list() {
        return new ArrayList<>(totals.values());
    }
}

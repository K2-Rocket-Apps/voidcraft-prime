package dev.voidcraft.engine.rule;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** Every rule on breaking that holds in one step. It is part of the step's sealed input. */
public record BreakRules(SortedMap<BodyId, BreakRule> bodies, SortedMap<BodyPair, PairRule> pairs,
        Map<BlockCell, BreakRule> ground) {

    /** Everything breaks. */
    public static final BreakRules ALL_BREAK = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());

    public BreakRules {
        bodies = Collections.unmodifiableSortedMap(new TreeMap<>(bodies));
        pairs = Collections.unmodifiableSortedMap(new TreeMap<>(pairs));
        ground = Map.copyOf(ground);
    }
}

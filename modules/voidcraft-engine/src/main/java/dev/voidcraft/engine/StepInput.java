package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.FacePool;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.rule.BreakRules;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The sealed input of one step. Together with the state of the region it settles everything the step does.
 *
 * @param forces      the newest force frame of each body that has one
 * @param rules       which blocks may break
 * @param faces       what shields and polarized plating may spend in this step
 * @param nobodyNear  bodies that nobody is near, so that they may coast
 * @param keepAwake   bodies that may not go to rest, each with the reason
 */
public record StepInput(List<ForceFrame> forces, BreakRules rules, List<FacePool> faces, Set<BodyId> nobodyNear,
        SortedMap<BodyId, String> keepAwake) {

    /** No forces, and everything may break. */
    public static final StepInput NONE = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(),
            Collections.emptySortedMap());

    public StepInput {
        forces = List.copyOf(forces);
        Objects.requireNonNull(rules, "rules");
        faces = List.copyOf(faces);
        nobodyNear = Set.copyOf(nobodyNear);
        keepAwake = Collections.unmodifiableSortedMap(new TreeMap<>((Map<BodyId, String>) keepAwake));
    }

    /** The same for the next step, when shields and polarized plating spent this in the last one. */
    StepInput after(List<FaceSpent> spent) {
        return spent.isEmpty() ? this : new StepInput(forces, rules, faces.stream().map(pool -> pool.after(spent))
                .toList(), nobodyNear, keepAwake);
    }

    /** Forces only. */
    public static StepInput of(ForceFrame... frames) {
        return new StepInput(List.of(frames), BreakRules.ALL_BREAK, List.of(), Set.of(),
                Collections.emptySortedMap());
    }
}

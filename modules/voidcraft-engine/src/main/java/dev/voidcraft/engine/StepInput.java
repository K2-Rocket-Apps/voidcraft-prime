package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.FacePool;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.contact.Joint;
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
 * @param joints      the tow lines and docking clamps that hold in this step
 */
public record StepInput(List<ForceFrame> forces, BreakRules rules, List<FacePool> faces, Set<BodyId> nobodyNear,
        SortedMap<BodyId, String> keepAwake, List<Joint> joints) {

    /** No forces, and everything may break. */
    public static final StepInput NONE = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(),
            Collections.emptySortedMap());

    /** Nobody is tied to anybody. */
    public StepInput(List<ForceFrame> forces, BreakRules rules, List<FacePool> faces, Set<BodyId> nobodyNear,
            SortedMap<BodyId, String> keepAwake) {
        this(forces, rules, faces, nobodyNear, keepAwake, List.of());
    }

    public StepInput {
        forces = List.copyOf(forces);
        Objects.requireNonNull(rules, "rules");
        faces = List.copyOf(faces);
        nobodyNear = Set.copyOf(nobodyNear);
        joints = List.copyOf(joints);
        keepAwake = Collections.unmodifiableSortedMap(new TreeMap<>((Map<BodyId, String>) keepAwake));
    }

    /** The region already holds the frames, even if a ship was lost. Only unspent defence carries forward. */
    StepInput after(List<FaceSpent> spent) {
        if (spent.isEmpty() && forces.isEmpty()) {
            return this;
        }
        List<FacePool> left = spent.isEmpty() ? faces : faces.stream().map(pool -> pool.after(spent)).toList();
        return new StepInput(List.of(), rules, left, nobodyNear, keepAwake, joints);
    }

    /** The same input with these joints. */
    public StepInput with(List<Joint> ties) {
        return new StepInput(forces, rules, faces, nobodyNear, keepAwake, ties);
    }

    /** Forces only. */
    public static StepInput of(ForceFrame... frames) {
        return new StepInput(List.of(frames), BreakRules.ALL_BREAK, List.of(), Set.of(),
                Collections.emptySortedMap());
    }
}

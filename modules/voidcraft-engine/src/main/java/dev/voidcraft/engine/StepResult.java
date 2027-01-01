package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.event.Change;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What one step did.
 *
 * @param view    every body after the step
 * @param changes what changed, in the order of {@link Change}
 * @param groups  the groups that touched something, in the order of their first bodies
 * @param faces   what shields and polarized plating spent
 * @param origins seal by change index for edits carried over from a previous server tick
 * @param unfinished bodies that still owe part of this step after the solver reached its work limit
 */
public record StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups,
        List<FaceSpent> faces, Set<BodyId> unfinished, Map<Integer, Origin> origins) {

    /** Hull that held the block when a deferred change was sealed. */
    public record Origin(long seal, BodyId body) {
        public Origin {
            Objects.requireNonNull(body);
            if (seal < 0) {
                throw new IllegalArgumentException("negative seal");
            }
        }
    }

    public StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups,
            List<FaceSpent> faces, Set<BodyId> unfinished) {
        this(view, changes, groups, faces, unfinished, Map.of());
    }

    public StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups, List<FaceSpent> faces) {
        this(view, changes, groups, faces, Set.of());
    }

    public StepResult {
        Objects.requireNonNull(view, "view");
        changes = List.copyOf(changes);
        groups = List.copyOf(groups);
        faces = List.copyOf(faces);
        unfinished = Set.copyOf(unfinished);
        origins = Map.copyOf(origins);
        for (var entry : origins.entrySet()) {
            if (entry.getKey() < 0 || entry.getKey() >= changes.size()) {
                throw new IllegalArgumentException("invalid origin of a deferred change");
            }
        }
    }

    /** The number of the step. */
    public long step() {
        return view.step();
    }
}

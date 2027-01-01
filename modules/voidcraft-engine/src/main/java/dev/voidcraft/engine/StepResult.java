package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.event.Change;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What one step did.
 *
 * @param view    every body after the step
 * @param changes what changed, in the order of {@link Change}
 * @param groups  the groups that touched something, in the order of their first bodies
 * @param faces   what shields and polarized plating spent
 * @param unfinished bodies that still owe part of this step after the solver reached its work limit
 */
public record StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups,
        List<FaceSpent> faces, Set<BodyId> unfinished) {

    public StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups, List<FaceSpent> faces) {
        this(view, changes, groups, faces, Set.of());
    }

    public StepResult {
        Objects.requireNonNull(view, "view");
        changes = List.copyOf(changes);
        groups = List.copyOf(groups);
        faces = List.copyOf(faces);
        unfinished = Set.copyOf(unfinished);
    }

    /** The number of the step. */
    public long step() {
        return view.step();
    }
}

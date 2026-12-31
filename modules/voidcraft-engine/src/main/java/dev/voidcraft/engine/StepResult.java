package dev.voidcraft.engine;

import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.event.Change;
import java.util.List;
import java.util.Objects;

/**
 * What one step did.
 *
 * @param view    every body after the step
 * @param changes what changed, in the order of {@link Change}
 * @param groups  the groups that touched something, in the order of their first bodies
 * @param faces   what shields and polarized plating spent
 */
public record StepResult(RegionView view, List<Change> changes, List<ContactGroup> groups, List<FaceSpent> faces) {

    public StepResult {
        Objects.requireNonNull(view, "view");
        changes = List.copyOf(changes);
        groups = List.copyOf(groups);
        faces = List.copyOf(faces);
    }

    /** The number of the step. */
    public long step() {
        return view.step();
    }
}

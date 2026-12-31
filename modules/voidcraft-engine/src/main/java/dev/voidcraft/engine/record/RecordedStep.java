package dev.voidcraft.engine.record;

import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.event.Change;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * One step of a recording: where every body is, what changed, and the patches that sound and sparks are made from.
 */
public record RecordedStep(long step, SortedMap<BodyId, BodyMotion> poses, List<Change> changes,
        List<ContactPatch> patches) {

    public RecordedStep {
        poses = Collections.unmodifiableSortedMap(new TreeMap<>(poses));
        changes = List.copyOf(changes);
        patches = List.copyOf(patches);
    }

    public static RecordedStep of(StepResult result) {
        SortedMap<BodyId, BodyMotion> poses = new TreeMap<>();
        result.view().bodies().forEach((id, body) -> poses.put(id, body.motion()));
        List<ContactPatch> patches = new ArrayList<>();
        for (ContactGroup group : result.groups()) {
            patches.addAll(group.patches());
        }
        return new RecordedStep(result.step(), poses, result.changes(), patches);
    }
}

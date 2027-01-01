package dev.voidcraft.engine.record;

import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.event.Change;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * One step of a recording: where every body is, what changed, and the patches that sound and sparks are made from.
 */
public record RecordedStep(long step, SortedMap<BodyId, BodyMotion> poses, List<Change> changes,
        List<ContactPatch> patches, List<Group> groups) {

    /** Contiguous range in the patch list. Even a group whose entire damage is in the sum has a range. */
    public record Group(BodyId id, int count, PatchSum rest, List<BodyId> members) {
        public Group {
            Objects.requireNonNull(id);
            Objects.requireNonNull(rest);
            // An empty membership is only available from a version two recording.
            members = List.copyOf(members);
            for (int i = 0; i < members.size(); i++) {
                if (i == 0 ? !id.equals(members.get(i)) : members.get(i - 1).compareTo(members.get(i)) >= 0) {
                    throw new IllegalArgumentException("unsorted recording group");
                }
            }
            if (count < 0) {
                throw new IllegalArgumentException("negative patch count");
            }
        }
    }

    /** Original recordings flattened the groups and did not carry the omitted work. */
    public RecordedStep(long step, SortedMap<BodyId, BodyMotion> poses, List<Change> changes,
            List<ContactPatch> patches) {
        this(step, poses, changes, patches, List.of());
    }

    public RecordedStep {
        poses = Collections.unmodifiableSortedMap(new TreeMap<>(poses));
        changes = List.copyOf(changes);
        patches = List.copyOf(patches);
        groups = List.copyOf(groups);
        if (!groups.isEmpty() && groups.stream().mapToLong(Group::count).sum() != patches.size()) {
            throw new IllegalArgumentException("recorded contact ranges do not match patches");
        }
    }

    public static RecordedStep of(StepResult result) {
        SortedMap<BodyId, BodyMotion> poses = new TreeMap<>();
        result.view().bodies().forEach((id, body) -> poses.put(id, body.motion()));
        List<ContactPatch> patches = new ArrayList<>();
        List<Group> groups = new ArrayList<>();
        for (ContactGroup group : result.groups()) {
            groups.add(new Group(group.bodies().get(0), group.patches().size(), group.rest(), group.bodies()));
            patches.addAll(group.patches());
        }
        return new RecordedStep(result.step(), poses, result.changes(), patches, groups);
    }
}

package dev.voidcraft.engine.live;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Owner-thread boundary between the solver's work slices and the game's finished steps.
 * A body may spend several ticks on one step. Its last pose, cells and clock stay together.
 * Only the unfinished groups retain events. An unrelated flyer still publishes on every step.
 */
final class CompletedSteps {

    private final Map<BodyId, BodyView> frozen = new HashMap<>();
    private final Map<BodyId, Movement> motion = new HashMap<>();
    private record Deferred(Change change, StepResult.Origin origin) {
    }

    private final List<Deferred> changes = new ArrayList<>();
    private final List<ContactGroup> groups = new ArrayList<>();
    private final List<FaceSpent> spent = new ArrayList<>();
    private final int patches;

    CompletedSteps(int patches) {
        this.patches = patches;
    }

    /** Only accumulated inputs to crew and propulsion need a second copy of a pose. */
    StepResult snapshot(RegionView current) {
        var totals = new TreeMap<BodyId, BodyView>();
        motion.forEach((id, accumulated) -> {
            BodyView body = current.bodies().get(id);
            if (body != null) {
                totals.put(id, accumulated.pose(body));
            }
        });
        Map<Integer, StepResult.Origin> origins = new HashMap<>();
        for (int i = 0; i < changes.size(); i++) {
            origins.put(i, changes.get(i).origin());
        }
        var held = current.hooked().stream().filter(id -> totals.containsKey(id.first())
                && id.second().filter(totals::containsKey).isPresent()).toList();
        return new StepResult(new RegionView(current.step(), totals, held),
                changes.stream().map(Deferred::change).toList(), groups, spent, frozen.keySet(), origins);
    }

    void restore(RegionView published, StepResult saved) {
        for (BodyId id : saved.unfinished()) {
            frozen.put(id, published.bodies().get(id));
        }
        remember(saved, 0, new HashMap<>());
        groups.addAll(saved.groups());
        spent.addAll(saved.faces());
        saved.view().bodies().forEach((id, body) -> motion.computeIfAbsent(id, unused -> new Movement()).add(body));
    }

    /** Pending shield debits are invisible to the caller, but cannot be spent again. */
    StepInput reserve(StepInput input) {
        if (spent.isEmpty() || input.faces().isEmpty()) {
            return input;
        }
        var remaining = input.faces().stream().map(pool -> pool.after(spent)).toList();
        return new StepInput(input.forces(), input.rules(), remaining, input.nobodyNear(), input.keepAwake(),
                input.joints(), input.links());
    }

    /** Also covers a zero-step tick and the next seal, when the solver still has private poses. */
    RegionView visible(RegionView raw) {
        if (frozen.isEmpty()) {
            return raw;
        }
        var bodies = new TreeMap<>(raw.bodies());
        frozen.forEach((id, pose) -> {
            if (pose == null) {
                bodies.remove(id); // A child that has not yet been published.
            } else {
                bodies.put(id, pose);
            }
        });
        // The last pose of a waiting body must not be linked to a contact at its unpublished pose.
        var held = raw.hooked().stream().filter(id -> !frozen.containsKey(id.first())
                && id.second().filter(frozen::containsKey).isEmpty()).toList();
        return new RegionView(raw.step(), bodies, held);
    }

    private void remember(StepResult step, long seal, Map<BodyId, BodyId> sources) {
        for (int i = 0; i < step.changes().size(); i++) {
            var change = step.changes().get(i);
            var origin = step.origins().get(i);
            if (origin == null) {
                origin = new StepResult.Origin(seal, sources.getOrDefault(change.body(), change.body()));
            }
            changes.add(new Deferred(change, origin));
        }
    }

    Set<BodyId> unfinished() {
        return Set.copyOf(frozen.keySet());
    }

    private static void inherit(Map<BodyId, BodyId> sources, Change change) {
        if (change instanceof Change.Split split) {
            sources.put(split.child(), sources.getOrDefault(split.parent(), split.parent()));
        }
    }

    TickResult collect(RegionView before, TickResult tick) {
        return collect(before, tick, before.step());
    }

    TickResult collect(RegionView before, TickResult tick, long seal) {
        if (frozen.isEmpty() && tick.steps().stream().allMatch(step -> step.unfinished().isEmpty())) {
            return tick;
        }
        List<StepResult> steps = new ArrayList<>();
        // A sealed snapshot belongs to the parent, even if the split is published before a later loss.
        Map<BodyId, BodyId> sources = new HashMap<>();
        changes.forEach(edit -> inherit(sources, edit.change()));
        for (StepResult raw : tick.steps()) {
            raw.changes().forEach(change -> inherit(sources, change));
            StepResult step = collect(before, raw, seal, sources);
            steps.add(step);
            before = step.view();
        }
        return new TickResult(steps, tick.work());
    }

    private StepResult collect(RegionView before, StepResult raw, long seal, Map<BodyId, BodyId> sources) {
        if (frozen.isEmpty() && raw.unfinished().isEmpty()) {
            return raw;
        }
        supersedeGround(raw.changes());
        groups.addAll(raw.groups());
        remember(raw, seal, sources);
        spent.addAll(raw.faces());
        Set<BodyId> waiting = new HashSet<>(raw.unfinished());
        for (BodyId id : frozen.keySet()) {
            BodyView now = raw.view().bodies().get(id);
            if (now != null && now.held() != HeldReason.NONE) {
                waiting.add(id);
            }
        }
        // A consumed parent has no solver pose. Keep its old pose until the loss and any
        // children's first poses can be published with the rest of the crash.
        keepParents(raw.view(), waiting);
        frozen.keySet().retainAll(waiting);
        for (BodyId id : waiting) {
            BodyView now = raw.view().bodies().get(id);
            BodyView old = before.bodies().get(id);
            HeldReason reason = now != null && now.held() != HeldReason.NONE ? now.held() : HeldReason.WORK_LIMIT;
            // A ship that was at rest may have awakened into this collision. It must
            // earn only completed steps even while we hold its previous pose.
            frozen.put(id, old == null ? null : new BodyView(id, old.kind(), old.motion(), old.mass(), old.cells(),
                    Activity.AWAKE, old.finishedSteps(), old.given(), List.of(), List.of(), reason));
            if (now != null && (!now.fromContacts().isEmpty() || !now.outside().isEmpty())) {
                motion.computeIfAbsent(id, ignored -> new Movement()).add(now);
            }
        }

        var shown = visible(raw.view());
        var bodies = new TreeMap<>(shown.bodies());
        motion.entrySet().removeIf(entry -> {
            if (waiting.contains(entry.getKey())) {
                return false;
            }
            bodies.computeIfPresent(entry.getKey(), (id, body) -> entry.getValue().finish(body));
            return true;
        });
        RegionView view = new RegionView(raw.step(), bodies, shown.hooked());
        var writes = new ArrayList<Change>();
        Map<Integer, StepResult.Origin> origins = new HashMap<>();
        changes.removeIf(edit -> {
            if (waiting.contains(edit.change().body())) {
                return false;
            }
            if (edit.origin().seal() != seal) {
                origins.put(writes.size(), edit.origin());
            }
            return writes.add(edit.change().atStep(raw.step()));
        });
        var faces = new ArrayList<FaceSpent>();
        spent.removeIf(face -> !waiting.contains(face.body()) && faces.add(face));
        var ready = new ArrayList<ContactGroup>();
        groups.removeIf(group -> group.bodies().stream().noneMatch(waiting::contains) && ready.add(group));
        return new StepResult(view, writes, ContactSeries.finish(ready, before, view, patches), faces,
                Set.of(), origins);
    }

    private void keepParents(RegionView raw, Set<BodyId> waiting) {
        // If A was consumed by B and then B by C, neither loss can publish ahead of C.
        int previous;
        do {
            previous = waiting.size();
            for (ContactGroup group : groups) {
                if (group.bodies().stream().anyMatch(waiting::contains)) {
                    for (BodyId member : group.bodies()) {
                        if (!raw.bodies().containsKey(member)) {
                            waiting.add(member);
                        }
                    }
                }
            }
            for (Deferred edit : changes) {
                if (edit.change() instanceof Change.Split split) {
                    if (waiting.contains(split.child()) && !raw.bodies().containsKey(split.parent())) {
                        waiting.add(split.parent());
                    }
                    if (waiting.contains(split.parent()) && !raw.bodies().containsKey(split.child())) {
                        waiting.add(split.child());
                    }
                }
            }
        } while (waiting.size() != previous);
    }

    /** Two independent groups can work on the same ground cell in different slices. */
    private void supersedeGround(List<Change> newer) {
        if (changes.isEmpty() || newer.isEmpty()) {
            return;
        }
        Set<BlockCell> edited = new HashSet<>();
        for (Change change : newer) {
            if (change instanceof Change.GroundDamaged damage) {
                edited.add(damage.cell());
            } else if (change instanceof Change.GroundLost loss) {
                edited.add(loss.cell());
            }
        }
        if (edited.isEmpty()) {
            return;
        }
        changes.removeIf(edit -> edit.change() instanceof Change.GroundDamaged dent && edited.contains(dent.cell()));
        groups.replaceAll(group -> {
            var ground = group.ground();
            if (ground.packed().stream().noneMatch(edited::contains)) {
                return group;
            }
            var kept = ground.packed().stream().filter(cell -> !edited.contains(cell)).toList();
            return new ContactGroup(group.bodies(), group.ledger(), group.patches(), group.rest(), group.touches(),
                    group.marked(), new GroundWork(ground.broken(), kept));
        });
    }

    /** Giving back a refused block republishes the raw body without this tick's impulse totals. */
    RegionView reconcile(RegionView last, RegionView revised) {
        var poses = new TreeMap<>(revised.bodies());
        poses.replaceAll((id, body) -> {
            var previous = last.bodies().get(id);
            return previous == null ? body : copy(body, previous.fromContacts(), previous.outside(), previous.held());
        });
        return new RegionView(last.step(), poses, revised.hooked());
    }

    private static BodyView copy(BodyView body, List<ContactSpeedChange> contacts, List<OutsideTotal> outside,
            HeldReason held) {
        return new BodyView(body.id(), body.kind(), body.motion(), body.mass(), body.cells(), body.activity(),
                body.finishedSteps(), body.given(), contacts, outside, held);
    }

    /** The crew and propulsion consumers need the entire velocity change, exactly once. */
    private static final class Movement {
        private final Map<Optional<BodyId>, ContactSpeedChange> contacts = new LinkedHashMap<>();
        private final Map<String, OutsideTotal> outside = new LinkedHashMap<>();

        void add(BodyView pose) {
            for (var part : pose.fromContacts()) {
                contacts.merge(part.other(), part, (a, b) -> new ContactSpeedChange(a.other(),
                        a.velocity().plus(b.velocity()), a.spin().plus(b.spin())));
            }
            for (var part : pose.outside()) {
                outside.merge(part.force(), part, (a, b) -> new OutsideTotal(a.force(), a.impulse().plus(b.impulse()),
                        a.turning().plus(b.turning()), a.joules() + b.joules()));
            }
        }

        BodyView finish(BodyView last) {
            add(last);
            return pose(last);
        }

        BodyView pose(BodyView last) {
            return copy(last, List.copyOf(contacts.values()), List.copyOf(outside.values()), last.held());
        }
    }
}

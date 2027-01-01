package dev.voidcraft.engine.live;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.FirstTouch;
import dev.voidcraft.engine.contact.MarkedOverlap;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Compose the reports from successive slices, keeping each group's original patch limit. */
final class ContactSeries {

    private ContactSeries() {
    }

    static List<ContactGroup> finish(List<ContactGroup> parts, RegionView before, RegionView view, int limit) {
        List<ContactGroup> results = new ArrayList<>();
        while (!parts.isEmpty()) {
            Set<BodyId> members = new TreeSet<>(parts.get(0).bodies());
            // A later hit may connect two previously independent groups.
            boolean grew;
            do {
                grew = false;
                for (ContactGroup part : parts) {
                    if (part.bodies().stream().anyMatch(members::contains)) {
                        grew |= members.addAll(part.bodies());
                    }
                }
            } while (grew);
            List<ContactGroup> series = new ArrayList<>();
            parts.removeIf(part -> members.contains(part.bodies().get(0)) && series.add(part));
            results.add(combine(members, series, before, view.step(), limit));
        }
        results.sort(Comparator.comparing(group -> group.bodies().get(0)));
        return results;
    }

    private static ContactGroup combine(Set<BodyId> members, List<ContactGroup> parts, RegionView before,
            long step, int limit) {
        List<ContactPatch> patches = new ArrayList<>();
        List<FirstTouch> touches = new ArrayList<>();
        List<MarkedOverlap> marked = new ArrayList<>();
        Set<BlockCell> broken = new LinkedHashSet<>();
        Set<BlockCell> packed = new LinkedHashSet<>();
        PatchSum rest = PatchSum.NONE;
        for (ContactGroup part : parts) {
            for (var patch : part.patches()) {
                patches.add(new ContactPatch(step, patch.contact(), patch.kind(), patch.place(), patch.direction(),
                        patch.slidingSpeed(), patch.crushing(), patch.tearing(), patch.rubbing(), patch.first(),
                        patch.second(), patch.cellsLost(), patch.impact(), patch.answer()));
            }
            for (var touch : part.touches()) {
                touches.add(new FirstTouch(touch.contact(), step, touch.closingSpeed(), touch.closingEnergy()));
            }
            marked.removeIf(mark -> part.bodies().contains(mark.body()));
            marked.addAll(part.marked());
            broken.addAll(part.ground().broken());
            packed.addAll(part.ground().packed());
            rest = plus(rest, part.rest());
        }
        packed.removeAll(broken);
        patches.sort(Comparator.comparingDouble(ContactPatch::work).reversed());
        if (patches.size() > limit) {
            var extra = patches.subList(limit, patches.size());
            for (var patch : extra) {
                rest = plus(rest, new PatchSum(1, patch.crushing(), patch.tearing(), patch.rubbing(),
                        patch.cellsLost()));
            }
            extra.clear();
        }
        var ground = new GroundWork(List.copyOf(broken), List.copyOf(packed));
        return new ContactGroup(List.copyOf(members), ledger(members, before, parts), patches, rest, touches,
                marked, ground);
    }

    private static PatchSum plus(PatchSum a, PatchSum b) {
        return new PatchSum(a.patches() + b.patches(), a.crushing() + b.crushing(), a.tearing() + b.tearing(),
                a.rubbing() + b.rubbing(), a.cellsLost() + b.cellsLost());
    }

    private static StepLedger ledger(Set<BodyId> members, RegionView before, List<ContactGroup> parts) {
        if (parts.size() == 1) {
            return parts.get(0).ledger();
        }
        // A late arrival contributes its initial motion once. Add the measured deltas,
        // independently of the work lines, so an accounting error stays visible.
        double initial = 0;
        WorldVector momentum = WorldVector.ZERO;
        for (var id : members) {
            var body = before.bodies().get(id);
            if (body != null && body.kind() != BodyKind.FIXED) {
                var spin = body.motion().rotation().unrotate(body.motion().spin());
                var velocity = body.motion().velocity();
                initial += 0.5 * body.mass().kilograms() * velocity.dot(velocity)
                        + 0.5 * spin.dot(body.mass().inertia().times(spin));
                momentum = momentum.plus(velocity.scaled(body.mass().kilograms()));
            }
        }
        Map<EnergyLine, Double> spent = new EnumMap<>(EnergyLine.class);
        double after = initial;
        double work = 0;
        double unpaid = 0;
        WorldVector last = momentum;
        WorldVector impulse = WorldVector.ZERO;
        WorldVector away = WorldVector.ZERO;
        for (var part : parts) {
            var line = part.ledger();
            after += line.motionAfter() - line.motionBefore();
            work += line.outsideWork();
            unpaid += line.unpaidDamage();
            last = last.plus(line.momentumAfter().minus(line.momentumBefore()));
            impulse = impulse.plus(line.outsideImpulse());
            away = away.plus(line.momentumAway());
            line.spent().forEach((kind, value) -> spent.merge(kind, value, Double::sum));
        }
        return new StepLedger(initial, after, work, spent, unpaid, momentum, last, impulse, away);
    }
}

package dev.voidcraft.engine.live;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Projects the largest contact effects into the first ship's grid while retaining all three work totals. */
public final class CrashPatchBuilder {

    /** Resolved against the step that made the contact, even when its block is now gone. */
    public record Surface(int section, short cell, ModelVector normal, byte cause) {
    }

    private CrashPatchBuilder() {
    }

    /** Uses the solver's order for ties. Only retained patches need cell lookups. */
    public static CrashPatch.Group build(long step, ContactGroup group, Map<BodyId, ShipId> ships,
            Function<ContactPatch, Surface> locate) {
        List<ContactPatch> contacts = group.patches();
        if (contacts.size() > CrashPatch.LIMIT) {
            contacts = new ArrayList<>(contacts);
            contacts.sort(Comparator.comparingDouble(ContactPatch::work).reversed());
        }
        List<CrashPatch> selected = new ArrayList<>(Math.min(contacts.size(), CrashPatch.LIMIT));
        PatchSum rest = group.rest();
        int count = rest.patches();
        int lost = rest.cellsLost();
        double crushed = rest.crushing();
        double torn = rest.tearing();
        double rubbed = rest.rubbing();
        for (ContactPatch patch : contacts) {
            if (patch.step() != step) {
                throw new IllegalArgumentException("contact belongs to another step");
            }
            if (selected.size() == CrashPatch.LIMIT) {
                count = Math.incrementExact(count);
                lost = Math.addExact(lost, patch.cellsLost());
                crushed += patch.crushing();
                torn += patch.tearing();
                rubbed += patch.rubbing();
            } else {
                selected.add(project(patch, ships, locate.apply(patch)));
            }
        }
        return new CrashPatch.Group(step, selected, new CrashPatch.LeftOut(count, crushed, torn, rubbed, lost));
    }

    private static CrashPatch project(ContactPatch patch, Map<BodyId, ShipId> ships, Surface surface) {
        ShipId first = required(ships, patch.contact().first());
        Optional<ShipId> second = patch.contact().second().map(id -> required(ships, id));
        ContactAnswer answer = patch.answer();
        PairRule rule = answer.rule();
        var held = new CrashPatch.Rule(holds(rule.first()), holds(rule.second()), rule.noShieldContact());
        return new CrashPatch(first, second, surface.section(), surface.cell(), patch.step(), surface.normal(),
                patch.slidingSpeed(), patch.crushing(), patch.tearing(), patch.rubbing(),
                CrashPatch.Kind.valueOf(patch.kind().name()), surface.cause(), held, answer.firstShare(),
                answer.secondShare(), patch.first(), patch.second(), patch.cellsLost());
    }

    private static ShipId required(Map<BodyId, ShipId> ships, BodyId body) {
        ShipId ship = ships.get(body);
        if (ship == null) {
            throw new IllegalArgumentException("unknown body in contact " + body);
        }
        return ship;
    }

    private static boolean holds(BreakRule rule) {
        return switch (rule) {
            case HOLDS -> true;
            case BREAKS -> false;
            case HOLDS_UNLESS_SHE_DROVE -> throw new IllegalArgumentException("unsettled contact rule");
        };
    }
}

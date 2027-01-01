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
import dev.voidcraft.model.space.BlockCell;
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

    /**
     * The lower corner of a ship's fixed addressing grid, in solver cells. Section and cell both use Y, Z, X
     * from high bits to low. A split or a changing centre of mass must not rebase surviving cells.
     */
    public record Grid(BlockCell origin) {
        public Grid {
            if (((origin.x() | origin.y() | origin.z()) & 15) != 0) {
                throw new IllegalArgumentException("unaligned ship grid");
            }
        }

        public Surface locate(ContactPatch.Impact impact, byte cause) {
            BlockCell block = impact.cell();
            int x = delta(block.x(), origin.x(), 4096);
            int y = delta(block.y(), origin.y(), 512);
            int z = delta(block.z(), origin.z(), 4096);
            int section = (y >> 4) << 16 | (z >> 4) << 8 | (x >> 4);
            short cell = (short) ((y & 15) << 8 | (z & 15) << 4 | (x & 15));
            return new Surface(section, cell, impact.normal(), cause);
        }

        private static int delta(int position, int base, int extent) {
            long value = (long) position - base;
            if (value < 0 || value >= extent) {
                throw new IllegalArgumentException("block outside hull grid");
            }
            return (int) value;
        }
    }

    /** A shield or a deferred loss without a first-side block contributes to the sum without a guessed address. */
    public static CrashPatch.Group fromStep(long step, ContactGroup group, Map<BodyId, ShipId> ships,
            Map<BodyId, Grid> grids, byte cause) {
        return fromPatches(step, group.patches(), group.rest(), ships, grids, cause);
    }

    static CrashPatch.Group fromPatches(long step, List<ContactPatch> patches, PatchSum rest,
            Map<BodyId, ShipId> ships, Map<BodyId, Grid> grids, byte cause) {
        return collect(step, patches, rest, ships, patch -> patch.impact().map(impact -> {
            Grid grid = grids.get(patch.contact().first());
            if (grid == null) {
                throw new IllegalArgumentException("missing grid for body " + patch.contact().first());
            }
            return grid.locate(impact, cause);
        }));
    }

    /** Uses the solver's order for ties. Only retained patches need cell lookups. */
    public static CrashPatch.Group build(long step, ContactGroup group, Map<BodyId, ShipId> ships,
            Function<ContactPatch, Surface> locate) {
        return collect(step, group.patches(), group.rest(), ships, patch -> Optional.of(locate.apply(patch)));
    }

    private static CrashPatch.Group collect(long step, List<ContactPatch> contacts, PatchSum rest,
            Map<BodyId, ShipId> ships, Function<ContactPatch, Optional<Surface>> locate) {
        if (contacts.size() > CrashPatch.LIMIT) {
            contacts = new ArrayList<>(contacts);
            contacts.sort(Comparator.comparingDouble(ContactPatch::work).reversed());
        }
        List<CrashPatch> selected = new ArrayList<>(Math.min(contacts.size(), CrashPatch.LIMIT));
        int count = rest.patches();
        int lost = rest.cellsLost();
        double crushed = rest.crushing();
        double torn = rest.tearing();
        double rubbed = rest.rubbing();
        for (ContactPatch patch : contacts) {
            if (patch.step() != step) {
                throw new IllegalArgumentException("contact belongs to another step");
            }
            Optional<Surface> surface = selected.size() == CrashPatch.LIMIT ? Optional.empty() : locate.apply(patch);
            if (surface.isEmpty()) {
                count = Math.incrementExact(count);
                lost = Math.addExact(lost, patch.cellsLost());
                crushed += patch.crushing();
                torn += patch.tearing();
                rubbed += patch.rubbing();
            } else {
                selected.add(project(patch, ships, surface.orElseThrow()));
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

package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.ground.GroundWork;
import java.util.List;
import java.util.Objects;

/**
 * Bodies that touch, tow, hold or dock, and what one step did to them. Groups share nothing, so they can be solved on
 * different cores. The ground never joins two bodies into one group.
 *
 * @param bodies  in the order of their numbers; the first one names the group
 * @param ledger  the energy and momentum of the step
 * @param patches the biggest contact patches, the biggest first
 * @param rest    the sum of the patches that are not in that list
 * @param touches the contacts that began in this step
 * @param marked  overlap that no motion caused
 * @param ground  the ground this group has changed so far
 */
public record ContactGroup(List<BodyId> bodies, StepLedger ledger, List<ContactPatch> patches, PatchSum rest,
        List<FirstTouch> touches, List<MarkedOverlap> marked, GroundWork ground) {

    public ContactGroup {
        bodies = List.copyOf(bodies);
        patches = List.copyOf(patches);
        touches = List.copyOf(touches);
        marked = List.copyOf(marked);
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(rest, "rest");
        Objects.requireNonNull(ground, "ground");
        if (bodies.isEmpty()) {
            throw new IllegalArgumentException("a group has at least one body");
        }
    }
}

package dev.voidcraft.engine.body;

import java.util.List;
import java.util.Objects;

/**
 * One body as it was when a step was finished. It never changes, so any thread may read it while the next step runs.
 *
 * @param finishedSteps how many steps this body has finished since it was added
 * @param given         the part of its speed that other bodies' contacts gave it
 * @param fromContacts  what contacts did to its speed in this step, one line for each other body
 * @param outside       what each outside force did to it in this step
 * @param held          why it did not take this step, if it did not
 */
public record BodyView(BodyId id, BodyKind kind, BodyMotion motion, BodyMass mass, int cells, Activity activity,
        long finishedSteps, List<GivenSpeed> given, List<ContactSpeedChange> fromContacts, List<OutsideTotal> outside,
        HeldReason held) {

    public BodyView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(motion, "motion");
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(activity, "activity");
        Objects.requireNonNull(held, "held");
        given = List.copyOf(given);
        fromContacts = List.copyOf(fromContacts);
        outside = List.copyOf(outside);
    }
}

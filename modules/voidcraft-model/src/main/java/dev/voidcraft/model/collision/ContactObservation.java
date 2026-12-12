package dev.voidcraft.model.collision;

import java.util.Objects;

/**
 * A measured response to one contact: both bodies after it, and the work every other known force did across the same
 * window (Issue #646, A3).
 *
 * <p>The after-bodies carry their own mass and tensor, so a body that lost blocks in the window is valued at what it
 * is now (B8 #666 owns the rule that a mass change adds no energy). {@code externalWorkJoules} is the work of thrust,
 * gravity, tractor beams and anything else the caller knows was applied: positive when it added energy. Work nobody
 * accounted for shows up as disagreement or as unattributed loss, never as crush.
 *
 * @param afterA body A after the response, the same kind as before
 * @param afterB body B after the response, the same kind as before
 * @param externalWorkJoules known work done on the pair by other forces in the window, J
 */
public record ContactObservation(ContactBody afterA, ContactBody afterB, double externalWorkJoules) {

    public ContactObservation {
        Objects.requireNonNull(afterA, "afterA");
        Objects.requireNonNull(afterB, "afterB");
    }

    /** @return the observation with A and B exchanged */
    public ContactObservation swapped() {
        return new ContactObservation(afterB, afterA, externalWorkJoules);
    }
}

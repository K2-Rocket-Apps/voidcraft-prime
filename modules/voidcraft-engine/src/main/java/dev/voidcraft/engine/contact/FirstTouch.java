package dev.voidcraft.engine.contact;

import java.util.Objects;

/**
 * What a contact began with. It is kept so that later rules, such as one for a hull that snaps, can look back at how
 * hard the two met.
 *
 * @param step          the step of first touch
 * @param closingSpeed  metres a second along the push
 * @param closingEnergy joules the two could lose to each other
 */
public record FirstTouch(ContactId contact, long step, double closingSpeed, double closingEnergy) {

    public FirstTouch {
        Objects.requireNonNull(contact, "contact");
    }
}

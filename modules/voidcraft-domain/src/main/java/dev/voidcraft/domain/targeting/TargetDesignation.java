package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What one observer has designated, in the terms that observer holds.
 *
 * <p>The contact is named by the observer's own opaque token and the subsystem by the index they
 * were disclosed, because those are the only two handles a client ever has. Neither resolves
 * anywhere except against the observer that minted it, so a designation copied between clients
 * designates nothing.
 *
 * @param contact the designated contact, as this observer addresses it
 * @param subsystemIndex the designated subsystem, empty for the whole hull
 * @param designatedAt the tick the designation was made
 */
public record TargetDesignation(
        ContactToken contact, OptionalInt subsystemIndex, TickStamp designatedAt) {

    public TargetDesignation {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(subsystemIndex, "subsystemIndex");
        Objects.requireNonNull(designatedAt, "designatedAt");
        if (subsystemIndex.isPresent() && subsystemIndex.getAsInt() < 0) {
            throw new IllegalArgumentException(
                    "subsystem index must not be negative, got " + subsystemIndex.getAsInt());
        }
    }

    /**
     * A whole-hull designation.
     *
     * @param contact the contact
     * @param at the tick
     * @return the designation
     */
    public static TargetDesignation ofHull(ContactToken contact, TickStamp at) {
        return new TargetDesignation(contact, OptionalInt.empty(), at);
    }

    /**
     * A subsystem designation.
     *
     * @param contact the contact
     * @param index the disclosed subsystem index
     * @param at the tick
     * @return the designation
     */
    public static TargetDesignation ofSubsystem(ContactToken contact, int index, TickStamp at) {
        return new TargetDesignation(contact, OptionalInt.of(index), at);
    }
}

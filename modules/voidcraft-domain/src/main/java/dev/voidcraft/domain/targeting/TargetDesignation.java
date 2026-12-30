package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What one observer has designated, in the terms that observer holds.
 *
 * <p>The contact is named by the observer's own opaque token and the aim by what the observer was disclosed (an index
 * into its own analysis, an area of the box, a system class), because those are the only handles a client ever has.
 * None resolves anywhere except against the observer that minted it, so a designation copied between clients designates
 * nothing.
 *
 * @param contact the designated contact, as this observer addresses it
 * @param aim what the guns are laid on within it (plan 3.1); {@link AimSpec#centre()} for the whole hull
 * @param designatedAt the tick the designation was made
 */
public record TargetDesignation(ContactToken contact, AimSpec aim, TickStamp designatedAt) {

    public TargetDesignation {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(aim, "aim");
        Objects.requireNonNull(designatedAt, "designatedAt");
    }

    /**
     * A designation as it was written before aims: a subsystem index, or the whole hull.
     *
     * @param contact the contact
     * @param subsystemIndex the designated subsystem, empty for the whole hull
     * @param designatedAt the tick
     */
    public TargetDesignation(ContactToken contact, OptionalInt subsystemIndex, TickStamp designatedAt) {
        this(contact, AimSpec.fromLegacy(subsystemIndex), designatedAt);
    }

    /** @return the designated subsystem's index when the aim is one subsystem, else empty */
    public OptionalInt subsystemIndex() {
        return aim.legacyIndex();
    }

    /**
     * The same designation with another aim, made at the same tick.
     *
     * @param newAim the aim
     * @return the designation
     */
    public TargetDesignation withAim(AimSpec newAim) {
        return new TargetDesignation(contact, newAim, designatedAt);
    }

    /**
     * A whole-hull designation.
     *
     * @param contact the contact
     * @param at the tick
     * @return the designation
     */
    public static TargetDesignation ofHull(ContactToken contact, TickStamp at) {
        return new TargetDesignation(contact, AimSpec.centre(), at);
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
        return new TargetDesignation(contact, new AimSpec.Subsystem(index), at);
    }

    /**
     * A designation with a chosen aim.
     *
     * @param contact the contact
     * @param aim the aim
     * @param at the tick
     * @return the designation
     */
    public static TargetDesignation of(ContactToken contact, AimSpec aim, TickStamp at) {
        return new TargetDesignation(contact, aim, at);
    }
}

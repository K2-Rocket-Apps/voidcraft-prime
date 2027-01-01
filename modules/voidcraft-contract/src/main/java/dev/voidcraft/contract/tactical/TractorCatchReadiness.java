package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.Objects;
import java.util.Optional;

/**
 * Tractor v2: one ship of this hull's auto catch list, as one seat is shown it (readiness v6). As a tractor row names a
 * held hull, the listed ship is named only by the seat's own token, or not at all when the seat holds no contact on
 * her; no ship key rides.
 *
 * @param slot her place on the list, 1 to {@link TractorShipSettings#MAXIMUM_CATCHES}: what {@code tractor.auto_catch}
 *     takes her off by
 * @param mode the mode she is caught in
 * @param state where her catch stands
 * @param relation how this seat knows her: {@link FireTargetRelation#DESIGNATED},
 *     {@link FireTargetRelation#OTHER_CONTACT} or {@link FireTargetRelation#UNIDENTIFIED}, never
 *     {@link FireTargetRelation#NONE}
 * @param contact the seat's token for her, exactly with a relation that names one
 * @param lastRefusal why her last catch was refused, if it was
 */
public record TractorCatchReadiness(int slot, TractorMode mode, TractorCatchState state, FireTargetRelation relation,
        Optional<ContactToken> contact, Optional<TractorFaultCode> lastRefusal) {

    public TractorCatchReadiness {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(lastRefusal, "lastRefusal");
        TacticalReadinessProjection.requireRange(slot, 1, TractorShipSettings.MAXIMUM_CATCHES, "slot");
        if (!mode.engages()) {
            throw new IllegalArgumentException("a catch is made in a holding mode");
        }
        if (relation == FireTargetRelation.NONE) {
            throw new IllegalArgumentException("a listed ship is a contact or unidentified");
        }
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        if (named != contact.isPresent()) {
            throw new IllegalArgumentException("a contact travels exactly with a relation that names one");
        }
    }
}

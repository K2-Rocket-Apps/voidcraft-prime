package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.Objects;
import java.util.Optional;

/**
 * Tractor v2: one of her groups as the Operations page's group row shows it (readiness v7, plan 6.2): the hull it
 * holds or is about to as this seat knows her, what its beams can pull against what holding her takes, and how long
 * until called beams fire together. Its mode, members, strain and heat are its emitters' rows' own, by
 * {@link TractorCycleReadiness#groupId()}.
 *
 * @param id the group's number aboard, 1 to 255, the number its emitters' cycles carry
 * @param relation how this seat knows her hull: {@link FireTargetRelation#DESIGNATED},
 *     {@link FireTargetRelation#OTHER_CONTACT} or {@link FireTargetRelation#UNIDENTIFIED}, never
 *     {@link FireTargetRelation#NONE}
 * @param contact the seat's own token for her, exactly with a relation that names one
 * @param forceKilonewtons what its beams can pull now, their caps once the latch ramp is over, kN, 0 with none
 *     latched, saturating at {@value #MAXIMUM_KILONEWTONS}
 * @param needKilonewtons what holding her took on the last solve, kN, saturating as force does
 * @param syncTicks ticks until called beams fire together, 0 when no sync is open, saturating at
 *     {@value #MAXIMUM_SYNC_TICKS}
 */
public record TractorGroupReadiness(int id, FireTargetRelation relation, Optional<ContactToken> contact,
        int forceKilonewtons, int needKilonewtons, int syncTicks) {

    /** The most kilonewtons a row says: ten giganewtons, far past any emitter class's cap. */
    public static final int MAXIMUM_KILONEWTONS = 10_000_000;

    /** The most sync ticks a row says; a sync never waits so long. */
    public static final int MAXIMUM_SYNC_TICKS = 255;

    /** The most groups a ship is told with: one a held hull, and she has at most twelve emitters on the page. */
    public static final int MAXIMUM_GROUPS = TacticalReadinessProjection.MAXIMUM_TRACTORS;

    public TractorGroupReadiness {
        TacticalReadinessProjection.requireRange(id, 1, 255, "id");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(contact, "contact");
        if (relation == FireTargetRelation.NONE) {
            throw new IllegalArgumentException("a group holds or is about to hold a hull");
        }
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        if (named != contact.isPresent()) {
            throw new IllegalArgumentException("a token rides exactly with a relation that names one");
        }
        TacticalReadinessProjection.requireRange(forceKilonewtons, 0, MAXIMUM_KILONEWTONS, "forceKilonewtons");
        TacticalReadinessProjection.requireRange(needKilonewtons, 0, MAXIMUM_KILONEWTONS, "needKilonewtons");
        TacticalReadinessProjection.requireRange(syncTicks, 0, MAXIMUM_SYNC_TICKS, "syncTicks");
    }

    /**
     * @param newtons a force, newtons
     * @return it in whole kilonewtons, rounded to the nearest, saturating; 0 for a force that is not finite
     */
    public static int kilonewtonsOf(double newtons) {
        if (!Double.isFinite(newtons) || newtons <= 0.0) {
            return 0;
        }
        return (int) Math.min(MAXIMUM_KILONEWTONS, Math.round(newtons / 1000.0));
    }
}

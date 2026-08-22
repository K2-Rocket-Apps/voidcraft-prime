package dev.voidcraft.diagnostics.sensor;

import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * What a permitted operator sees when they inspect one observer's knowledge.
 *
 * <p>Unlike a projection, this names the target ship and says whether an electronic-warfare effect
 * produced the values. That is the whole reason the inspector is separately permissioned: it is the
 * one view that can answer "why does that contact say the wrong thing", and it answers it by
 * disclosing exactly what a player must never see.
 *
 * @param observer whose knowledge this is
 * @param contacts one row per held contact
 */
public record KnowledgeInspection(ObserverId observer, List<ContactRow> contacts) {

    /**
     * One held contact, as the server holds it.
     *
     * @param token the observer's opaque token
     * @param target the real target, which no projection ever carries
     * @param state the lifecycle state
     * @param tier the surviving scan depth
     * @param observedTier the depth the last return earned
     * @param ageTicks how old the knowledge is
     * @param believedFields how many values are held
     * @param spoofed whether an electronic-warfare effect produced them
     */
    public record ContactRow(
            ContactToken token,
            ShipKey target,
            ContactState state,
            ScanTier tier,
            ScanTier observedTier,
            int ageTicks,
            int believedFields,
            boolean spoofed) {

        public ContactRow {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(tier, "tier");
            Objects.requireNonNull(observedTier, "observedTier");
            if (ageTicks < 0 || believedFields < 0) {
                throw new IllegalArgumentException("inspection counts must not be negative");
            }
        }
    }

    public KnowledgeInspection {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contacts, "contacts");
        contacts = List.copyOf(contacts);
    }
}

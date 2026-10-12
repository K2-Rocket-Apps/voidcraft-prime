package dev.voidcraft.model.crew;

import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Objects;

/**
 * One contact as a crew actor is allowed to know it (ADR-0112 D7).
 *
 * <p>Built only from what the disclosure pipeline gave the actor's own seat, and narrower than that: the
 * per-observer token a console would send back in a targeting command, the contact's state, depth and
 * confidence, and nothing that names the ship behind it. There is no {@code ShipKey}, no position the seat was
 * not told, and no electronic-warfare flag, because those are server truth and an AI that could read them
 * would be cheating in a way no player can.
 *
 * @param token the seat's own token for the contact, as a targeting command names it
 * @param state the contact's state
 * @param tier the disclosed scan depth
 * @param confidencePermille the disclosed confidence, 0 to 1000
 * @param ageTicks how old the seat's knowledge is
 * @param fields how many disclosed fields the seat holds about it
 */
public record CrewContact(long token, ContactState state, ScanTier tier, int confidencePermille, int ageTicks,
        int fields) {

    public CrewContact {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tier, "tier");
        if (confidencePermille < 0 || confidencePermille > 1_000 || ageTicks < 0 || fields < 0) {
            throw new IllegalArgumentException("confidence, age and field count are out of range");
        }
    }
}

package dev.voidcraft.model.helm;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import java.util.Objects;

/**
 * The contact an {@link AutopilotMode#APPROACH} or {@link AutopilotMode#FOLLOW} order flies
 * relative to, as the seat that engaged it holds it.
 *
 * <p>A contact token means something only to the observer that minted it, so the pair travels
 * together: the autopilot asks that seat's own knowledge where the contact is, every tick, and a
 * seat that has lost the contact — or stood up — has nothing to steer by.
 *
 * @param observer the Helm seat whose knowledge the contact lives in
 * @param contact that seat's own token for it
 */
public record AutopilotTarget(ObserverId observer, ContactToken contact) {

    public AutopilotTarget {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contact, "contact");
    }
}

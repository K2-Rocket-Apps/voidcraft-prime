package dev.voidcraft.client.hud;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.Objects;
import java.util.Optional;

/**
 * Finds, in one seat's own report, the contact another seat's picture is pointing at (ADR-0135 Amendment 3 B9).
 *
 * <p>A contact token resolves only against the seat that minted it, so the ship's Tactical picture's target cannot be
 * looked up by its number in a player's own report. Both seats are on the same ship and see through her same sensors,
 * so the same hull stands at the same place in both: the match is this seat's positioned contact nearest the other's
 * position, within the two positions' quanta and a few metres more. Two hulls never stand in one place, so a match is
 * the same ship; with no own contact that near, there is none, and nothing of the other seat's is looked up here.
 * It only reads what this client already holds: nothing new is disclosed by it.
 */
public final class SameContact {

    /** Metres two fixes of the same hull may differ by beyond their quanta. */
    public static final double SLACK_METRES = 4.0;

    /** How far apart in time the two pictures' fixes may be: a few report intervals. */
    public static final double CADENCE_SECONDS = 0.4;

    private SameContact() {
    }

    /**
     * @param own this seat's own contacts
     * @param other a contact from another seat's picture
     * @return this seat's contact at the same place, if it holds one
     */
    public static Optional<OverlayContact> in(OverlayContacts own, OverlayContact other) {
        return in(own, other, null);
    }

    /**
     * As {@link #in(OverlayContacts, OverlayContact)}, holding an earlier match: the two pictures are sent on cadences
     * of their own, so a moving hull's two fixes can be ticks apart. The reach grows by how far the other's disclosed
     * velocity carries it in {@link #CADENCE_SECONDS}, and the contact matched before is kept while it stays within
     * twice the reach, so the match does not flap between this seat's number and none.
     *
     * @param previous this seat's contact matched last time for the same other contact, or null
     */
    public static Optional<OverlayContact> in(OverlayContacts own, OverlayContact other, ContactToken previous) {
        Objects.requireNonNull(own, "own");
        Objects.requireNonNull(other, "other");
        if (!other.positioned()) {
            return Optional.empty();
        }
        double drift = other.velocityKnown() ? CADENCE_SECONDS * Math.sqrt(other.velocityX() * other.velocityX()
                + other.velocityY() * other.velocityY() + other.velocityZ() * other.velocityZ()) : 0.0;
        OverlayContact best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (OverlayContact contact : own.contacts()) {
            if (!contact.positioned()) {
                continue;
            }
            double dx = contact.positionX() - other.positionX();
            double dy = contact.positionY() - other.positionY();
            double dz = contact.positionZ() - other.positionZ();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double reach = SLACK_METRES + drift + contact.positionQuantumMetres() + other.positionQuantumMetres();
            if (contact.token().equals(previous) && distance <= 2 * reach) {
                return Optional.of(contact);
            }
            if (distance <= reach && distance < bestDistance) {
                best = contact;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }
}

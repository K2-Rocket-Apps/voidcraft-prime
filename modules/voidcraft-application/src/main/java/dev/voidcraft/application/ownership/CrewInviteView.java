package dev.voidcraft.application.ownership;

/**
 * One invitation as the inbox shows it. The id is the only thing an accept or a decline sends back.
 *
 * @param id the invitation
 * @param ship the ship's name when it was offered
 * @param role the offered rank
 * @param inviter who offered it
 * @param expiresAtMillis when the invitation ends, epoch millis
 */
public record CrewInviteView(long id, String ship, String role, String inviter, long expiresAtMillis) {
}

package dev.voidcraft.application.ownership;

/**
 * A pending ownership transfer the inbox shows the recipient. Accept and decline send the display name as a hint;
 * the server matches it among offers for that player and never trusts a client ship id.
 *
 * @param ship the ship's display name
 * @param from who offered ownership
 */
public record CrewTransferOffer(String ship, String from) {
}

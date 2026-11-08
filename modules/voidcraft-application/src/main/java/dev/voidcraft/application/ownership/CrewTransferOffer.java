package dev.voidcraft.application.ownership;

/**
 * A pending ownership transfer the inbox shows the recipient. Accept and decline send no ship id; the server
 * resolves the ship the same way {@code /shipcrew transfer-accept} does.
 *
 * @param ship the ship's display name
 * @param from who offered ownership
 */
public record CrewTransferOffer(String ship, String from) {
}

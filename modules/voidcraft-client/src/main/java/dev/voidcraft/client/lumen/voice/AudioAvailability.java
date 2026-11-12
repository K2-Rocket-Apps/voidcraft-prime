package dev.voidcraft.client.lumen.voice;

/**
 * Whether a sound device could be used, and if not, why: what the microphone and the speaker report instead of
 * throwing (ADR-0136 D11). A machine with no microphone, no sound card or no Java Sound native library is an ordinary
 * machine; Lumen's text works on it unchanged, and the reason is shown so the player knows why it is silent.
 *
 * @param available whether the device opened
 * @param reason why not, empty when it did
 */
public record AudioAvailability(boolean available, String reason) {

    public AudioAvailability {
        if (reason == null) {
            reason = "";
        }
        if (!available && reason.isBlank()) {
            throw new IllegalArgumentException("an unavailable device needs a reason");
        }
    }

    /** @return a device that opened */
    public static AudioAvailability ready() {
        return new AudioAvailability(true, "");
    }

    /**
     * @param reason why the device could not be used
     * @return a device that did not open
     */
    public static AudioAvailability unavailable(String reason) {
        return new AudioAvailability(false, reason);
    }
}

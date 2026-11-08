package dev.voidcraft.adapter.fabric.client.ownership;

/**
 * Formats invitation expiry for the inbox. Pure text so the page and its tests share one clock rule.
 */
public final class CrewInviteTexts {

    private CrewInviteTexts() {
    }

    /**
     * @param expiresAtMillis epoch millis when the invitation ends
     * @param nowMillis wall clock
     * @return a short remaining-time line, or that it has already ended
     */
    public static String expiry(long expiresAtMillis, long nowMillis) {
        long remaining = expiresAtMillis - nowMillis;
        if (remaining <= 0L) {
            return "Expired";
        }
        long minutes = remaining / 60_000L;
        if (minutes < 60L) {
            long shown = Math.max(1L, minutes);
            return shown == 1L ? "Expires in 1 minute" : "Expires in " + shown + " minutes";
        }
        long hours = minutes / 60L;
        if (hours < 24L) {
            return hours == 1L ? "Expires in 1 hour" : "Expires in " + hours + " hours";
        }
        long days = hours / 24L;
        return days == 1L ? "Expires in 1 day" : "Expires in " + days + " days";
    }
}

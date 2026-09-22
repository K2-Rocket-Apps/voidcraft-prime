package dev.voidcraft.client.tactical;

import java.util.Locale;

/**
 * Why a Tactical reading is {@code UNKNOWN} rather than a value.
 *
 * <p>Issue #162's rule is that unearned knowledge renders as an explicit UNKNOWN, never as a blank
 * or a zero. The reason travels with it because an operator acts differently on each: a deeper scan
 * fixes {@link #NEEDS_SCAN}, nothing this seat can do fixes {@link #NOT_ENTITLED}, and
 * {@link #NO_REPORT} means the console itself has not heard from the server.
 */
public enum UnknownReason {

    /** Nothing has been received for this section at all. */
    NO_REPORT,

    /** The seat's scan depth on the contact does not disclose this field yet. */
    NEEDS_SCAN,

    /** The field is gated to a command domain this seat's role does not hold. */
    NOT_ENTITLED,

    /** The field is disclosed at this depth, and the report carried no value for it. */
    NO_DATA;

    /**
     * The short tag drawn beside {@code UNKNOWN} so the operator can tell the reasons apart.
     *
     * @return the lang key
     */
    public String tagKey() {
        return "voidcraft.tactical.unknown." + name().toLowerCase(Locale.ROOT);
    }
}

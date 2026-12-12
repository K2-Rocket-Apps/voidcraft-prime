package dev.voidcraft.client.tactical.holo;

import java.util.Locale;

/**
 * Which Tactical console a client opens (Issue #505): the holographic one, or the classic panel it replaces, kept
 * for one release.
 *
 * <p>{@code -Dvoidcraft.tactical.layout=classic|holo} chooses it; anything else, or nothing, is {@link #HOLO}. The
 * holo console's own CLASSIC key and the classic console's {@code H} key switch for the session without it.
 */
public enum TacticalLayoutMode {

    /** The holographic console (ADR-0135 Amendment 3). */
    HOLO,
    /** The ADR-0050 panel. */
    CLASSIC;

    /** The system property that chooses the layout. */
    public static final String PROPERTY = "voidcraft.tactical.layout";

    private static TacticalLayoutMode session;

    /**
     * @param value the property's value, may be null
     * @return the layout it names; {@link #HOLO} for anything but {@code classic}
     */
    public static TacticalLayoutMode parse(String value) {
        return value != null && value.trim().toLowerCase(Locale.ROOT).equals("classic") ? CLASSIC : HOLO;
    }

    /** @return the layout this session opens: the last one chosen in it, else the property's */
    public static synchronized TacticalLayoutMode current() {
        if (session == null) {
            session = parse(System.getProperty(PROPERTY));
        }
        return session;
    }

    /** @param mode the layout to open from now on in this session */
    public static synchronized void choose(TacticalLayoutMode mode) {
        session = java.util.Objects.requireNonNull(mode, "mode");
    }
}

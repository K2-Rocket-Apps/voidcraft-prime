package dev.voidcraft.client.schematic;

import java.util.Locale;
import java.util.Objects;

/**
 * Which Captain's console a client opens: the Master Systems Display as it has always been drawn, or the second
 * console that draws the same pages, data and keys in the holo consoles' look.
 *
 * <p>The first console is the default. {@code -Dvoidcraft.captain.layout=holo} chooses the second; any other value,
 * or none, is {@link #CLASSIC}. H on either console swaps to the other for the rest of the session without the
 * property.
 */
public enum CaptainLayoutMode {

    /** The Master Systems Display (ADR-0061). */
    CLASSIC,
    /** The same display in the holo consoles' look. */
    HOLO;

    /** The system property that chooses the layout. */
    public static final String PROPERTY = "voidcraft.captain.layout";

    private static CaptainLayoutMode session;

    /**
     * @param value the property's value, may be null
     * @return the layout it names; {@link #CLASSIC} for anything but {@code holo}
     */
    public static CaptainLayoutMode parse(String value) {
        return value != null && value.trim().toLowerCase(Locale.ROOT).equals("holo") ? HOLO : CLASSIC;
    }

    /** @return the layout this session opens: the last one chosen in it, else the property's */
    public static synchronized CaptainLayoutMode current() {
        if (session == null) {
            session = parse(System.getProperty(PROPERTY));
        }
        return session;
    }

    /** @param mode the layout to open from now on in this session */
    public static synchronized void choose(CaptainLayoutMode mode) {
        session = Objects.requireNonNull(mode, "mode");
    }
}

package dev.voidcraft.application.damage;

import java.util.Locale;
import java.util.Optional;

/**
 * What the server's damage protection does with a ship nobody has claimed (ADR-0067 D6).
 *
 * <p>A claim — the operator's file, or a scope a trusted server system opened for a ship it built —
 * always decides for the ship it names. This setting decides only for every other ship: which, on a
 * server with no claim file, is every ship a player built. Protecting them all by default meant a
 * player could arm a ship, lock a target and fire, and nothing would happen to either ship, with no
 * word to say why; the operator's remedy (a claim naming the target's ship key) was undiscoverable
 * from inside the game.
 */
public enum UnclaimedShips {
    /** Every hit on an unclaimed ship is refused ({@code PROTECTION_UNCONFIGURED} or {@code CLAIM_UNKNOWN}). */
    PROTECTED,
    /**
     * An unclaimed ship takes hits from any server-attributed attacker. A hit with no attributed
     * attacker is still refused as {@code ATTACKER_UNKNOWN}, and a claimed ship still answers only to
     * its claim.
     */
    OPEN;

    /** The system property an operator selects this with: {@code open} or {@code protected}. */
    public static final String PROPERTY = "voidcraft.damage.unclaimed";

    /** The production default: an unclaimed ship can be fought. */
    public static final UnclaimedShips DEFAULT = OPEN;

    /**
     * The setting by name.
     *
     * @param name {@code open} or {@code protected}, case-insensitive
     * @return the setting, empty for any other name
     */
    public static Optional<UnclaimedShips> named(String name) {
        return switch (name == null ? "" : name.trim().toLowerCase(Locale.ROOT)) {
            case "open" -> Optional.of(OPEN);
            case "protected" -> Optional.of(PROTECTED);
            default -> Optional.empty();
        };
    }

    /**
     * The operator's choice, read from {@link #PROPERTY}: {@link #DEFAULT} when unset, and
     * {@link #PROTECTED} for any value that is neither {@code open} nor {@code protected} — a typo
     * such as {@code protect} must not quietly open every ship.
     *
     * @return the setting
     */
    public static UnclaimedShips fromSystemProperty() {
        String raw = System.getProperty(PROPERTY);
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        return named(raw).orElse(PROTECTED);
    }
}

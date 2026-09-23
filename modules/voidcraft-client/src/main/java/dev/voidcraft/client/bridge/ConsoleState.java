package dev.voidcraft.client.bridge;

/**
 * The state vocabulary every bridge console reads from, shared by {@link ConsolePalette}.
 *
 * <p>This is not the four-step {@code AlertLevel} ramp {@link AlertPalette} already serves (that
 * stays exactly what it is, ship-wide alert only); it is the broader set of states a console
 * widget, row, or contact can be in. {@link ConsolePalette} derives {@link #NORMAL}, {@link
 * #WARNING}, {@link #CRITICAL}, {@link #FRIENDLY}, {@link #HOSTILE}, and {@link
 * #UNKNOWN_AFFILIATION} from {@link AlertPalette}'s own ramp rather than a second one, so a
 * colour-safe viewer sees one consistent severity ramp everywhere on the bridge; the remaining
 * five states have no severity equivalent and get their own colours.
 */
public enum ConsoleState {
    /** Steady, in-range, nothing to report. */
    NORMAL,
    /** Actively chosen or targeted by this viewer. */
    SELECTED,
    /** Offline, unpowered, or otherwise not answering — Issue #19's "NO SIGNAL" case. */
    DISABLED,
    /** Out of the comfortable range but not yet dangerous. */
    WARNING,
    /** Dangerous, damaging, or demanding immediate action. */
    CRITICAL,
    /** Held by a completed acquisition or command (a target lock, a latched control). */
    LOCKED,
    /** Once-good data that has aged past being trustworthy. */
    STALE,
    /** Known and not hostile. */
    FRIENDLY,
    /** Known and hostile. */
    HOSTILE,
    /**
     * Known to be neither side (Issue #216's conformal overlay). Not a severity, so it has its own
     * colour rather than borrowing {@link #NORMAL}'s, which is {@link #FRIENDLY}'s.
     */
    NEUTRAL,
    /** Not yet classified either way. */
    UNKNOWN_AFFILIATION
}

package dev.voidcraft.client.bridge;

import java.util.Locale;
import java.util.Objects;

/**
 * Issue #148's one console visual language: the palette half. Every bridge station screen reads
 * colour from here rather than declaring its own — {@code EngineeringConsoleScreen} and {@code
 * HelmConsoleScreen} each shipped a slightly different {@code PANEL_BG}/{@code PANEL_BORDER} and a
 * byte-for-byte duplicate {@code alertColor(int)} before this existed.
 *
 * <p>Chrome colours ({@link #BACKGROUND}, {@link #BAR_TRACK}) and typography colours ({@link
 * #TEXT_PRIMARY}, {@link #TEXT_INFO}, {@link #TEXT_UNIT}) are fixed: dark background, restrained
 * cyan/blue for system information, white for high-value readings, matching the issue's palette
 * bullet. A console's own accent hue (Engineering's amber, Helm's cyan) is not here — that stays
 * the one thing that tells the two stations apart, passed by the caller into {@link
 * ConsoleTypography#HEADING} drawing and the panel border.
 *
 * <p>{@link #stateArgb} is the state-vocabulary half: it builds on {@link AlertPalette} rather
 * than beside it for every state that is really a severity ({@link ConsoleState#NORMAL}, {@link
 * ConsoleState#WARNING}, {@link ConsoleState#CRITICAL}) or an affiliation read as one ({@link
 * ConsoleState#FRIENDLY}, {@link ConsoleState#HOSTILE}, {@link
 * ConsoleState#UNKNOWN_AFFILIATION}), so a colour-safe viewer sees exactly one ramp on the whole
 * bridge instead of this module inventing a second, slightly different one. The remaining states
 * — {@link ConsoleState#SELECTED}, {@link ConsoleState#DISABLED}, {@link ConsoleState#LOCKED},
 * {@link ConsoleState#STALE}, {@link ConsoleState#NEUTRAL} — are not severities, so they get their own
 * colours, still with a colour-safe variant. Neutral is its own colour rather than {@code NORMAL}'s,
 * because {@code NORMAL} is drawn as {@code FRIENDLY}, and a neutral contact must never read as a
 * friend (Issue #216).
 *
 * <p>{@link #cueKey} is the non-colour half {@link AccessibilityConfig#colorSafePalette()} needs:
 * every state resolves to a lang key with a short cue string, so a colour-safe viewer never has to
 * tell two states apart by hue alone even where the console draws nothing but a filled bar.
 */
public final class ConsolePalette {

    /** The dark console background every bridge station panel shares. */
    public static final int BACKGROUND = 0xE605121C;

    /** The unfilled track a bar or gauge draws under its fill. */
    public static final int BAR_TRACK = 0xFF0B2230;

    /** High-value readings: the number a crew member actually reads. */
    public static final int TEXT_PRIMARY = 0xFFE8FCFF;

    /** Restrained cyan/blue for system information: labels, secondary readouts. */
    public static final int TEXT_INFO = 0xFF86DDF5;

    /** Units and the least important text on a row. */
    public static final int TEXT_UNIT = 0xFF58A2BC;

    /**
     * The fill colour for a gauge that reads a quantity rather than a severity (coolant reserve,
     * a fuel or charge level) — restrained cyan/blue for system information, never drawn from the
     * state ramp because running low is not, by itself, a warning.
     */
    public static final int INFO_FILL = 0xFF2BC8F0;

    private static final int SELECTED_DEFAULT = 0xFF60C0FF;
    private static final int SELECTED_SAFE = 0xFF56B4E9;
    private static final int DISABLED_DEFAULT = 0xFF6A6F78;
    private static final int DISABLED_SAFE = 0xFF6A6F78;
    private static final int LOCKED_DEFAULT = 0xFFB080FF;
    private static final int LOCKED_SAFE = 0xFFCC79A7;
    private static final int STALE_DEFAULT = 0xFF808A94;
    private static final int STALE_SAFE = 0xFF808A94;
    private static final int NEUTRAL_DEFAULT = 0xFFE4EAF0;
    private static final int NEUTRAL_SAFE = 0xFFFFFFFF;

    private ConsolePalette() {
    }

    /**
     * The colour one console state reads as for this viewer.
     *
     * @param state the state being drawn
     * @param config the viewer's accessibility settings
     * @return a packed opaque {@code 0xAARRGGBB} value
     */
    public static int stateArgb(ConsoleState state, AccessibilityConfig config) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(config, "config");
        return switch (state) {
            case NORMAL, FRIENDLY -> AlertPalette.levelArgb(0, config);
            case UNKNOWN_AFFILIATION -> AlertPalette.levelArgb(1, config);
            case WARNING -> AlertPalette.levelArgb(2, config);
            case CRITICAL, HOSTILE -> AlertPalette.levelArgb(3, config);
            case SELECTED -> config.colorSafePalette() ? SELECTED_SAFE : SELECTED_DEFAULT;
            case DISABLED -> config.colorSafePalette() ? DISABLED_SAFE : DISABLED_DEFAULT;
            case LOCKED -> config.colorSafePalette() ? LOCKED_SAFE : LOCKED_DEFAULT;
            case STALE -> config.colorSafePalette() ? STALE_SAFE : STALE_DEFAULT;
            case NEUTRAL -> config.colorSafePalette() ? NEUTRAL_SAFE : NEUTRAL_DEFAULT;
        };
    }

    /**
     * The colour one typography role draws with, independent of any console state.
     *
     * @param role the text's role on the panel
     * @return a packed opaque {@code 0xAARRGGBB} value
     */
    public static int textArgb(ConsoleTypography role) {
        Objects.requireNonNull(role, "role");
        return switch (role) {
            case HEADING, VALUE -> TEXT_PRIMARY;
            case LABEL -> TEXT_INFO;
            case UNIT -> TEXT_UNIT;
        };
    }

    /**
     * The lang key for this state's non-colour cue, so a colour-safe viewer is never told two
     * states apart by hue alone even where nothing else on the row carries a word.
     *
     * @param state the state being drawn
     * @return a namespaced identifier a presentation layer can localize
     */
    public static String cueKey(ConsoleState state) {
        Objects.requireNonNull(state, "state");
        return "voidcraft.console.state." + state.name().toLowerCase(Locale.ROOT) + ".cue";
    }
}

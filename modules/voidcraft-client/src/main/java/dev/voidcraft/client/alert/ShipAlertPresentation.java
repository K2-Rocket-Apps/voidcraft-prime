package dev.voidcraft.client.alert;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns a {@link ShipAlertBoard.Display} into what a HUD or a console strip draws — and is the one
 * place Issue #161 honours {@link AccessibilityConfig}.
 *
 * <p>Both the combat HUD and every station's alert strip draw from {@link #frame}, so no surface
 * re-decides a colour, a pulse, a movement or whether a severity is spelled out:
 *
 * <ul>
 *   <li><b>Colour</b> — {@link AlertPalette}, so a colour-safe viewer gets the Okabe–Ito ramp the
 *       console borders already use.
 *   <li><b>Flash</b> — a critical header pulses; a reduced-flash viewer gets it steady at full
 *       strength, dampened rather than dropped.
 *   <li><b>Motion</b> — a newly shown row slides in over {@link #SLIDE_TICKS}; a reduced-motion viewer
 *       gets it in place at once.
 *   <li><b>Text alternative</b> — with {@link AccessibilityConfig#textAlternatives()} on (the
 *       default) every row and the header carry their severity as a word, so colour is never the
 *       only channel. Off, the severity is still carried by the header's word.
 * </ul>
 *
 * <p>Shake is deliberately not an alert effect: {@code ShieldImpactHud} already shakes for the
 * impact itself, and a second shake source for the same hit would double it.
 */
public final class ShipAlertPresentation {

    /** How long a newly shown row takes to slide into place. */
    public static final int SLIDE_TICKS = 6;

    /** How far, in GUI pixels, a row starts from its resting place. */
    public static final int SLIDE_PIXELS = 24;

    /** One full critical pulse, in client ticks. */
    public static final int PULSE_TICKS = 18;

    private static final String[] LEVEL_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    private final Map<ShipAlertKind, Long> firstShown = new EnumMap<>(ShipAlertKind.class);

    /**
     * Builds one surface's frame and records which rows are new for the slide-in.
     *
     * @param display what the board says is live and fits
     * @param config the viewer's accessibility settings
     * @param clientTick the current client tick
     * @return the frame to draw
     */
    public Frame frame(ShipAlertBoard.Display display, AccessibilityConfig config, long clientTick) {
        Objects.requireNonNull(display, "display");
        Objects.requireNonNull(config, "config");
        firstShown.keySet().removeIf(kind -> display.levelOf(kind).isEmpty());
        List<Row> rows = new ArrayList<>(display.rows().size());
        for (ShipAlertEntry entry : display.rows()) {
            long since = clientTick - firstShown.computeIfAbsent(entry.kind(), ignored -> clientTick);
            rows.add(new Row(
                    entry.kind().translationKey(),
                    entry.count(),
                    entry.subject().map(ShipAlertPresentation::labelOf),
                    levelKey(entry.level()),
                    config.textAlternatives(),
                    AlertPalette.levelArgb(entry.level().ordinal(), config),
                    slideOffset(since, config)));
        }
        AlertLevel ship = display.shipLevel();
        return new Frame(
                levelKey(ship),
                AlertPalette.levelArgb(ship.ordinal(), config),
                headerIntensity(ship, config, clientTick),
                List.copyOf(rows),
                display.hidden());
    }

    /**
     * How strongly the ship-level header is lit this tick.
     *
     * @param level the ship's level
     * @param config the viewer's settings
     * @param clientTick the current tick
     * @return 1.0 steady; a pulse between 0.45 and 1.0 at critical unless flash is reduced
     */
    public static double headerIntensity(AlertLevel level, AccessibilityConfig config, long clientTick) {
        if (level != AlertLevel.CRITICAL || config.flashReduced()) {
            return 1.0;
        }
        double phase = (clientTick % PULSE_TICKS) / (double) PULSE_TICKS;
        return 0.45 + 0.55 * (0.5 + 0.5 * Math.cos(phase * Math.PI * 2.0));
    }

    /**
     * How far a row sits from its resting place.
     *
     * @param ticksShown client ticks since the row was first shown
     * @param config the viewer's settings
     * @return pixels to the right of rest; zero under reduced motion or once settled
     */
    public static int slideOffset(long ticksShown, AccessibilityConfig config) {
        if (config.motionReduced() || ticksShown >= SLIDE_TICKS || ticksShown < 0) {
            return 0;
        }
        double remaining = 1.0 - ticksShown / (double) SLIDE_TICKS;
        return (int) Math.round(SLIDE_PIXELS * remaining * remaining);
    }

    /**
     * The translation key a level is spelled with.
     *
     * @param level the level
     * @return its key
     */
    public static String levelKey(AlertLevel level) {
        return LEVEL_KEYS[Math.min(level.ordinal(), LEVEL_KEYS.length - 1)];
    }

    /**
     * How a subject is spelled: a translation key and its arguments.
     *
     * @param subject an own-ship subject
     * @return its label
     */
    public static Label labelOf(ShipAlertSubject subject) {
        Objects.requireNonNull(subject, "subject");
        return switch (subject.type()) {
            case REGION -> new Label("voidcraft.shields.region."
                    + subject.shieldRegion().orElseThrow().name().toLowerCase(Locale.ROOT), List.of());
            case CELL -> {
                BlockCell cell = subject.cell().orElseThrow();
                yield new Label("voidcraft.ship_alert.subject.cell",
                        List.of(Integer.toString(cell.x()), Integer.toString(cell.y()),
                                Integer.toString(cell.z())));
            }
            case COMPONENT, REACTOR, NETWORK, CONNECTION -> new Label(
                    "voidcraft.ship_alert.subject." + subject.type().name().toLowerCase(Locale.ROOT),
                    List.of(Long.toString(subject.id())));
            case NONE -> throw new IllegalArgumentException("a subject always names something");
        };
    }

    /**
     * A translatable label.
     *
     * @param key the translation key
     * @param args its arguments, already formatted
     */
    public record Label(String key, List<String> args) {

        public Label {
            Objects.requireNonNull(key, "key");
            args = List.copyOf(Objects.requireNonNull(args, "args"));
        }
    }

    /**
     * One alert row as drawn.
     *
     * @param kindKey the alert's translation key
     * @param count how many occurrences it aggregates; drawn as "×n" above one
     * @param subject what it names, when this observer may see that
     * @param levelKey its severity's translation key
     * @param spellLevel whether the severity word is drawn beside it (the text alternative)
     * @param colorArgb its colour
     * @param slidePixels how far from rest it is drawn this tick
     */
    public record Row(
            String kindKey,
            int count,
            Optional<Label> subject,
            String levelKey,
            boolean spellLevel,
            int colorArgb,
            int slidePixels) {

        public Row {
            Objects.requireNonNull(kindKey, "kindKey");
            Objects.requireNonNull(subject, "subject");
            Objects.requireNonNull(levelKey, "levelKey");
        }
    }

    /**
     * One surface's whole frame.
     *
     * @param shipLevelKey the ship-level word, always drawn
     * @param shipLevelArgb its colour
     * @param headerIntensity how brightly the header is lit this tick
     * @param rows the alert rows
     * @param hidden how many further alerts are summarised as "+n more"
     */
    public record Frame(
            String shipLevelKey, int shipLevelArgb, double headerIntensity, List<Row> rows, int hidden) {

        public Frame {
            Objects.requireNonNull(shipLevelKey, "shipLevelKey");
            rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        }
    }
}

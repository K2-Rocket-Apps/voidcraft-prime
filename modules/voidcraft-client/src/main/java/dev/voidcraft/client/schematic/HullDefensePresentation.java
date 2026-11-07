package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What the Master Systems Display's Defense mode shows (ADR-0158), decided without a client: the card's sections, the
 * Overview's lines about the hull's defenses, the colour and animation of every defense mark on the hologram, and how
 * strongly the stealth field veils the hologram itself.
 *
 * <p>Everything is read from one {@link SystemsHullDefense}, the Defense console's own report at display resolution;
 * nothing is inferred. A hull without defense hardware says so rather than reading as unpolarized.
 */
public final class HullDefensePresentation {

    /** The polarized plating's lattice, a cold blue-white so it reads as a coating, not a shield bubble. */
    public static final int PLATING_RGB = 0x7CC8FF;

    /** An emitter's core and reach. */
    public static final int EMITTER_RGB = 0x58E8FF;

    /** A breach field holding a hole shut. */
    public static final int FIELD_RGB = 0x40FFE0;

    /** The stealth field: the cloaking devices and the signature ring. */
    public static final int STEALTH_RGB = 0xB48CFF;

    /** The camouflage field's own tint: the colour-matched ghost. */
    public static final int CAMO_RGB = 0x7CFFB0;

    private static final int WARN_RGB = 0xFFB030;
    private static final int DOWN_RGB = 0xFF3848;
    private static final int OFF_RGB = 0x707884;

    /** Emitter rows the card lists before counting the rest. */
    public static final int EMITTER_ROWS = 3;

    /** Breach field rows the card lists before counting the rest. */
    public static final int FIELD_ROWS = 4;

    /** Below this stability the stealth field is unstable, in permille. */
    public static final int UNSTABLE_PERMILLE = 500;

    /** Below this stability the stealth field is straining, in permille. */
    public static final int STRAINED_PERMILLE = 900;

    private HullDefensePresentation() {
    }

    /**
     * The Defense card's sections: the plating, the stealth field, then the emitters and breach fields.
     *
     * @param projection the hull
     * @return the sections, in order
     */
    public static List<Section> sections(ShipSystemsProjection projection) {
        Objects.requireNonNull(projection, "projection");
        if (projection.defense().isEmpty()) {
            return List.of(new Section(ConsoleText.of("voidcraft.systems.section.defense"), List.of(
                    new TextRow(ConsoleText.of("voidcraft.systems.defense.none"), ConsoleState.DISABLED))));
        }
        SystemsHullDefense defense = projection.defense().get();
        return List.of(platingSection(defense), stealthSection(defense), fieldsSection(defense));
    }

    private static Section platingSection(SystemsHullDefense defense) {
        List<Row> rows = new ArrayList<>();
        for (SystemsHullDefense.Section section : defense.sections()) {
            ConsoleText region = sectionName(section.region());
            ConsoleState state = sectionState(section);
            ConsoleText label = switch (section.state()) {
                case OFF -> ConsoleText.of("voidcraft.systems.defense.section_word", region,
                        ConsoleText.of("voidcraft.systems.defense.section_state.off"));
                case DEPLETED, FAILING -> ConsoleText.of("voidcraft.systems.defense.section_word", region,
                        ConsoleText.of(SystemsDisplayPresentation.keyOf("voidcraft.systems.defense.section_state",
                                section.state())));
                case SPREADING, ACTIVE -> section.paused()
                        ? ConsoleText.of("voidcraft.systems.defense.section_paused", region,
                                section.chargePermille() / 10)
                        : ConsoleText.of("voidcraft.systems.defense.section", region, section.chargePermille() / 10);
            };
            rows.add(new BarRow(label, section.chargePermille(), state));
        }
        ConsoleText title = defense.polarized()
                ? ConsoleText.of("voidcraft.systems.section.polarization_on", defense.powerLevel())
                : ConsoleText.of("voidcraft.systems.section.polarization_off");
        return new Section(title, rows);
    }

    private static Section stealthSection(SystemsHullDefense defense) {
        SystemsHullDefense.Stealth stealth = defense.stealth();
        List<Row> rows = new ArrayList<>();
        if (defense.devices().isEmpty() && defense.omittedDevices() == 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.no_devices"), ConsoleState.DISABLED));
        } else {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.stealth_line", modeName(stealth.mode()),
                    phaseName(stealth.phase())), stealth.engaged() ? stealthState(stealth) : ConsoleState.NORMAL));
            if (timed(stealth.phase())) {
                rows.add(new BarRow(ConsoleText.of("voidcraft.systems.defense.progress",
                        stealth.progressPermille() / 10), stealth.progressPermille(), ConsoleState.NORMAL));
            }
            if (stealth.engaged()) {
                rows.add(new BarRow(ConsoleText.of("screen.voidcraft.defense.stealth.concealment",
                        stealth.concealmentPermille() / 10), stealth.concealmentPermille(), ConsoleState.NORMAL));
                rows.add(new BarRow(ConsoleText.of("screen.voidcraft.defense.stealth.load",
                        stealth.loadPermille() / 10), stealth.loadPermille(), loadState(stealth.loadPermille())));
                rows.add(new BarRow(ConsoleText.of("screen.voidcraft.defense.stealth.stability",
                        stealth.stabilityPermille() / 10), stealth.stabilityPermille(),
                        stabilityState(stealth.stabilityPermille())));
            }
            int online = 0;
            for (SystemsHullDefense.Device device : defense.devices()) {
                if (device.online()) {
                    online++;
                }
            }
            int total = defense.devices().size() + defense.omittedDevices();
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.devices", online, total,
                    stealth.ratingKilonewtons()), online == total ? ConsoleState.NORMAL
                            : online == 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING));
            if (stealth.weaponsLocked()) {
                rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.weapons_locked"),
                        ConsoleState.WARNING));
            }
            stealth.lastFault().ifPresent(fault -> rows.add(new TextRow(ConsoleText.of(
                    "voidcraft.systems.defense.fault", ConsoleText.of(SystemsDisplayPresentation.keyOf(
                            "voidcraft.systems.defense.fault", fault))), ConsoleState.WARNING)));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.stealth"), rows);
    }

    private static Section fieldsSection(SystemsHullDefense defense) {
        List<Row> rows = new ArrayList<>();
        int emitters = defense.emitters().size() + defense.omittedEmitters();
        if (emitters == 0) {
            rows.add(new TextRow(ConsoleText.of("screen.voidcraft.defense.no_emitters"), ConsoleState.WARNING));
        } else {
            int online = defense.emittersOnline();
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.emitters", online, emitters),
                    online == emitters ? ConsoleState.NORMAL : online == 0 ? ConsoleState.CRITICAL
                            : ConsoleState.WARNING));
            List<SystemsHullDefense.Emitter> worst = new ArrayList<>(defense.emitters());
            worst.sort((a, b) -> Integer.compare(emitterRank(b), emitterRank(a)));
            for (SystemsHullDefense.Emitter emitter : worst.subList(0, Math.min(EMITTER_ROWS, worst.size()))) {
                rows.add(new BarRow(ConsoleText.of("voidcraft.systems.defense.emitter", gradeName(emitter.grade()),
                        emitterWord(emitter), Math.min(999, emitter.heatPermille() / 10)),
                        emitter.heatPermille(), emitterState(emitter)));
            }
            int unlisted = worst.size() - Math.min(EMITTER_ROWS, worst.size()) + defense.omittedEmitters();
            if (unlisted > 0) {
                rows.add(new TextRow(ConsoleText.of("voidcraft.systems.omitted", unlisted), ConsoleState.NORMAL));
            }
        }
        int fields = defense.fields().size() + defense.omittedFields();
        if (fields == 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.no_fields"), ConsoleState.NORMAL));
        } else {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.defense.fields", defense.fieldsUp(), fields),
                    fieldsState(defense)));
            for (SystemsHullDefense.Field field : defense.fields().subList(0,
                    Math.min(FIELD_ROWS, defense.fields().size()))) {
                ConsoleText label = field.phase() == BreachFieldPhase.COLLAPSED && field.recoverSeconds() > 0
                        ? ConsoleText.of("voidcraft.systems.defense.field_recovering", field.id(),
                                field.recoverSeconds())
                        : ConsoleText.of("voidcraft.systems.defense.field", field.id(), fieldPhaseName(field.phase()),
                                field.cells());
                rows.add(new BarRow(label, field.integrityPermille(), fieldState(field)));
            }
            int unlisted = defense.fields().size() - Math.min(FIELD_ROWS, defense.fields().size())
                    + defense.omittedFields();
            if (unlisted > 0) {
                rows.add(new TextRow(ConsoleText.of("voidcraft.systems.omitted", unlisted), ConsoleState.NORMAL));
            }
        }
        if (defense.demandWatts() > 0) {
            int served = SystemsDisplayPresentation.permille(defense.servedWatts(), defense.demandWatts());
            rows.add(new BarRow(ConsoleText.of("voidcraft.systems.defense.draw",
                    SystemsDisplayPresentation.watts(defense.servedWatts()),
                    SystemsDisplayPresentation.watts(defense.demandWatts())), served,
                    SystemsDisplayPresentation.supplyState(served)));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.hull_fields"), rows);
    }

    /**
     * The Overview's lines about the hull's defenses: a stealth field doing anything, and whether it holds the weapons.
     *
     * @param projection the hull
     * @return the lines, none when the hull is neither hiding nor without power for its fields
     */
    public static List<Row> priorityRows(ShipSystemsProjection projection) {
        Objects.requireNonNull(projection, "projection");
        if (projection.defense().isEmpty()) {
            return List.of();
        }
        SystemsHullDefense defense = projection.defense().get();
        SystemsHullDefense.Stealth stealth = defense.stealth();
        List<Row> rows = new ArrayList<>();
        if (stealth.engaged()) {
            rows.add(new TextRow(ConsoleText.of(stealth.weaponsLocked() ? "voidcraft.systems.priority.stealth_locked"
                    : "voidcraft.systems.priority.stealth", modeName(stealth.mode()), phaseName(stealth.phase())),
                    stealth.weaponsLocked() ? ConsoleState.WARNING : stealthState(stealth)));
        }
        return rows;
    }

    /**
     * The state one section reads in.
     *
     * @param section the section
     * @return disabled when off, critical when depleted, warning when failing or paused low, else by its charge
     */
    public static ConsoleState sectionState(SystemsHullDefense.Section section) {
        Objects.requireNonNull(section, "section");
        return switch (section.state()) {
            case OFF -> ConsoleState.DISABLED;
            case DEPLETED -> ConsoleState.CRITICAL;
            case FAILING -> ConsoleState.WARNING;
            case SPREADING, ACTIVE -> SystemsDisplayPresentation.chargeState(section.chargePermille());
        };
    }

    /**
     * The state the stealth field reads in while it is doing anything.
     *
     * @param stealth the field
     * @return critical while unstable, warning while straining, normal otherwise
     */
    public static ConsoleState stealthState(SystemsHullDefense.Stealth stealth) {
        Objects.requireNonNull(stealth, "stealth");
        return stealth.engaged() ? stabilityState(stealth.stabilityPermille()) : ConsoleState.NORMAL;
    }

    /**
     * @param permille stability
     * @return critical below {@link #UNSTABLE_PERMILLE}, warning below {@link #STRAINED_PERMILLE}, else normal
     */
    public static ConsoleState stabilityState(int permille) {
        return permille < UNSTABLE_PERMILLE ? ConsoleState.CRITICAL
                : permille < STRAINED_PERMILLE ? ConsoleState.WARNING : ConsoleState.NORMAL;
    }

    /**
     * @param permille the engines' load against the devices' rating
     * @return critical past the rating, warning past two fifths of it, else normal
     */
    public static ConsoleState loadState(int permille) {
        return permille > 1_000 ? ConsoleState.CRITICAL : permille > 400 ? ConsoleState.WARNING : ConsoleState.NORMAL;
    }

    /**
     * @param emitter an emitter
     * @return critical when tripped, disabled when offline, warning when hot, else normal
     */
    public static ConsoleState emitterState(SystemsHullDefense.Emitter emitter) {
        if (emitter.tripped()) {
            return ConsoleState.CRITICAL;
        }
        if (!emitter.online()) {
            return ConsoleState.DISABLED;
        }
        return emitter.heatPermille() >= 600 ? ConsoleState.WARNING : ConsoleState.NORMAL;
    }

    /**
     * @param field a breach field
     * @return critical when collapsed, warning when unstable, normal otherwise
     */
    public static ConsoleState fieldState(SystemsHullDefense.Field field) {
        return switch (field.phase()) {
            case COLLAPSED -> ConsoleState.CRITICAL;
            case UNSTABLE -> ConsoleState.WARNING;
            case FORMING, STABLE -> ConsoleState.NORMAL;
        };
    }

    private static ConsoleState fieldsState(SystemsHullDefense defense) {
        ConsoleState worst = ConsoleState.NORMAL;
        for (SystemsHullDefense.Field field : defense.fields()) {
            ConsoleState state = fieldState(field);
            if (state.ordinal() > worst.ordinal()) {
                worst = state;
            }
        }
        return worst;
    }

    /**
     * Whether a stealth phase runs for a set time, so its progress means something.
     *
     * @param phase the phase
     * @return true for dropping the shields, engaging, disengaging and recovering
     */
    public static boolean timed(StealthPhase phase) {
        return phase == StealthPhase.SHIELDS_DROPPING || phase == StealthPhase.ENGAGING
                || phase == StealthPhase.DISENGAGING || phase == StealthPhase.RECOVERY;
    }

    /**
     * The colour one section's plating lattice is drawn in, animated: a cold shimmer as bright as it is charged, a
     * sweep while the emitters spread over it, an amber flicker while a hit holds its restoring, a broken red when
     * depleted.
     *
     * @param section the section
     * @param phase where across the lattice this piece lies, any real number
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings; reduced motion stills the shimmer and sweep, reduced
     *     flashing holds the depleted flicker steady
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int platingArgb(SystemsHullDefense.Section section, double phase, double seconds,
            AccessibilityConfig config) {
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(config, "config");
        boolean still = config.motionReduced();
        double charge = section.chargePermille() / (double) ShipSystemsProjection.FULL_PERMILLE;
        return switch (section.state()) {
            case OFF -> argb(0.06, OFF_RGB);
            case DEPLETED -> {
                double flicker = config.flashReduced() || still ? 1.0
                        : Math.sin(seconds * 17.0 + phase * 2.3) > -0.2 ? 1.0 : 0.25;
                yield argb(0.5 * flicker, DOWN_RGB);
            }
            case FAILING -> argb(0.3 + (still ? 0.1 : 0.15 * Math.sin(seconds * 6.0 + phase)), WARN_RGB);
            case SPREADING -> {
                double sweep = still ? 0.5 : 0.5 + 0.5 * Math.sin(seconds * 5.0 - phase * 1.4);
                yield argb(0.18 + 0.5 * sweep * Math.max(0.3, charge), PLATING_RGB);
            }
            case ACTIVE -> {
                if (section.paused()) {
                    double beat = still ? 0.5 : 0.5 + 0.5 * Math.sin(seconds * 8.0 + phase);
                    yield argb(0.25 + 0.3 * beat, WARN_RGB);
                }
                double shimmer = still ? 0.0 : 0.16 * Math.sin(seconds * 2.2 + phase * 0.9);
                yield argb(Math.max(0.06, 0.12 + 0.62 * charge + shimmer * charge), PLATING_RGB);
            }
        };
    }

    /**
     * The colour a breach field's box glows: cyan as it holds, flickering amber while unstable, a red outline while
     * collapsed; brightening in as it forms.
     *
     * @param field the field
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int fieldArgb(SystemsHullDefense.Field field, double seconds, AccessibilityConfig config) {
        Objects.requireNonNull(field, "field");
        boolean still = config.motionReduced();
        double integrity = field.integrityPermille() / (double) ShipSystemsProjection.FULL_PERMILLE;
        return switch (field.phase()) {
            case FORMING -> argb(still ? 0.6 : 0.35 + 0.35 * (0.5 + 0.5 * Math.sin(seconds * 9.0)), FIELD_RGB);
            case STABLE -> argb(0.4 + 0.5 * integrity + (still ? 0.0 : 0.08 * Math.sin(seconds * 3.0 + field.id())),
                    FIELD_RGB);
            case UNSTABLE -> {
                double flicker = config.flashReduced() || still ? 1.0
                        : Math.sin(seconds * 21.0 + field.id()) > 0.0 ? 1.0 : 0.35;
                yield argb(0.75 * flicker, WARN_RGB);
            }
            case COLLAPSED -> argb(0.7, DOWN_RGB);
        };
    }

    /**
     * How strongly the stealth field veils the hologram's hull, and how.
     *
     * @param mode camouflage or the cloak; {@link StealthMode#OFF} for no veil
     * @param amount how far the hull is veiled, 0 not at all to 1 wholly
     * @param ripple how strongly the field's ripple sweeps the hull, 0 to 1: strongest while it engages or drops
     * @param glitch how much an unstable field tears it, 0 to 1
     */
    public record Veil(StealthMode mode, double amount, double ripple, double glitch) {

        /** No veil. */
        public static final Veil NONE = new Veil(StealthMode.OFF, 0.0, 0.0, 0.0);

        public Veil {
            Objects.requireNonNull(mode, "mode");
            amount = clamp(amount);
            ripple = clamp(ripple);
            glitch = clamp(glitch);
        }

        /**
         * This veil scaled for a mode that is not about it.
         *
         * @param strength how much of it the mode shows, 0 to 1
         * @return the scaled veil
         */
        public Veil scaled(double strength) {
            double s = clamp(strength);
            return new Veil(mode, amount * s, ripple * s, glitch * s);
        }

        private static double clamp(double value) {
            return Double.isNaN(value) ? 0.0 : Math.max(0.0, Math.min(1.0, value));
        }
    }

    /**
     * How the stealth field veils the hologram: rising as it engages, whole while it holds, falling as it drops, and
     * torn when its stability falls.
     *
     * @param defense the hull's defenses, if it has any
     * @param config the viewer's accessibility settings; reduced flashing takes the tearing out
     * @return the veil, {@link Veil#NONE} when nothing is hiding her
     */
    public static Veil veilOf(Optional<SystemsHullDefense> defense, AccessibilityConfig config) {
        Objects.requireNonNull(defense, "defense");
        Objects.requireNonNull(config, "config");
        if (defense.isEmpty()) {
            return Veil.NONE;
        }
        SystemsHullDefense.Stealth stealth = defense.get().stealth();
        if (stealth.mode() == StealthMode.OFF || !stealth.engaged()) {
            return Veil.NONE;
        }
        double progress = stealth.progressPermille() / (double) ShipSystemsProjection.FULL_PERMILLE;
        double amount;
        double ripple;
        switch (stealth.phase()) {
            case SHIELDS_DROPPING -> {
                amount = 0.08;
                ripple = 0.4 * progress;
            }
            case ENGAGING -> {
                amount = progress;
                ripple = 1.0;
            }
            case ACTIVE -> {
                amount = 1.0;
                ripple = 0.3;
            }
            case DISENGAGING -> {
                amount = 1.0 - progress;
                ripple = 1.0;
            }
            default -> {
                amount = 0.0;
                ripple = 0.0;
            }
        }
        double glitch = config.flashReduced() ? 0.0
                : Math.max(0.0, (STRAINED_PERMILLE - stealth.stabilityPermille()) / (double) STRAINED_PERMILLE);
        return new Veil(stealth.mode(), amount, ripple, glitch);
    }

    /** @return the translation key naming a section, as the Defense console names it */
    public static ConsoleText sectionName(ShieldRegion region) {
        return ConsoleText.of(SystemsDisplayPresentation.keyOf("screen.voidcraft.defense.section", region));
    }

    /** @return the stealth mode's name, as the Defense console names it */
    public static ConsoleText modeName(StealthMode mode) {
        return ConsoleText.of(SystemsDisplayPresentation.keyOf("screen.voidcraft.defense.mode", mode));
    }

    /** @return the stealth phase's name, as the Defense console names it */
    public static ConsoleText phaseName(StealthPhase phase) {
        return ConsoleText.of(SystemsDisplayPresentation.keyOf("screen.voidcraft.defense.phase", phase));
    }

    /** @return a field phase's name, as the Defense console names it */
    public static ConsoleText fieldPhaseName(BreachFieldPhase phase) {
        return ConsoleText.of(SystemsDisplayPresentation.keyOf("screen.voidcraft.defense.field_phase", phase));
    }

    /** @return a component class's name, as the Defense console names it */
    public static ConsoleText gradeName(dev.voidcraft.model.component.ComponentGrade grade) {
        return ConsoleText.of("screen.voidcraft.defense.grade." + grade.name().toLowerCase(Locale.ROOT));
    }

    /** @return an emitter's state as the Defense console words it */
    public static ConsoleText emitterWord(SystemsHullDefense.Emitter emitter) {
        return ConsoleText.of(emitter.tripped() ? "screen.voidcraft.defense.emitter.tripped"
                : emitter.online() ? "screen.voidcraft.defense.emitter.online"
                        : "screen.voidcraft.defense.emitter.offline");
    }

    private static int emitterRank(SystemsHullDefense.Emitter emitter) {
        return emitter.tripped() ? 3000 : !emitter.online() ? 2000 : emitter.heatPermille();
    }

    /**
     * Whether a section is doing anything worth drawing.
     *
     * @param section a section
     * @return false only when it is off
     */
    public static boolean lit(SystemsHullDefense.Section section) {
        return section.state() != SectionState.OFF;
    }

    private static int argb(double alpha, int rgb) {
        int a = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255.0);
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}

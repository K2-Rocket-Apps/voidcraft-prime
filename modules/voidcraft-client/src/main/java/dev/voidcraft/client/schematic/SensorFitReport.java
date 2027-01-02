package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayChips.Chip;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.survey.SurveyInstrumentClasses;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the ship can really see with, as the Captain's seat is told it: each kind of sensor she carries, how many of
 * them work, why the others do not, and what the kind sees.
 *
 * <p><b>Working means what the server's own rules mean.</b> A sweep array (search, survey, fire-control, structural,
 * long-range) contributes to the sweep only while it is served power, is neither destroyed nor knocked out, and holds
 * at least its type's least working health ({@code SensorSuiteMath.contributes}); below full health it still sweeps,
 * with a weaker return. A survey instrument (planet, far planet, solar system, space sensor) works on the same three
 * conditions against its class's own least health ({@code SpaceSurveyService.working}). A warp scanner reads while it
 * is not destroyed, not knocked out, at half its health or more, and served ({@code WarpScannerTypes.blindness}).
 * Served is what the last power solve gave it, not what it asked for: any share at all counts, and a row with no
 * feed is a component the solve did not serve.
 *
 * <p>The feed carries health rounded to the nearest 10 permille, and every least health is a multiple of 10, so a
 * reading exactly at a kind's least health may be up to 5 permille under it on the server, where it reads nothing,
 * or up to 5 over it, where it works. Such a sensor is <em>at its limit</em>: it is said so, drawn as a warning, and
 * never counted as working, so it is never the proof that she can see. A reading one step above the least health is
 * at least 5 permille over it and works; one step below is at least 5 under it and does not.
 *
 * <p>What the seat is not sent is never filled in: an array's heat is not on the Captain's feed, so an array shut
 * down by its own heat reads as working here until it is damaged or unfed; the arrays' modes are Science's and reach
 * this seat only when its role is granted sensors; and a hull whose component list was capped says how many parts it
 * could not list rather than claiming it carries none.
 *
 * <p>The ship sees other ships only through her sweep arrays. A ship with none working is <em>blind</em>: whatever
 * her report still holds is what others shared with her or what she last saw, and it is said so, never as an empty
 * sky.
 *
 * @param picture what she can see with, in one word
 * @param fits each kind she carries, in {@link Kind} order
 * @param omittedComponents parts of the hull the systems feed could not list
 * @param modes how many sweep arrays Science has set to each mode, when this seat is sent them
 * @param contacts what the seat's own sensor report holds, when it has one
 * @param blindBy the commonest reason the sweep arrays are down, while she is blind
 */
public record SensorFitReport(Picture picture, List<Fit> fits, int omittedComponents, Optional<Modes> modes,
        Optional<Contacts> contacts, Optional<Fault> blindBy) {

    private static final String PREFIX = "voidcraft.captain.sensors.";
    private static final String TYPE_PREFIX = "voidcraft:sensor/";

    public SensorFitReport {
        Objects.requireNonNull(picture, "picture");
        fits = List.copyOf(fits);
        Objects.requireNonNull(modes, "modes");
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(blindBy, "blindBy");
        if (omittedComponents < 0) {
            throw new IllegalArgumentException("omittedComponents must not be negative");
        }
    }

    /** What a kind of sensor looks at. */
    public enum Family {
        /** Other ships: the sweep, and so the contacts on the display. */
        SHIP,
        /** Planets, stars and the things in space that are not ships. */
        SURVEY,
        /** Ships forming warp fields. */
        WARP
    }

    /** Every kind of sensor a hull can carry, by its component type. */
    public enum Kind {
        SEARCH_ARRAY(Family.SHIP, 200),
        SURVEY_ARRAY(Family.SHIP, 300),
        FIRE_CONTROL_ARRAY(Family.SHIP, 250),
        STRUCTURAL_SCANNER(Family.SHIP, 250),
        LONG_RANGE_ARRAY(Family.SHIP, 300),
        PLANET_SCANNER(Family.SURVEY, 0),
        DEEP_PLANET_SCANNER(Family.SURVEY, 0),
        STELLAR_SCANNER(Family.SURVEY, 0),
        SPACE_SENSOR(Family.SURVEY, 0),
        WARP_SCANNER(Family.WARP, 500);

        private final Family family;
        private final int sweepLeastHealth;

        /**
         * @param family what it looks at
         * @param sweepLeastHealth a sweep array's least working health, which its type keeps in every class (the
         *     sweep's tuning table; pinned against it by {@code SensorFitRulesTest}), or the warp scanner's half
         */
        Kind(Family family, int sweepLeastHealth) {
            this.family = family;
            this.sweepLeastHealth = sweepLeastHealth;
        }

        /** @return what it looks at */
        public Family family() {
            return family;
        }

        /** @return its component type id */
        public String typeId() {
            return TYPE_PREFIX + name().toLowerCase(Locale.ROOT);
        }

        /**
         * @param typeId a component type id
         * @return the kind of sensor it is, empty for anything else
         */
        public static Optional<Kind> ofType(String typeId) {
            Objects.requireNonNull(typeId, "typeId");
            for (Kind kind : values()) {
                if (kind.typeId().equals(typeId)) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }

        /**
         * @param grade the component's class
         * @return the health, in permille, below which this kind reads nothing
         */
        public int leastHealthPermille(ComponentGrade grade) {
            Objects.requireNonNull(grade, "grade");
            return family == Family.SURVEY
                    ? SurveyInstrumentClasses.Kind.valueOf(name()).tuning(grade).minimumHealthPermille()
                    : sweepLeastHealth;
        }

        /** @return the translation key of its short name */
        public String nameKey() {
            return PREFIX + "kind." + name().toLowerCase(Locale.ROOT);
        }

        /** @return the translation key of what it sees, in a few words */
        public String seesKey() {
            return PREFIX + "sees." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why one sensor cannot be counted on, worst first: every reason but the last means it reads nothing. */
    public enum Fault {
        /** Destroyed. */
        DESTROYED(ConsoleState.CRITICAL),
        /** Knocked out: intact but out of service. */
        OFF_LINE(ConsoleState.DISABLED),
        /** Below the least health its kind works at. */
        DAMAGED(ConsoleState.WARNING),
        /** The last power solve did not serve it. */
        UNPOWERED(ConsoleState.WARNING),
        /** Fed exactly at its least health, which the feed's rounding cannot tell from just under it. */
        AT_LIMIT(ConsoleState.WARNING);

        private final ConsoleState state;

        Fault(ConsoleState state) {
            this.state = state;
        }

        /** @return the state its row is drawn in */
        public ConsoleState state() {
            return state;
        }

        /** @return the translation key of its row: how many are down for it */
        public String countKey() {
            return PREFIX + "fault." + name().toLowerCase(Locale.ROOT);
        }

        /** @return the translation key of the word naming it */
        public String reasonKey() {
            return PREFIX + "reason." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** What she can see with, in one word. */
    public enum Picture {
        /** The Captain's seat has no systems feed for her. */
        NO_FEED,
        /** She carries no sensor of any kind. */
        NO_SENSORS,
        /** She carries sensors, but none that sees ships. */
        NO_SHIP_SENSORS,
        /** The feed could not list her sensors: she may carry some beyond its cap. */
        NOT_LISTED,
        /**
         * No sweep array listed surely works, but one might: a listed one is at its limit, or the list was capped and
         * one beyond it may work.
         */
        UNCERTAIN,
        /** She carries sweep arrays and none of them works. */
        BLIND,
        /** At least one sweep array works. */
        SEEING
    }

    /**
     * One kind of sensor on her.
     *
     * @param kind the kind
     * @param fitted how many she carries
     * @param working how many of them work
     * @param weakened of those working, how many sweep with less than a whole array's return
     * @param faults why the others read nothing, by reason
     */
    public record Fit(Kind kind, int fitted, int working, int weakened, Map<Fault, Integer> faults) {

        public Fit {
            Objects.requireNonNull(kind, "kind");
            EnumMap<Fault, Integer> copy = new EnumMap<>(Fault.class);
            copy.putAll(faults);
            faults = Collections.unmodifiableMap(copy);
            int down = copy.values().stream().mapToInt(Integer::intValue).sum();
            if (fitted < 1 || working < 0 || weakened < 0 || weakened > working || working + down != fitted) {
                throw new IllegalArgumentException("a fit counts every sensor it names once");
            }
        }

        /** @return the state its count is drawn in: all working, some, or none */
        public ConsoleState state() {
            return working == fitted ? ConsoleState.NORMAL : working > 0 ? ConsoleState.WARNING : ConsoleState.CRITICAL;
        }
    }

    /**
     * The sweep arrays' modes as Science set them. The rows name arrays by key, not by place or kind, so only the
     * totals can be shown; a long-range array is listed with the mode it was set to, though it always listens.
     *
     * @param passive arrays set passive
     * @param active arrays set active
     * @param focused arrays set focused
     */
    public record Modes(int passive, int active, int focused) {

        /**
         * @param science Science's own station detail as this seat received it
         * @return the totals, empty when this seat is not sent them
         */
        public static Optional<Modes> of(ScienceStationProjection science) {
            if (science == null || !science.present()) {
                return Optional.empty();
            }
            int[] count = new int[SensorMode.values().length];
            for (ScienceStationProjection.SensorArrayRow row : science.arrays()) {
                count[row.mode().ordinal()]++;
            }
            return Optional.of(new Modes(count[SensorMode.PASSIVE.ordinal()], count[SensorMode.ACTIVE.ordinal()],
                    count[SensorMode.FOCUSED.ordinal()]));
        }
    }

    /**
     * What the seat's own sensor report holds, by where each contact came from. A lost contact is no longer plotted
     * and is not counted.
     *
     * @param own contacts her own sensors hold now: acquiring, tracked or degraded
     * @param shared contacts a crew member or an ally shared with her, held now
     * @param stale contacts long past refresh, plotted only as a memory
     */
    public record Contacts(int own, int shared, int stale) {

        /**
         * @param report the seat's sensor report
         * @return its contacts, counted
         */
        public static Contacts of(ScienceProjection report) {
            Objects.requireNonNull(report, "report");
            int own = 0;
            int shared = 0;
            int stale = 0;
            for (ContactProjection contact : report.knowledge().contacts()) {
                switch (contact.state()) {
                    case ACQUIRING, TRACKED, DEGRADED -> {
                        if (contact.provenance() == Provenance.OWN_SENSORS) {
                            own++;
                        } else {
                            shared++;
                        }
                    }
                    case STALE -> stale++;
                    default -> {
                    }
                }
            }
            return new Contacts(own, shared, stale);
        }

        /** @return every contact held now, her own and shared */
        public int held() {
            return own + shared;
        }
    }

    /**
     * The report for one ship.
     *
     * @param systems the Captain seat's systems feed for her, empty before it arrives
     * @param science Science's station detail from the seat's bridge readout, empty when the readout has not arrived
     * @param report the seat's own sensor report, empty when it has none
     * @return what she can see with
     */
    public static SensorFitReport of(Optional<ShipSystemsProjection> systems,
            Optional<ScienceStationProjection> science, Optional<ScienceProjection> report) {
        Objects.requireNonNull(systems, "systems");
        Objects.requireNonNull(science, "science");
        Objects.requireNonNull(report, "report");
        Optional<Contacts> contacts = report.map(Contacts::of);
        if (systems.isEmpty()) {
            return new SensorFitReport(Picture.NO_FEED, List.of(), 0, Optional.empty(), contacts, Optional.empty());
        }
        ShipSystemsProjection projection = systems.get();
        Map<Kind, int[]> counts = new EnumMap<>(Kind.class);
        Map<Kind, EnumMap<Fault, Integer>> faults = new EnumMap<>(Kind.class);
        for (SystemsComponentRow row : projection.components()) {
            Optional<Kind> found = Kind.ofType(projection.typeOf(row));
            if (found.isEmpty()) {
                continue;
            }
            Kind kind = found.get();
            int[] count = counts.computeIfAbsent(kind, ignored -> new int[3]);
            count[0]++;
            Optional<Fault> fault = faultOf(kind, row);
            if (fault.isPresent()) {
                faults.computeIfAbsent(kind, ignored -> new EnumMap<>(Fault.class)).merge(fault.get(), 1, Integer::sum);
            } else {
                count[1]++;
                if (kind.family() == Family.SHIP && row.healthPermille() < ShipSystemsProjection.FULL_PERMILLE) {
                    count[2]++;
                }
            }
        }
        List<Fit> fits = new ArrayList<>();
        int sweep = 0;
        int sweeping = 0;
        EnumMap<Fault, Integer> sweepFaults = new EnumMap<>(Fault.class);
        for (Map.Entry<Kind, int[]> entry : counts.entrySet()) {
            Map<Fault, Integer> down = faults.getOrDefault(entry.getKey(), new EnumMap<>(Fault.class));
            fits.add(new Fit(entry.getKey(), entry.getValue()[0], entry.getValue()[1], entry.getValue()[2], down));
            if (entry.getKey().family() == Family.SHIP) {
                sweep += entry.getValue()[0];
                sweeping += entry.getValue()[1];
                down.forEach((fault, n) -> sweepFaults.merge(fault, n, Integer::sum));
            }
        }
        int omitted = projection.omittedComponents();
        Picture picture;
        if (sweeping > 0) {
            picture = Picture.SEEING;
        } else if (sweep > 0) {
            picture = omitted > 0 || sweepFaults.containsKey(Fault.AT_LIMIT) ? Picture.UNCERTAIN : Picture.BLIND;
        } else if (omitted > 0) {
            picture = Picture.NOT_LISTED;
        } else {
            picture = fits.isEmpty() ? Picture.NO_SENSORS : Picture.NO_SHIP_SENSORS;
        }
        Optional<Fault> blindBy = Optional.empty();
        if (picture == Picture.BLIND) {
            Fault commonest = null;
            for (Map.Entry<Fault, Integer> entry : sweepFaults.entrySet()) {
                // Worst first, so a tie names the worse reason.
                if (commonest == null || entry.getValue() > sweepFaults.get(commonest)) {
                    commonest = entry.getKey();
                }
            }
            blindBy = Optional.ofNullable(commonest);
        }
        Optional<Modes> modes = sweep > 0 ? science.flatMap(Modes::of) : Optional.empty();
        return new SensorFitReport(picture, fits, omitted, modes, contacts, blindBy);
    }

    /**
     * Why one sensor reads nothing, by its own kind's rule.
     *
     * @param kind its kind
     * @param row its row on the systems feed
     * @return the reason, empty while it surely works
     */
    public static Optional<Fault> faultOf(Kind kind, SystemsComponentRow row) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(row, "row");
        if (row.state() == ComponentOperatingState.DESTROYED
                || kind.family() == Family.WARP && row.healthPermille() == 0) {
            return Optional.of(Fault.DESTROYED);
        }
        if (row.state() == ComponentOperatingState.INOPERATIVE) {
            return Optional.of(Fault.OFF_LINE);
        }
        int least = kind.leastHealthPermille(row.grade());
        if (row.healthPermille() < least) {
            return Optional.of(Fault.DAMAGED);
        }
        if (row.power().isEmpty() || row.power().get().servedPermille() == 0) {
            return Optional.of(Fault.UNPOWERED);
        }
        // Unpowered is certain and so named first; a health on the limit only may be too little.
        if (least > 0 && row.healthPermille() == least) {
            return Optional.of(Fault.AT_LIMIT);
        }
        return Optional.empty();
    }

    /** @return the one line saying what she can see with */
    public TextRow headline() {
        return switch (picture) {
            case NO_FEED -> new TextRow(ConsoleText.of("voidcraft.systems.no_feed"), ConsoleState.DISABLED);
            case NO_SENSORS -> new TextRow(ConsoleText.of(PREFIX + "none_fitted"), ConsoleState.CRITICAL);
            case NO_SHIP_SENSORS -> new TextRow(ConsoleText.of(PREFIX + "no_ship_sensors"), ConsoleState.WARNING);
            case NOT_LISTED -> new TextRow(ConsoleText.of(PREFIX + "not_listed"), ConsoleState.DISABLED);
            case UNCERTAIN -> new TextRow(ConsoleText.of(PREFIX + "uncertain"), ConsoleState.WARNING);
            case BLIND -> new TextRow(blindBy.map(fault -> ConsoleText.of(PREFIX + "blind_by",
                    ConsoleText.of(fault.reasonKey()))).orElse(ConsoleText.of(PREFIX + "blind")),
                    ConsoleState.CRITICAL);
            case SEEING -> {
                int fitted = 0;
                int working = 0;
                for (Fit fit : fits) {
                    if (fit.kind().family() == Family.SHIP) {
                        fitted += fit.fitted();
                        working += fit.working();
                    }
                }
                // A capped list counts only the arrays it names, so the figure is said to be of those.
                yield new TextRow(ConsoleText.of(PREFIX + (omittedComponents > 0 ? "seeing_listed" : "seeing"),
                        working, fitted), working == fitted ? ConsoleState.NORMAL : ConsoleState.WARNING);
            }
        };
    }

    /**
     * What the contacts on the display are, said so a blind ship's picture is never read as an empty sky. Only a
     * ship with a sweep array that surely works can be told the sky is empty; otherwise an empty report is said to
     * hold nothing, which is not the same.
     *
     * @return the lines, at least one
     */
    public List<TextRow> contactRows() {
        if (contacts.isEmpty()) {
            return List.of(new TextRow(ConsoleText.of("voidcraft.systems.contacts.no_report"), ConsoleState.DISABLED));
        }
        Contacts held = contacts.get();
        List<TextRow> rows = new ArrayList<>();
        if (picture == Picture.SEEING) {
            rows.add(held.held() == 0
                    ? new TextRow(ConsoleText.of("voidcraft.systems.contacts.none"), ConsoleState.NORMAL)
                    : new TextRow(ConsoleText.of(PREFIX + "held", held.held()), ConsoleState.WARNING));
        } else if (picture == Picture.NOT_LISTED || picture == Picture.UNCERTAIN || picture == Picture.NO_FEED) {
            // Her own sweep may be what holds them, or may not be working: the report's own figure is the truth.
            rows.add(held.held() == 0
                    ? new TextRow(ConsoleText.of(PREFIX + "holds_none"),
                            picture == Picture.UNCERTAIN ? ConsoleState.WARNING : ConsoleState.DISABLED)
                    : new TextRow(ConsoleText.of(PREFIX + "held", held.held()), ConsoleState.WARNING));
        } else {
            if (held.own() > 0) {
                // Her sweep went down since these were last refreshed; they are fading, not watched.
                rows.add(new TextRow(ConsoleText.of(PREFIX + "fading", held.own()), ConsoleState.WARNING));
            }
            if (held.held() == 0) {
                rows.add(new TextRow(ConsoleText.of(PREFIX + "sees_no_ships"), ConsoleState.CRITICAL));
            }
        }
        if (held.shared() > 0) {
            rows.add(new TextRow(ConsoleText.of(PREFIX + "shared", held.shared()), ConsoleState.WARNING));
        }
        if (held.stale() > 0) {
            rows.add(new TextRow(ConsoleText.of(PREFIX + "stale", held.stale()), ConsoleState.STALE));
        }
        return List.copyOf(rows);
    }

    /** @return the Sensors page's card: the picture, then each family she carries */
    public List<Section> sections() {
        List<Section> sections = new ArrayList<>();
        List<Row> picture = new ArrayList<>();
        picture.add(headline());
        if (this.picture != Picture.NO_FEED) {
            picture.addAll(contactRows());
        }
        if (omittedComponents > 0) {
            picture.add(new TextRow(ConsoleText.of(PREFIX + "omitted", omittedComponents), ConsoleState.DISABLED));
        }
        sections.add(new Section(ConsoleText.of(PREFIX + "section.picture"), picture));
        for (Family family : Family.values()) {
            List<Row> rows = new ArrayList<>();
            for (Fit fit : fits) {
                if (fit.kind().family() == family) {
                    rows.addAll(rowsOf(fit));
                }
            }
            if (rows.isEmpty()) {
                continue;
            }
            if (family == Family.SHIP) {
                rows.addAll(modeRows());
            }
            sections.add(new Section(ConsoleText.of(PREFIX + "section." + family.name().toLowerCase(Locale.ROOT)),
                    rows));
        }
        return List.copyOf(sections);
    }

    private static List<Row> rowsOf(Fit fit) {
        List<Row> rows = new ArrayList<>();
        rows.add(new TextRow(ConsoleText.of(PREFIX + "fit", ConsoleText.of(fit.kind().nameKey()), fit.working(),
                fit.fitted()), fit.state()));
        rows.add(new TextRow(ConsoleText.of(fit.kind().seesKey()), ConsoleState.DISABLED));
        for (Map.Entry<Fault, Integer> entry : fit.faults().entrySet()) {
            rows.add(new TextRow(ConsoleText.of(entry.getKey().countKey(), entry.getValue()),
                    entry.getKey().state()));
        }
        if (fit.weakened() > 0) {
            rows.add(new TextRow(ConsoleText.of(PREFIX + "weakened", fit.weakened()), ConsoleState.WARNING));
        }
        return rows;
    }

    private List<Row> modeRows() {
        if (modes.isEmpty()) {
            return List.of(new TextRow(ConsoleText.of(PREFIX + "modes_not_sent"), ConsoleState.DISABLED));
        }
        List<Row> rows = new ArrayList<>();
        Modes set = modes.get();
        int[] counts = {set.passive(), set.active(), set.focused()};
        SensorMode[] order = {SensorMode.PASSIVE, SensorMode.ACTIVE, SensorMode.FOCUSED};
        for (int i = 0; i < order.length; i++) {
            if (counts[i] > 0) {
                rows.add(new TextRow(ConsoleText.of(PREFIX + "mode." + order[i].name().toLowerCase(Locale.ROOT),
                        counts[i]), ConsoleState.NORMAL));
            }
        }
        return rows;
    }

    /**
     * The Sensors chip as this report reads it: the contacts she holds while she can see, and otherwise what is
     * wrong, with no figure that could be read as an empty sky. A hull whose sensors were not listed shows the
     * report's figure only while it holds something.
     *
     * @return the chip
     */
    public Chip chip() {
        SystemsDisplayMode mode = SystemsDisplayMode.SENSORS;
        ConsoleText dash = ConsoleText.of("voidcraft.systems.chip.dash");
        TextRow headline = headline();
        Chip noReport = new Chip(mode, dash, ConsoleText.of("voidcraft.systems.contacts.no_report"), 0,
                ConsoleState.DISABLED);
        return switch (picture) {
            case SEEING -> contacts.map(held -> count(held, headline)).orElse(noReport);
            case NOT_LISTED -> contacts.map(held -> held.held() > 0 ? count(held, headline)
                    : new Chip(mode, dash, headline.text(), 0, headline.state())).orElse(noReport);
            case NO_FEED -> new Chip(mode, dash, headline.text(), 0, ConsoleState.DISABLED);
            case NO_SENSORS, NO_SHIP_SENSORS, UNCERTAIN, BLIND -> new Chip(mode, dash, headline.text(), 0,
                    headline.state());
        };
    }

    private static Chip count(Contacts held, TextRow headline) {
        return new Chip(SystemsDisplayMode.SENSORS, ConsoleText.of("voidcraft.systems.chip.count", held.held()),
                headline.text(), Math.min(ShipSystemsProjection.FULL_PERMILLE, held.held() * 125),
                headline.state() == ConsoleState.NORMAL && held.held() > 0 ? ConsoleState.WARNING : headline.state());
    }

    /**
     * The display's chips with the Sensors chip replaced by {@link #chip()}, so a ship that cannot see is never shown
     * a contact count that reads as an empty sky.
     *
     * @param chips the display's own chips
     * @return the same chips in the same order, the Sensors one this report's
     */
    public List<Chip> onChips(List<Chip> chips) {
        List<Chip> honest = new ArrayList<>(chips.size());
        for (Chip chip : chips) {
            honest.add(chip.mode() == SystemsDisplayMode.SENSORS ? chip() : chip);
        }
        return List.copyOf(honest);
    }
}

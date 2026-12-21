package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What the Captain's whole-ship systems display shows, decided without a client: which system each
 * component belongs to and what condition it is in, the colour and animation every mark on the 3D
 * schematic takes, and the status panels beside it.
 *
 * <p><b>It shows what the server said, and nothing it did not.</b> Every value here is read from one
 * {@link ShipSystemsProjection}; nothing is inferred from blocks, and a hull the server has not yet
 * described is drawn as not reporting rather than as healthy. The only thing the client adds is
 * time: marks pulse, and a value that changed eases toward its new reading over
 * {@link #TWEEN_SECONDS} instead of jumping, from the projection it replaced to the one that
 * arrived — never past it.
 *
 * <p>Every word is a translation key ({@link ConsoleText}), and every colour a severity takes comes
 * from {@link ConsolePalette}, so a colour-safe viewer reads the same states the rest of the bridge
 * uses. The colour functions allocate nothing; the section lists are small, bounded by the
 * projection's own ceilings, and built for whichever mode the display is in.
 */
public final class SystemsDisplayPresentation {

    /** How long a changed reading takes to ease to its new value. */
    public static final double TWEEN_SECONDS = 0.5;

    /** Standard atmosphere, the pressure a room gauge reads as full. */
    public static final int STANDARD_PRESSURE_PASCALS = 101_325;

    /** Below this a room is vacuum, whatever its oxygen. */
    public static final int VACUUM_PASCALS = 5_000;

    /** Below this a room is thin: survivable briefly, not breathable. */
    public static final int THIN_PASCALS = 70_000;

    /** Below this oxygen share a room is not breathable, in permille. */
    public static final int HYPOXIC_OXYGEN_PERMILLE = 160;

    /** How far short of its load a network may be and still read as serving it, in permille. */
    public static final int SUPPLY_TOLERANCE_PERMILLE = 10;

    /** Weapon rows a panel lists before counting the rest. */
    public static final int WEAPON_ROWS = 6;

    /** Room gauges a panel draws before counting the rest. */
    public static final int ROOM_ROWS = 5;

    /** Alerts the overview lists. */
    public static final int PRIORITY_ROWS = 6;

    private static final int DEGRADED_RGB = 0xFFB030;
    private static final int OFFLINE_RGB = 0x707884;
    private static final int DESTROYED_RGB = 0xFF3040;
    private static final int COLLAPSED_RGB = 0xFF3830;
    private static final int BREATHABLE_RGB = 0x40D8C8;
    private static final int THIN_RGB = 0xFFB030;
    private static final int VACUUM_RGB = 0xFF3040;
    private static final int VENTING_RGB = 0xFF6A30;

    private static final String VOIDCRAFT = SchematicPalette.NAMESPACE;

    private SystemsDisplayPresentation() {
    }

    /** A component's condition on the display, worst first in {@link #rank()}. */
    public enum Condition {
        NOMINAL("voidcraft.systems.condition.nominal", ConsoleState.NORMAL, 0),
        DEGRADED("voidcraft.systems.condition.degraded", ConsoleState.WARNING, 2),
        UNFED("voidcraft.systems.condition.unfed", ConsoleState.WARNING, 1),
        OFFLINE("voidcraft.systems.condition.offline", ConsoleState.DISABLED, 3),
        DESTROYED("voidcraft.systems.condition.destroyed", ConsoleState.CRITICAL, 4);

        private final String key;
        private final ConsoleState state;
        private final int rank;

        Condition(String key, ConsoleState state, int rank) {
            this.key = key;
            this.state = state;
            this.rank = rank;
        }

        /** @return the translation key naming the condition */
        public String key() {
            return key;
        }

        /** @return the console state its words and bars take */
        public ConsoleState state() {
            return state;
        }

        /** @return how bad it is, 0 for nominal */
        public int rank() {
            return rank;
        }
    }

    /**
     * How a compartment's air reads. A breached room still holding most of its air is venting, not
     * yet vacuum: it reads as the emergency it is without claiming a pressure it does not have.
     */
    public enum Air {
        BREATHABLE,
        THIN,
        VENTING,
        VACUUM
    }

    /** One line of a status panel. */
    public sealed interface Row permits TextRow, BarRow {
    }

    /**
     * A line of words.
     *
     * @param text the words
     * @param state the state they are drawn in
     */
    public record TextRow(ConsoleText text, ConsoleState state) implements Row {

        public TextRow {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * A labelled bar.
     *
     * @param label the caption drawn beside it
     * @param permille how full it is
     * @param state the state its fill is drawn in
     */
    public record BarRow(ConsoleText label, int permille, ConsoleState state) implements Row {

        public BarRow {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(state, "state");
            permille = Math.max(0, Math.min(ShipSystemsProjection.FULL_PERMILLE, permille));
        }
    }

    /**
     * One status panel.
     *
     * @param title its heading
     * @param rows its lines, in order
     */
    public record Section(ConsoleText title, List<Row> rows) {

        public Section {
            Objects.requireNonNull(title, "title");
            rows = List.copyOf(rows);
        }
    }

    /**
     * Which system a component type belongs to, by the family prefix every Voidcraft type id carries.
     *
     * @param typeId a {@code namespace:path} component type id
     * @return the family its marks are drawn in
     */
    public static SchematicPalette.Family familyOfType(String typeId) {
        Objects.requireNonNull(typeId, "typeId");
        if (!isVoidcraft(typeId)) {
            // Another mod's family prefix means what that mod says, not what Voidcraft's would.
            return SchematicPalette.Family.HULL;
        }
        int colon = typeId.indexOf(':');
        String path = colon < 0 ? typeId : typeId.substring(colon + 1);
        int slash = path.indexOf('/');
        String group = (slash < 0 ? path : path.substring(0, slash)).toUpperCase(Locale.ROOT);
        for (Group candidate : Group.values()) {
            if (candidate.name().equals(group)) {
                return candidate.family;
            }
        }
        return SchematicPalette.Family.HULL;
    }

    /** The family prefix every Voidcraft component type id carries, and the system it names. */
    private enum Group {
        POWER(SchematicPalette.Family.POWER),
        SHIELD(SchematicPalette.Family.SHIELDS),
        // ADR-0158: hull field emitters and cloaking devices, drawn in the field's colour beside the shields.
        DEFENSE(SchematicPalette.Family.SHIELDS),
        WEAPON(SchematicPalette.Family.WEAPONS),
        LAUNCHER(SchematicPalette.Family.WEAPONS),
        POINTDEFENSE(SchematicPalette.Family.WEAPONS),
        // Operated from the fire-control station (ADR-0072), so drawn with the weapons; not armament.
        TRACTOR(SchematicPalette.Family.WEAPONS),
        THRUSTER(SchematicPalette.Family.PROPULSION),
        PROPULSION(SchematicPalette.Family.PROPULSION),
        SENSOR(SchematicPalette.Family.SENSORS),
        EWAR(SchematicPalette.Family.SENSORS),
        VIEWSCREEN(SchematicPalette.Family.SENSORS),
        ATMOSPHERE(SchematicPalette.Family.LIFE_SUPPORT),
        BRIDGE(SchematicPalette.Family.STATIONS),
        STATION(SchematicPalette.Family.STATIONS);

        private final SchematicPalette.Family family;

        Group(SchematicPalette.Family family) {
            this.family = family;
        }
    }

    /**
     * The translation key naming a component type: its path with slashes as dots.
     *
     * @param typeId a {@code namespace:path} component type id
     * @return the key
     */
    public static String typeKey(String typeId) {
        Objects.requireNonNull(typeId, "typeId");
        if (!isVoidcraft(typeId)) {
            return "voidcraft.systems.type.unknown";
        }
        int colon = typeId.indexOf(':');
        String path = colon < 0 ? typeId : typeId.substring(colon + 1);
        return keyOf("voidcraft.systems.type", path.replace('/', '.').toLowerCase(Locale.ROOT));
    }

    private static boolean isVoidcraft(String typeId) {
        int colon = typeId.indexOf(':');
        return colon < 0 || typeId.regionMatches(0, VOIDCRAFT, 0, colon) && colon == VOIDCRAFT.length();
    }

    /**
     * Whether a type is armament: a weapon mount, a launcher, or a point-defense mount. Magazines
     * feed launchers and are not counted as weapons of their own, and a tractor emitter, drawn in the
     * same colour because the same station operates it, is not armament either.
     *
     * @param typeId a component type id
     * @return true for a weapon
     */
    public static boolean isWeapon(String typeId) {
        return familyOfType(typeId) == SchematicPalette.Family.WEAPONS
                && !typeKey(typeId).equals("voidcraft.systems.type.launcher.magazine")
                && !typeKey(typeId).startsWith(keyOf("voidcraft.systems.type", Group.TRACTOR) + '.');
    }

    /**
     * Whether a type is a sensor array: a search or survey array, the equipment the Sensors chip's
     * health is judged by. Electronic-warfare arrays share the family but do not sense.
     *
     * @param typeId a component type id
     * @return true for a sensor array
     */
    public static boolean isSensorArray(String typeId) {
        return typeKey(typeId).startsWith(keyOf("voidcraft.systems.type", Group.SENSOR) + '.');
    }

    /**
     * Whether a type is hull defense equipment: a hull field emitter or a cloaking device (ADR-0158), what the
     * Defense mode is about.
     *
     * @param typeId a component type id
     * @return true for defense equipment
     */
    public static boolean isDefense(String typeId) {
        return typeKey(typeId).startsWith(keyOf("voidcraft.systems.type", Group.DEFENSE) + '.');
    }

    /**
     * Whether a type is a power conduit: plumbing the schematic already draws from its blocks, and
     * marks only when it is hurt.
     *
     * @param typeId a component type id
     * @return true for a conduit
     */
    public static boolean isConduit(String typeId) {
        return typeKey(typeId).equals("voidcraft.systems.type.power.conduit");
    }

    /**
     * A component's condition, worst reason first: destroyed, then offline, then degraded, then
     * starved of power.
     *
     * @param row the component
     * @return its condition
     */
    public static Condition conditionOf(SystemsComponentRow row) {
        Objects.requireNonNull(row, "row");
        if (row.state() == ComponentOperatingState.DESTROYED) {
            return Condition.DESTROYED;
        }
        if (row.state().inoperative()) {
            return Condition.OFFLINE;
        }
        if (row.state() == ComponentOperatingState.DEGRADED) {
            return Condition.DEGRADED;
        }
        if (row.power().isPresent() && !row.power().get().fed()) {
            return Condition.UNFED;
        }
        return Condition.NOMINAL;
    }

    /**
     * How a compartment's air reads: near-vacuum, open to space and still venting, thin or short of
     * oxygen, or fit to breathe.
     *
     * @param row the compartment
     * @return its air
     */
    public static Air airOf(SystemsCompartmentRow row) {
        Objects.requireNonNull(row, "row");
        if (row.pressurePascals() < VACUUM_PASCALS) {
            return Air.VACUUM;
        }
        if (row.breached()) {
            return Air.VENTING;
        }
        if (row.pressurePascals() < THIN_PASCALS || row.oxygenPermille() < HYPOXIC_OXYGEN_PERMILLE) {
            return Air.THIN;
        }
        return Air.BREATHABLE;
    }

    /**
     * The colour of one component's mark, animated: a nominal system glows steadily in its family's
     * colour, a starved one blinks dim, a degraded one pulses amber, an offline one sits grey, and a
     * destroyed one flashes red.
     *
     * @param family the component's family
     * @param condition its condition
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings; reduced motion holds every pulse still, and
     *     reduced flashing holds a destroyed mark steady
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int markerArgb(
            SchematicPalette.Family family, Condition condition, double seconds, AccessibilityConfig config) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(config, "config");
        double wave = config.motionReduced() ? 1.0 : 0.5 + 0.5 * Math.sin(seconds * 2.0 * Math.PI * 1.2);
        double flash = config.flashReduced() ? 1.0 : wave;
        int familyRgb = family.argb() & 0xFFFFFF;
        return switch (condition) {
            case NOMINAL -> 0xFF000000 | familyRgb;
            case UNFED -> argb(0.35 + 0.45 * wave, familyRgb);
            case DEGRADED -> argb(0.7 + 0.3 * wave, DEGRADED_RGB);
            case OFFLINE -> argb(0.8, OFFLINE_RGB);
            case DESTROYED -> argb(0.45 + 0.55 * flash, DESTROYED_RGB);
        };
    }

    /**
     * The colour one shield face's wireframe is drawn in: the ship's own field colour, as bright as
     * the face is charged and shimmering along the bubble; a collapsed face flickers red; a lowered
     * one is a faint grey.
     *
     * @param face the face
     * @param chargePermille the face's charge as the display currently shows it, eased
     * @param bubbleRgb the field colour the crew has set, {@code 0xRRGGBB}
     * @param phase where along the bubble this piece of the wire lies, any real number
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int faceArgb(SystemsShieldFace face, int chargePermille, int bubbleRgb, double phase, double seconds,
            AccessibilityConfig config) {
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(config, "config");
        boolean still = config.motionReduced();
        if (face.collapsed()) {
            double flicker = config.flashReduced() ? 1.0 : (Math.sin(seconds * 23.0 + phase * 3.0) > 0.2 ? 1.0 : 0.35);
            return argb(0.75 * flicker, COLLAPSED_RGB);
        }
        if (!face.enabled()) {
            return argb(0.22, OFFLINE_RGB);
        }
        double charge = chargePermille / (double) ShipSystemsProjection.FULL_PERMILLE;
        double shimmer = still ? 0.0 : 0.18 * Math.sin(seconds * 2.6 + phase);
        return argb(Math.max(0.08, Math.min(1.0, 0.12 + 0.78 * charge + shimmer * charge)), bubbleRgb & 0xFFFFFF);
    }

    /**
     * The colour a compartment's volume is washed in: calm teal air, pulsing amber thin air, flashing
     * orange-red venting and red vacuum. Reduced motion or reduced flashing holds the pulse still.
     *
     * @param air the compartment's air
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} colour for the volume's faces
     */
    public static int compartmentArgb(Air air, double seconds, AccessibilityConfig config) {
        Objects.requireNonNull(air, "air");
        double wave = config.motionReduced() || config.flashReduced()
                ? 1.0 : 0.5 + 0.5 * Math.sin(seconds * 2.0 * Math.PI * 0.9);
        return switch (air) {
            case BREATHABLE -> argb(0.16, BREATHABLE_RGB);
            case THIN -> argb(0.18 + 0.14 * wave, THIN_RGB);
            case VENTING -> argb(0.24 + 0.26 * wave, VENTING_RGB);
            case VACUUM -> argb(0.2 + 0.25 * wave, VACUUM_RGB);
        };
    }

    /**
     * The colour a damaged hull block glows: orange when it is scratched, red as it nears failing.
     *
     * @param integrityPermille how much of the block is left
     * @param seconds the display's clock
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} colour
     */
    public static int damageArgb(int integrityPermille, double seconds, AccessibilityConfig config) {
        double hurt = 1.0 - Math.max(0, Math.min(1_000, integrityPermille)) / 1_000.0;
        double wave = config.motionReduced() ? 1.0 : 0.75 + 0.25 * Math.sin(seconds * 5.0 + integrityPermille);
        int red = 0xFF;
        int green = (int) Math.round(0xA0 * (1.0 - hurt));
        return argb((0.45 + 0.5 * hurt) * wave, (red << 16) | (green << 8) | 0x20);
    }

    /**
     * A reading eased from what the display last showed toward what the server just said.
     *
     * @param from the previous projection's value
     * @param to the current one
     * @param secondsSinceArrival how long ago the current projection arrived
     * @return a value between the two, reaching {@code to} after {@link #TWEEN_SECONDS}
     */
    public static int tween(int from, int to, double secondsSinceArrival) {
        double t = Math.max(0.0, Math.min(1.0, secondsSinceArrival / TWEEN_SECONDS));
        double eased = t * t * (3.0 - 2.0 * t);
        return (int) Math.round(from + (to - from) * eased);
    }

    /**
     * The mode card's sections: what the display lists beside the hologram for the mode it is in.
     * The overview lists the alerts that matter most ({@link SystemsDisplayCallouts}); every other
     * mode lists its own system in full.
     *
     * @param mode the display's mode
     * @param projection the hull
     * @param shownCharges each face's charge as the display currently shows it, in region order;
     *     ignored when the hull has no bank
     * @param contacts how many contacts the seat's own Science report puts on the display, empty when
     *     no report has arrived
     * @return the sections, in order
     */
    public static List<Section> modeSections(SystemsDisplayMode mode, ShipSystemsProjection projection,
            int[] shownCharges, Optional<Integer> contacts) {
        return modeSections(mode, projection, shownCharges, contacts, ShipStatus.UNKNOWN);
    }

    /**
     * The card's sections for the display's current mode, with the ship's condition as every other
     * console shows it (ADR-0068).
     *
     * @param mode the display's mode
     * @param projection the hull
     * @param shownCharges each face's charge as the display currently shows it
     * @param contacts how many contacts the seat's own Science report puts on the display
     * @param status the ship's condition and the alerts behind it, from the bridge readout and the
     *     ship-alert channel
     * @return the sections, in order
     */
    public static List<Section> modeSections(SystemsDisplayMode mode, ShipSystemsProjection projection,
            int[] shownCharges, Optional<Integer> contacts, ShipStatus status) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(status, "status");
        return switch (mode) {
            case OVERVIEW -> List.of(prioritySection(projection, status));
            case SHIELDS -> List.of(shieldsSection(projection, shownCharges));
            case POWER -> List.of(powerSection(projection.power()),
                    reactorSection(projection.reactors(), projection.omittedReactors()));
            case WEAPONS -> List.of(weaponsSection(projection));
            case DAMAGE -> List.of(hullSection(projection));
            case ATMOSPHERE -> List.of(atmosphereSection(projection));
            case SENSORS -> List.of(contactsSection(contacts));
            case DEFENSE -> HullDefensePresentation.sections(projection);
        };
    }

    /**
     * Each shield face's charge as the display shows it: eased from the projection before toward the
     * one that just arrived, over {@link #TWEEN_SECONDS}. A bank whose faces changed in number since
     * has nothing to ease from, and reads its new values at once.
     *
     * @param now the projection that arrived last
     * @param before the one it replaced, if any
     * @param secondsSinceArrival how long ago {@code now} arrived
     * @return each face's shown charge, in the projection's face order
     */
    public static int[] shownCharges(ShipSystemsProjection now, Optional<ShipSystemsProjection> before,
            double secondsSinceArrival) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(before, "before");
        int[] shown = new int[now.shields().size()];
        Optional<ShipSystemsProjection> comparable =
                before.filter(previous -> previous.shields().size() == shown.length);
        for (int index = 0; index < shown.length; index++) {
            int to = now.shields().get(index).chargePermille();
            int from = comparable.isPresent() ? comparable.get().shields().get(index).chargePermille() : to;
            shown[index] = tween(from, to, secondsSinceArrival);
        }
        return shown;
    }

    /**
     * A wattage in the unit a crew reads it in.
     *
     * @param watts watts
     * @return the text
     */
    public static ConsoleText watts(int watts) {
        if (watts >= 1_000_000) {
            return ConsoleText.of("voidcraft.systems.unit.mw", Math.round(watts / 100_000.0) / 10.0);
        }
        if (watts >= 1_000) {
            return ConsoleText.of("voidcraft.systems.unit.kw", Math.round(watts / 100.0) / 10.0);
        }
        return ConsoleText.of("voidcraft.systems.unit.w", watts);
    }

    private static Section shieldsSection(ShipSystemsProjection projection, int[] shownCharges) {
        List<Row> rows = new ArrayList<>();
        if (projection.shields().isEmpty()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.shields.none"), ConsoleState.DISABLED));
        } else {
            for (int index = 0; index < projection.shields().size(); index++) {
                SystemsShieldFace face = projection.shields().get(index);
                ConsoleText region = ConsoleText.of(regionKey(face.region()));
                int shown = shownCharges != null && index < shownCharges.length
                        ? shownCharges[index] : face.chargePermille();
                if (face.collapsed()) {
                    rows.add(new BarRow(ConsoleText.of("voidcraft.systems.face.down", region), 0,
                            ConsoleState.CRITICAL));
                } else if (!face.enabled()) {
                    rows.add(new BarRow(ConsoleText.of("voidcraft.systems.face.off", region), 0,
                            ConsoleState.DISABLED));
                } else if (face.emitters() == 0 || face.capacity() == 0) {
                    rows.add(new BarRow(ConsoleText.of("voidcraft.systems.face.no_emitters", region), 0,
                            ConsoleState.CRITICAL));
                } else if (shown == 0) {
                    rows.add(new BarRow(ConsoleText.of("voidcraft.systems.face.empty", region), 0,
                            ConsoleState.CRITICAL));
                } else {
                    rows.add(new BarRow(ConsoleText.of("voidcraft.systems.face", region, shown / 10),
                            shown, chargeState(shown)));
                }
            }
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.shields",
                ConsoleText.of(keyOf("voidcraft.shield_colour", projection.shieldColour()))),
                rows);
    }

    private static Section powerSection(SystemsPowerSummary power) {
        List<Row> rows = new ArrayList<>();
        if (!power.available()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.power.none"), ConsoleState.DISABLED));
            return new Section(ConsoleText.of("voidcraft.systems.section.power"), rows);
        }
        rows.add(new BarRow(ConsoleText.of("voidcraft.systems.power.output",
                watts(power.generationWatts()), watts(power.generationCapacityWatts())),
                permille(power.generationWatts(), power.generationCapacityWatts()), ConsoleState.NORMAL));
        int servedPermille = servedPermille(power);
        rows.add(new BarRow(ConsoleText.of("voidcraft.systems.power.load",
                watts(power.servedWatts()), watts(power.demandWatts())), servedPermille, supplyState(servedPermille)));
        if (power.storageCapacity() > 0) {
            rows.add(new BarRow(ConsoleText.of("voidcraft.systems.power.storage", power.storedPermille() / 10),
                    power.storedPermille(), ConsoleState.NORMAL));
        }
        if (power.isolatedNodes() > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.power.isolated", power.isolatedNodes()),
                    ConsoleState.WARNING));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.power"), rows);
    }

    /**
     * How much of the load the network serves.
     *
     * @param power the ship's power
     * @return served against demand in permille, full when nothing is demanded
     */
    public static int servedPermille(SystemsPowerSummary power) {
        Objects.requireNonNull(power, "power");
        return power.demandWatts() == 0
                ? ShipSystemsProjection.FULL_PERMILLE : permille(power.servedWatts(), power.demandWatts());
    }

    /**
     * The state a supply reads in. A network within {@link #SUPPLY_TOLERANCE_PERMILLE} of its load is
     * serving it: both figures print the same to a crew, and amber there would be a warning nobody
     * can find the cause of.
     *
     * @param servedPermille served against demand
     * @return normal, then warning from half served, then critical
     */
    public static ConsoleState supplyState(int servedPermille) {
        return servedPermille >= ShipSystemsProjection.FULL_PERMILLE - SUPPLY_TOLERANCE_PERMILLE ? ConsoleState.NORMAL
                : servedPermille >= 500 ? ConsoleState.WARNING : ConsoleState.CRITICAL;
    }

    private static Section reactorSection(List<SystemsReactorRow> reactors, int omitted) {
        List<Row> rows = new ArrayList<>();
        if (reactors.isEmpty()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.reactor.none"), ConsoleState.DISABLED));
        }
        for (SystemsReactorRow reactor : reactors) {
            ConsoleState state = reactor.mode() == ReactorMode.SCRAMMED ? ConsoleState.CRITICAL
                    : reactor.mode() != ReactorMode.RUNNING ? ConsoleState.DISABLED
                    : reactor.heatPermille() >= 900 ? ConsoleState.CRITICAL
                    : reactor.heatPermille() >= 650 ? ConsoleState.WARNING : ConsoleState.NORMAL;
            rows.add(new BarRow(ConsoleText.of("voidcraft.systems.reactor",
                    ConsoleText.of(keyOf("voidcraft.engineering.mode", reactor.mode())),
                    reactor.utilizedPermille() / 10, Math.min(999, reactor.heatPermille() / 10)),
                    reactor.heatPermille(), state));
        }
        if (omitted > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.omitted", omitted), ConsoleState.NORMAL));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.reactors"), rows);
    }

    private static Section weaponsSection(ShipSystemsProjection projection) {
        List<SystemsComponentRow> weapons = new ArrayList<>();
        for (SystemsComponentRow row : projection.components()) {
            if (isWeapon(projection.typeOf(row))) {
                weapons.add(row);
            }
        }
        List<Row> rows = new ArrayList<>();
        if (weapons.isEmpty()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.weapons.none"), ConsoleState.DISABLED));
            return new Section(ConsoleText.of("voidcraft.systems.section.weapons"), rows);
        }
        int ready = 0;
        for (SystemsComponentRow row : weapons) {
            if (conditionOf(row) == Condition.NOMINAL) {
                ready++;
            }
        }
        rows.add(new TextRow(ConsoleText.of("voidcraft.systems.weapons.summary", ready, weapons.size()),
                ready == weapons.size() ? ConsoleState.NORMAL : ready == 0 ? ConsoleState.CRITICAL
                        : ConsoleState.WARNING));
        List<SystemsComponentRow> worst = new ArrayList<>(weapons);
        worst.sort((a, b) -> Integer.compare(conditionOf(b).rank(), conditionOf(a).rank()));
        for (SystemsComponentRow row : worst.subList(0, Math.min(WEAPON_ROWS, worst.size()))) {
            Condition condition = conditionOf(row);
            rows.add(new BarRow(weaponLabel(projection, row, condition), row.healthPermille(), condition.state()));
        }
        if (worst.size() > WEAPON_ROWS) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.omitted", worst.size() - WEAPON_ROWS),
                    ConsoleState.NORMAL));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.weapons"), rows);
    }

    /**
     * A weapon's row label: its type and condition, and its class when it is not standard (ADR-0174), so a
     * Captain can tell a strategic Nullstar from a capital one. A standard weapon's label is what it always was.
     */
    static ConsoleText weaponLabel(ShipSystemsProjection projection, SystemsComponentRow row, Condition condition) {
        ConsoleText type = ConsoleText.of(typeKey(projection.typeOf(row)));
        ConsoleText state = ConsoleText.of(conditionKey(row, condition));
        if (row.grade() == dev.voidcraft.model.component.ComponentGrade.STANDARD) {
            return ConsoleText.of("voidcraft.systems.weapons.row", type, state);
        }
        return ConsoleText.of("voidcraft.systems.weapons.row_classed",
                ConsoleText.of(keyOf("voidcraft.component_class", row.grade())), type, state);
    }

    /** An offline component can still be intact. Tell the crew when its support needs repair. */
    public static String conditionKey(SystemsComponentRow row, Condition condition) {
        return row.state() == ComponentOperatingState.DISCONNECTED
                ? "voidcraft.systems.condition.disconnected" : condition.key();
    }

    private static Section hullSection(ShipSystemsProjection projection) {
        int[] counts = new int[Condition.values().length];
        for (SystemsComponentRow row : projection.components()) {
            counts[conditionOf(row).ordinal()]++;
        }
        List<Row> rows = new ArrayList<>();
        int breaches = projection.breaches().size() + projection.omittedBreaches();
        if (projection.damagedBlocks() == 0 && breaches == 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.intact"), ConsoleState.NORMAL));
        }
        if (breaches > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.breached", breaches), ConsoleState.CRITICAL));
        }
        if (projection.damagedBlocks() > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.damaged", projection.damagedBlocks()),
                    projection.damagedBlocks() >= 20 ? ConsoleState.CRITICAL : ConsoleState.WARNING));
        }
        int total = projection.components().size();
        rows.add(new BarRow(ConsoleText.of("voidcraft.systems.hull.nominal", counts[Condition.NOMINAL.ordinal()],
                total),
                permille(counts[Condition.NOMINAL.ordinal()], Math.max(1, total)),
                counts[Condition.NOMINAL.ordinal()] == total ? ConsoleState.NORMAL : ConsoleState.WARNING));
        int lost = counts[Condition.OFFLINE.ordinal()] + counts[Condition.DESTROYED.ordinal()];
        int hurt = counts[Condition.DEGRADED.ordinal()] + counts[Condition.UNFED.ordinal()];
        if (hurt > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.hurt",
                    counts[Condition.DEGRADED.ordinal()], counts[Condition.UNFED.ordinal()]), ConsoleState.WARNING));
        }
        if (lost > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.lost",
                    counts[Condition.OFFLINE.ordinal()], counts[Condition.DESTROYED.ordinal()]),
                            ConsoleState.CRITICAL));
        }
        if (projection.omittedComponents() > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.hull.unlisted", projection.omittedComponents()),
                    ConsoleState.NORMAL));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.hull"), rows);
    }

    private static Section atmosphereSection(ShipSystemsProjection projection) {
        List<Row> rows = new ArrayList<>();
        List<SystemsCompartmentRow> rooms = projection.compartments();
        if (rooms.isEmpty()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.atmos.none"), ConsoleState.DISABLED));
            return new Section(ConsoleText.of("voidcraft.systems.section.atmosphere"), rows);
        }
        int breathable = 0;
        for (SystemsCompartmentRow room : rooms) {
            if (airOf(room) == Air.BREATHABLE) {
                breathable++;
            }
        }
        // Only listed rooms are known to be breathable or not, so the count is of those; the rest are
        // counted separately below rather than silently read as bad air.
        rows.add(new TextRow(ConsoleText.of("voidcraft.systems.atmos.summary", breathable, rooms.size()),
                breathable == rooms.size() ? ConsoleState.NORMAL : ConsoleState.WARNING));
        int breaches = projection.breaches().size() + projection.omittedBreaches();
        if (breaches > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.atmos.breaches", breaches), ConsoleState.CRITICAL));
        }
        List<SystemsCompartmentRow> worst = new ArrayList<>(rooms);
        worst.sort((a, b) -> Integer.compare(a.pressurePascals(), b.pressurePascals()));
        for (SystemsCompartmentRow room : worst.subList(0, Math.min(ROOM_ROWS, worst.size()))) {
            Air air = airOf(room);
            rows.add(new BarRow(ConsoleText.of("voidcraft.systems.atmos.room", room.volumeCells(),
                    Math.round(room.pressurePascals() / 100.0) / 10.0, room.oxygenPermille() / 10),
                    permille(room.pressurePascals(), STANDARD_PRESSURE_PASCALS), airState(air)));
        }
        int unlisted = worst.size() - Math.min(ROOM_ROWS, worst.size()) + projection.omittedCompartments();
        if (unlisted > 0) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.omitted", unlisted), ConsoleState.NORMAL));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.atmosphere"), rows);
    }

    /**
     * The state a room's air reads in.
     *
     * @param air the air
     * @return normal when breathable, warning when thin, critical when venting or vacuum
     */
    public static ConsoleState airState(Air air) {
        return switch (Objects.requireNonNull(air, "air")) {
            case BREATHABLE -> ConsoleState.NORMAL;
            case THIN -> ConsoleState.WARNING;
            case VENTING, VACUUM -> ConsoleState.CRITICAL;
        };
    }

    private static Section prioritySection(ShipSystemsProjection projection, ShipStatus status) {
        // Ship-wide losses the hull marks cannot show: lost hull, a short supply, starved systems.
        List<Row> summary = new ArrayList<>();
        if (projection.destroyedBlocks() > 0) {
            summary.add(new TextRow(ConsoleText.of("voidcraft.systems.priority.blocks_lost",
                    projection.destroyedBlocks()), ConsoleState.CRITICAL));
        }
        if (projection.power().available()) {
            int served = servedPermille(projection.power());
            if (supplyState(served) != ConsoleState.NORMAL) {
                summary.add(new TextRow(ConsoleText.of("voidcraft.systems.priority.supply", served / 10),
                        supplyState(served)));
            }
        }
        int unfed = 0;
        for (SystemsComponentRow row : projection.components()) {
            if (conditionOf(row) == Condition.UNFED) {
                unfed++;
            }
        }
        if (unfed > 0) {
            summary.add(new TextRow(ConsoleText.of("voidcraft.systems.priority.unfed", unfed), ConsoleState.WARNING));
        }
        if (projection.power().available() && projection.power().isolatedNodes() > 0) {
            summary.add(new TextRow(ConsoleText.of("voidcraft.systems.power.isolated",
                    projection.power().isolatedNodes()), ConsoleState.WARNING));
        }
        // ADR-0158: a ship hiding, and so not firing, must say so where the Captain looks first.
        summary.addAll(HullDefensePresentation.priorityRows(projection));
        // The worst marks on the hull first, leaving room for every ship-wide line after them.
        List<Row> rows = new ArrayList<>();
        List<SystemsDisplayCallouts.Callout> alerts = SystemsDisplayCallouts.of(projection,
                SystemsDisplayMode.OVERVIEW, Math.max(1, PRIORITY_ROWS - summary.size()));
        for (SystemsDisplayCallouts.Callout alert : alerts) {
            rows.add(new TextRow(alert.text(), alert.state()));
        }
        for (Row row : summary) {
            if (rows.size() < PRIORITY_ROWS) {
                rows.add(row);
            }
        }
        // Whatever this card found, it never reads as all clear while the ship's own
        // condition — the one every console shows — is not: it says so and names what is behind it.
        if (status.condition() != AlertLevel.NOMINAL) {
            rows.add(0, new TextRow(ConsoleText.of("voidcraft.systems.priority.condition",
                    ConsoleText.of(keyOf("voidcraft.alert", status.condition()))), stateOf(status.condition())));
            if (rows.size() == 1) {
                // Nothing on the hull says why: name the alerts that do.
                for (ShipAlertKind kind : status.alerts()) {
                    if (rows.size() >= PRIORITY_ROWS) {
                        break;
                    }
                    rows.add(new TextRow(ConsoleText.of(kind.translationKey()), stateOf(status.condition())));
                }
            }
            while (rows.size() > PRIORITY_ROWS) {
                rows.remove(rows.size() - 1);
            }
        }
        if (rows.isEmpty()) {
            rows.add(new TextRow(ConsoleText.of("voidcraft.systems.priority.clear"), ConsoleState.NORMAL));
        }
        return new Section(ConsoleText.of("voidcraft.systems.section.priority"), rows);
    }

    /**
     * The state an alert level reads in.
     *
     * @param level the level
     * @return normal when nominal, warning for caution and warning, critical for critical
     */
    public static ConsoleState stateOf(AlertLevel level) {
        return switch (Objects.requireNonNull(level, "level")) {
            case NOMINAL -> ConsoleState.NORMAL;
            case CAUTION, WARNING -> ConsoleState.WARNING;
            case CRITICAL -> ConsoleState.CRITICAL;
        };
    }

    /**
     * The ship's condition as the bridge readout carries it, and the alert kinds live behind it, as
     * the Captain's overview scope of the ship-alert channel carries them.
     *
     * @param condition the ship's condition; {@link AlertLevel#NOMINAL} when unknown
     * @param alerts the live alert kinds, worst first
     */
    public record ShipStatus(AlertLevel condition, List<ShipAlertKind> alerts) {

        /** Nothing known beyond the systems projection. */
        public static final ShipStatus UNKNOWN = new ShipStatus(AlertLevel.NOMINAL, List.of());

        public ShipStatus {
            Objects.requireNonNull(condition, "condition");
            alerts = List.copyOf(Objects.requireNonNull(alerts, "alerts"));
        }
    }

    private static Section contactsSection(Optional<Integer> contacts) {
        Row row = contacts.isEmpty()
                ? new TextRow(ConsoleText.of("voidcraft.systems.contacts.no_report"), ConsoleState.DISABLED)
                : contacts.get() == 0
                        ? new TextRow(ConsoleText.of("voidcraft.systems.contacts.none"), ConsoleState.NORMAL)
                        : new TextRow(ConsoleText.of("voidcraft.systems.contacts.count", contacts.get()),
                                ConsoleState.WARNING);
        return new Section(ConsoleText.of("voidcraft.systems.section.contacts"), List.of(row));
    }

    /**
     * The key naming one shield face, shared with the Tactical console.
     *
     * @param region the face
     * @return the key
     */
    public static String regionKey(ShieldRegion region) {
        return keyOf("voidcraft.shields.region", region);
    }

    /**
     * A full translation key: a namespace and an enum constant's own name under it.
     *
     * @param prefix the namespace, with no trailing dot
     * @param constant the constant
     * @return the key
     */
    public static String keyOf(String prefix, Enum<?> constant) {
        return keyOf(prefix, constant.name().toLowerCase(Locale.ROOT));
    }

    /**
     * A full translation key: a namespace and a suffix under it.
     *
     * @param prefix the namespace, with no trailing dot
     * @param suffix the rest of the key
     * @return the key
     */
    public static String keyOf(String prefix, String suffix) {
        return prefix + '.' + suffix;
    }

    /**
     * The state a shield face's charge reads in.
     *
     * @param permille the charge
     * @return normal from half charged, warning from a fifth, critical below
     */
    public static ConsoleState chargeState(int permille) {
        return permille >= 500 ? ConsoleState.NORMAL : permille >= 200 ? ConsoleState.WARNING : ConsoleState.CRITICAL;
    }

    static int permille(long part, long whole) {
        if (whole <= 0) {
            return 0;
        }
        return (int) Math.max(0, Math.min(ShipSystemsProjection.FULL_PERMILLE, part * 1_000L / whole));
    }

    private static int argb(double alpha, int rgb) {
        int a = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255.0);
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}

package dev.voidcraft.domain.survey;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.survey.SurveyCapability;
import dev.voidcraft.model.survey.SurveyInstrumentTuning;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The four survey instruments (plan 8.4): the close-up planet scanner, the far planet scanner, the solar system
 * scanner and the space sensor. They survey places, not ships, so none of them declares the sensor-array capability
 * the sweep queries; each declares {@link #SURVEY_INSTRUMENT}, and a pass costs per installed instrument.
 *
 * <p>Each is built in all five classes, and each class's row is fixed data: a reach, a costed tuning, and the set of
 * {@link SurveyCapability capabilities} it reveals, which always holds the class below's (ADR-0184 D3, the R16 change
 * to ADR-0174). Draw is the plan's standard draw at light, standard and capital, and four and ten times it from
 * supercapital up, as every array pays.
 */
public final class SurveyInstrumentTypes {

    /** How often a pass runs: once a second, the charts' cadence. */
    public static final int PASS_TICKS = 20;

    /** Declared by every survey instrument. */
    public static final CapabilityId SURVEY_INSTRUMENT = new CapabilityId("voidcraft", "sensor/survey_instrument");

    /** Plan 8.6: a planet she is near. */
    public static final ComponentTypeId PLANET_SCANNER = new ComponentTypeId("voidcraft", "sensor/planet_scanner");
    /** Plan 8.7: planets far away. */
    public static final ComponentTypeId DEEP_PLANET_SCANNER =
            new ComponentTypeId("voidcraft", "sensor/deep_planet_scanner");
    /** Plan 8.8: stars and whole systems. */
    public static final ComponentTypeId STELLAR_SCANNER = new ComponentTypeId("voidcraft", "sensor/stellar_scanner");
    /** Plan 8.9: everything in space that is not a ship. */
    public static final ComponentTypeId SPACE_SENSOR = new ComponentTypeId("voidcraft", "sensor/space_sensor");

    /** Every survey instrument, in the plan's order. */
    public static final List<ComponentTypeId> TYPES =
            List.of(PLANET_SCANNER, DEEP_PLANET_SCANNER, STELLAR_SCANNER, SPACE_SENSOR);

    /**
     * One class of one instrument.
     *
     * @param tuning its reach and costs in that class
     * @param reveals what it reads, always holding the class below's
     * @param flareWarningTicks how far ahead it warns of a flare; 0 for an instrument that does not
     */
    public record Row(SurveyInstrumentTuning tuning, Set<SurveyCapability> reveals, long flareWarningTicks) {
        public Row {
            Objects.requireNonNull(tuning, "tuning");
            reveals = Collections.unmodifiableSet(EnumSet.copyOf(reveals));
            if (flareWarningTicks < 0) {
                throw new IllegalArgumentException("flare warning must not be negative");
            }
        }
    }

    private static final List<ComponentGrade> ORDER = List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD,
            ComponentGrade.CAPITAL, ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);
    private static final long MINUTE = 60L * 20L;
    private static final Map<ComponentTypeId, BlockTypeId> BLOCKS = new LinkedHashMap<>();
    private static final Map<ComponentTypeId, Map<ComponentGrade, Row>> ROWS = new LinkedHashMap<>();

    static {
        BLOCKS.put(PLANET_SCANNER, new BlockTypeId("voidcraft", "planet_scanner"));
        BLOCKS.put(DEEP_PLANET_SCANNER, new BlockTypeId("voidcraft", "deep_planet_scanner"));
        BLOCKS.put(STELLAR_SCANNER, new BlockTypeId("voidcraft", "stellar_scanner"));
        BLOCKS.put(SPACE_SENSOR, new BlockTypeId("voidcraft", "space_sensor"));
        // Plan 8.6: reach from the body. Supercapital and strategic add reach; ships in orbit and on the surface are
        // not read (Q9's default keeps surface and space separate worlds to sensors; ADR-0184 D6).
        table(PLANET_SCANNER, 80, new long[] {100_000, 200_000, 400_000, 800_000, 1_600_000}, new long[5],
                new long[5], List.of(
                        EnumSet.of(SurveyCapability.BODY_ENVIRONMENT),
                        EnumSet.of(SurveyCapability.BODY_SURVEY),
                        EnumSet.of(SurveyCapability.RESOLVE_SUSPECTED),
                        EnumSet.noneOf(SurveyCapability.class),
                        EnumSet.noneOf(SurveyCapability.class)));
        // Plan 8.7: the far planet scanner's reach within her own system; from capital the whole system.
        table(DEEP_PLANET_SCANNER, 150, new long[] {1_000_000, 3_000_000, 3_000_000, 3_000_000, 3_000_000},
                new long[5], new long[5], List.of(
                        EnumSet.of(SurveyCapability.OWN_SYSTEM_NEAR),
                        EnumSet.noneOf(SurveyCapability.class),
                        EnumSet.of(SurveyCapability.OWN_SYSTEM_ALL),
                        EnumSet.of(SurveyCapability.ONE_LANE),
                        EnumSet.of(SurveyCapability.TWO_LANES)));
        // Plan 8.8: the flare forecast reads the existing schedule earlier; nothing random is added.
        table(STELLAR_SCANNER, 100, new long[] {1, 1, 1, 1, 1}, new long[5],
                new long[] {5 * MINUTE, 10 * MINUTE, 15 * MINUTE, 30 * MINUTE, 60 * MINUTE}, List.of(
                        EnumSet.of(SurveyCapability.STAR_PROFILE, SurveyCapability.FLARE_FORECAST),
                        EnumSet.of(SurveyCapability.ROUTE_EXPOSURE),
                        EnumSet.of(SurveyCapability.LANE_STARS),
                        EnumSet.of(SurveyCapability.ONE_LANE_SYSTEMS),
                        EnumSet.of(SurveyCapability.TWO_LANE_SYSTEMS)));
        // Plan 8.9's table, objects and anomalies.
        table(SPACE_SENSOR, 80, new long[] {5_000, 10_000, 20_000, 50_000, 100_000},
                new long[] {500, 1_000, 2_000, 5_000, 10_000}, new long[5], List.of(
                        EnumSet.of(SurveyCapability.OBJECTS, SurveyCapability.ANOMALIES),
                        EnumSet.of(SurveyCapability.EXACT),
                        EnumSet.of(SurveyCapability.STRUCTURE_SIGNS),
                        EnumSet.of(SurveyCapability.ANOMALY_STRENGTH),
                        EnumSet.of(SurveyCapability.ANOMALY_EDGE)));
    }

    /** A new array changes the hardware set and the power topology that supplies it, as an array does. */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.SENSOR_TOPOLOGY, InvalidationTopic.POWER_TOPOLOGY);

    private SurveyInstrumentTypes() {
    }

    private static void table(ComponentTypeId type, int standardWatts, long[] range, long[] secondary, long[] flare,
            List<EnumSet<SurveyCapability>> added) {
        Map<ComponentGrade, Row> rows = new EnumMap<>(ComponentGrade.class);
        EnumSet<SurveyCapability> reveals = EnumSet.noneOf(SurveyCapability.class);
        for (int i = 0; i < ORDER.size(); i++) {
            reveals.addAll(added.get(i));
            // Heat 20 a pass against cooling of 1 a tick: one pass a second closes the duty cycle exactly.
            SurveyInstrumentTuning standard =
                    new SurveyInstrumentTuning(range[i], secondary[i], standardWatts, 20, 1, 60, 300);
            rows.put(ORDER.get(i), new Row(standard.costedIn(ORDER.get(i)), reveals, flare[i]));
        }
        ROWS.put(type, Collections.unmodifiableMap(rows));
    }

    /**
     * What one working instrument adds to its ship's charts (ADR-0184 D5). The space sensor adds nothing: it fills the
     * survey log instead.
     *
     * @param type the instrument
     * @param row its class's row
     * @return its reach
     */
    public static dev.voidcraft.domain.navigation.InstrumentReach reachOf(ComponentTypeId type, Row row) {
        Set<SurveyCapability> reveals = row.reveals();
        dev.voidcraft.domain.navigation.InstrumentReach reach = dev.voidcraft.domain.navigation.InstrumentReach.NONE;
        if (type.equals(PLANET_SCANNER)) {
            return reach.withBodySurvey(row.tuning().rangeMetres(),
                    reveals.contains(SurveyCapability.RESOLVE_SUSPECTED));
        }
        if (type.equals(DEEP_PLANET_SCANNER)) {
            reach = reach.withBodySurvey(row.tuning().rangeMetres(), false);
            if (reveals.contains(SurveyCapability.OWN_SYSTEM_ALL)) {
                reach = reach.withWholeSystem();
            }
            int lanes = reveals.contains(SurveyCapability.TWO_LANES) ? 2
                    : reveals.contains(SurveyCapability.ONE_LANE) ? 1 : 0;
            return reach.withLanes(lanes, 0, false);
        }
        if (type.equals(STELLAR_SCANNER)) {
            int lanes = reveals.contains(SurveyCapability.TWO_LANE_SYSTEMS) ? 2
                    : reveals.contains(SurveyCapability.ONE_LANE_SYSTEMS) ? 1 : 0;
            return reach.withLanes(0, lanes, reveals.contains(SurveyCapability.LANE_STARS));
        }
        return reach;
    }

    /**
     * @param type a component type
     * @return whether it is a survey instrument
     */
    public static boolean isInstrument(ComponentTypeId type) {
        return ROWS.containsKey(Objects.requireNonNull(type, "type"));
    }

    /**
     * @param type a component type
     * @param grade its class
     * @return the row, empty when the type is not a survey instrument
     */
    public static Optional<Row> rowOf(ComponentTypeId type, ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return Optional.ofNullable(ROWS.get(Objects.requireNonNull(type, "type"))).map(rows -> rows.get(grade));
    }

    /**
     * @param record an installed component
     * @return its row, empty when it is not a survey instrument
     */
    public static Optional<Row> rowOf(ComponentRecord record) {
        return rowOf(record.typeId(), record.grade());
    }

    /**
     * @param type a survey instrument
     * @return the standard block that authors it
     */
    public static BlockTypeId blockOf(ComponentTypeId type) {
        BlockTypeId block = BLOCKS.get(Objects.requireNonNull(type, "type"));
        if (block == null) {
            throw new IllegalArgumentException(type + " is not a survey instrument");
        }
        return block;
    }

    /**
     * Registers the four instruments' types.
     *
     * @param catalog the type catalog
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        for (ComponentTypeId type : TYPES) {
            catalog.register(ComponentTypeDescriptor.withoutExtension(type, Set.of(SURVEY_INSTRUMENT))
                    .withSupportedGrades(ComponentGrade.all()));
        }
    }

    /**
     * Registers every class of every instrument's placed block.
     *
     * @param catalog the discovery catalog
     */
    public static void registerDiscoveryInto(ComponentDiscoveryCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        for (ComponentTypeId type : TYPES) {
            GradedBlocks.register(catalog, blockOf(type), ComponentGrade.all(), type, TOPICS,
                    (sample, grade) -> discover(sample, type, grade));
        }
    }

    /** Placed facing a way, as every array is; an instrument with no facing authors nothing. */
    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentTypeId type,
            ComponentGrade grade) {
        return sample.facing().map(facing -> new DiscoveredComponent(type,
                new ComponentPlacement(sample.cell(), BlockFacingAxes.shipLocalAxis(facing)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), grade));
    }
}

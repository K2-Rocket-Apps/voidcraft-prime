package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The two sensor array types Issue #35 registers, and the tuning each is configured with.
 *
 * <p>Two types rather than one because the trade a hull makes between reach and coverage is a
 * building decision before it is a mode decision: a survey array is a long, narrow instrument and
 * a search array is a short, wide one, and a crew that owns both can do something a crew that owns
 * two of either cannot. {@link dev.voidcraft.model.sensor.SensorMode} then trades within whichever
 * array is installed.
 *
 * <p>Both declare one capability, so {@link dev.voidcraft.domain.component.ComponentRegistry}
 * finds every array on a hull with a single indexed query rather than a scan — the same shape
 * {@code WeaponTypes} and {@code ShieldEmitterTypes} use, and the reason the sweep's cost is
 * proportional to installed arrays rather than to installed components.
 *
 * <p>The tuning lives beside the type rather than inside the extension so that retuning sensors is
 * a catalog edit rather than a migration over every saved array. That is also why
 * {@link #tuningOf(ComponentTypeId)} returns an optional: a type this catalog does not know is a
 * refusal, not a default set of numbers quietly applied to somebody's hardware.
 */
public final class SensorTypes {

    /** A wide, short-ranged array: the one that finds things. */
    public static final ComponentTypeId SEARCH_ARRAY =
            new ComponentTypeId("voidcraft", "sensor/search_array");

    /** A narrow, long-ranged array: the one that resolves them. */
    public static final ComponentTypeId SURVEY_ARRAY =
            new ComponentTypeId("voidcraft", "sensor/survey_array");

    /** The placed block that authors {@link #SEARCH_ARRAY}. */
    public static final BlockTypeId SEARCH_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "search_array");

    /** The placed block that authors {@link #SURVEY_ARRAY}. */
    public static final BlockTypeId SURVEY_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "survey_array");

    /**
     * The classes both arrays are built in (Issue #271): all three. A class changes an array's
     * reach, target count and best tier — {@link SensorArrayTuning#inClass} — and nothing else.
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** Declared by both array types; the sweep's capability query. */
    public static final CapabilityId SENSOR_ARRAY = new CapabilityId("voidcraft", "sensor/array");

    /**
     * The search array: 1,200 m over a 240 degree cone, a fast revisit, and no analysis at all.
     * It is the cheap hull-wide picture, and it is deliberately incapable of a deep scan — a ship
     * that wants intelligence has to fit the instrument for it.
     *
     * <p>Its cooling rate, like the survey array's, is set against its hottest mode rather than its
     * nominal one: {@code FOCUSED} sweeps every 7 ticks and makes 26 heat, so 5 per tick is what
     * closes the duty cycle. {@code SensorSweepTest} asserts that for every mode of every shipped
     * type, because a mode that diverges switches its array off permanently and reads as balance.
     */
    public static final SensorArrayTuning SEARCH_TUNING = new SensorArrayTuning(
            1200, 240, ScanTier.BETTER, 10, 6, 400, 20, 5, 300, 60, 200);

    /**
     * The survey array: 3,200 m over a 70 degree cone, a slow revisit, and the only hardware on
     * the ship that can produce an analysis. It runs hot, which is what makes a deep scan a
     * commitment the target's own sensors may well hear.
     *
     * <p>Its cooling rate is set against the hottest mode it can be run in rather than against its
     * nominal one. {@code FOCUSED} sweeps every 21 ticks and makes 78 heat doing it; four per tick
     * sheds 80 over the 20 idle ticks between sweeps, so the duty cycle closes and the array stays
     * usable. A rate chosen against {@code ACTIVE} alone leaves {@code FOCUSED} diverging, which
     * switches off the one instrument on the ship that can produce an analysis — a tuning defect
     * that reads as a balance choice and is not one.
     */
    public static final SensorArrayTuning SURVEY_TUNING = new SensorArrayTuning(
            3200, 70, ScanTier.DEEP, 30, 2, 240, 60, 4, 360, 180, 300);

    /** Plan 8.10: the long-range ship scanner, which only listens. */
    public static final ComponentTypeId LONG_RANGE_ARRAY =
            new ComponentTypeId("voidcraft", "sensor/long_range_array");

    /** Its standard block. */
    public static final BlockTypeId LONG_RANGE_ARRAY_BLOCK = new BlockTypeId("voidcraft", "long_range_array");

    /**
     * The long-range array at standard: heard 200 km all round, BASIC only, 200 W. Its base range is 2.5 times its
     * reach because it is always resolved {@link dev.voidcraft.model.sensor.SensorMode#PASSIVE}, which reaches 0.4 of
     * the base. Heat 10 a sweep against 1 a tick over a 20-tick revisit closes its duty cycle.
     */
    public static final SensorArrayTuning LONG_RANGE_TUNING = new SensorArrayTuning(
            500_000, 360, ScanTier.BASIC, 20, 8, 400, 10, 1, 100, 200, 300);

    /** Plan 8.10's reach in each class, metres; the class does not scale it as it scales an array's. */
    private static final Map<ComponentGrade, Integer> LONG_RANGE_REACH = Map.of(
            ComponentGrade.LIGHT, 50_000,
            ComponentGrade.STANDARD, 200_000,
            ComponentGrade.CAPITAL, 1_000_000,
            ComponentGrade.SUPERCAPITAL, 3_000_000,
            ComponentGrade.STRATEGIC, 6_000_000);

    private static final Map<ComponentTypeId, SensorArrayTuning> TUNINGS = Map.of(
            SEARCH_ARRAY, SEARCH_TUNING,
            SURVEY_ARRAY, SURVEY_TUNING,
            LONG_RANGE_ARRAY, LONG_RANGE_TUNING);

    private SensorTypes() {
    }

    /**
     * The tuning a registered array type is configured with.
     *
     * @param typeId the component type
     * @return the tuning, empty when the type is not a sensor array
     */
    public static Optional<SensorArrayTuning> tuningOf(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return Optional.ofNullable(TUNINGS.get(typeId));
    }

    /**
     * The tuning one installed array runs: its type's tuning in its class.
     *
     * @param record an array's live record
     * @return the tuning, empty when the type is not a sensor array
     */
    public static Optional<SensorArrayTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return tuningOf(record.typeId(), record.grade());
    }

    /**
     * The tuning a type runs in a class. The long-range array's reach is its own table (plan 8.10); everything else
     * of it, power and heat among it, is scaled by class as every array's is.
     *
     * @param typeId the component type
     * @param grade its class
     * @return the tuning, empty when the type is not a sensor array
     */
    public static Optional<SensorArrayTuning> tuningOf(ComponentTypeId typeId, ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return tuningOf(typeId).map(tuning -> isListener(typeId) ? listenerInClass(tuning, grade)
                : tuning.inClass(grade));
    }

    /**
     * @param typeId a component type
     * @return whether it only listens: always passive, hearing only emission
     */
    public static boolean isListener(ComponentTypeId typeId) {
        return LONG_RANGE_ARRAY.equals(Objects.requireNonNull(typeId, "typeId"));
    }

    private static SensorArrayTuning listenerInClass(SensorArrayTuning standard, ComponentGrade grade) {
        SensorArrayTuning scaled = standard.inClass(grade);
        int base = LONG_RANGE_REACH.get(grade) / 2 * 5;
        return new SensorArrayTuning(base, scaled.baseArcDegrees(), ScanTier.BASIC, scaled.baseRevisitIntervalTicks(),
                scaled.targetsPerArray(), scaled.deepScanTicks(), scaled.heatPerSweep(), scaled.coolingPerTick(),
                scaled.heatLimit(), scaled.powerDrawWatts(), scaled.minimumHealthPermille());
    }

    /**
     * The search array's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor searchDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SEARCH_ARRAY, Set.of(SENSOR_ARRAY), new SensorExtensionCodec(SEARCH_ARRAY))
                .withSupportedGrades(GRADES);
    }

    /**
     * The survey array's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor surveyDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SURVEY_ARRAY, Set.of(SENSOR_ARRAY), new SensorExtensionCodec(SURVEY_ARRAY))
                .withSupportedGrades(GRADES);
    }

    /**
     * A catalog containing both array types.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers both array types into an existing catalog.
     *
     * @param catalog the catalog
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        catalog.register(searchDescriptor());
        catalog.register(surveyDescriptor());
        catalog.register(longRangeDescriptor());
    }

    /**
     * The long-range array's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor longRangeDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                LONG_RANGE_ARRAY, Set.of(SENSOR_ARRAY), new SensorExtensionCodec(LONG_RANGE_ARRAY))
                .withSupportedGrades(GRADES);
    }
}

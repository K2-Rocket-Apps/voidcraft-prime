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
 * The sensor array types, and the tuning each is configured with: Issue #35's search and survey arrays, and plan
 * 6.3's fire-control array and structural scanner.
 *
 * <p>Two types rather than one because the trade a hull makes between reach and coverage is a
 * building decision before it is a mode decision: a survey array is a long, narrow instrument and
 * a search array is a short, wide one, and a crew that owns both can do something a crew that owns
 * two of either cannot. {@link dev.voidcraft.model.sensor.SensorMode} then trades within whichever
 * array is installed. The fire-control array and the structural scanner are two more such instruments, each a tuning
 * row and nothing else: one for a tighter estimate of the contact the guns are laid on, one for depth at close range.
 *
 * <p>Every one declares one capability, so {@link dev.voidcraft.domain.component.ComponentRegistry}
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

    /**
     * A narrow, short, fast array that serves the guns (plan 6.3, item 1): it sees nothing the search array does not,
     * and what it earns is a tighter estimate of the contact in its cone. Its mode is Tactical's
     * ({@code sensor.set_fire_control_mode}, ADR-0183).
     */
    public static final ComponentTypeId FIRE_CONTROL_ARRAY =
            new ComponentTypeId("voidcraft", "sensor/fire_control_array");

    /**
     * A narrow, very short, slow and very hot array that earns analyses (plan 6.3, item 2): what a crew fits to take a
     * capital ship apart system by system. Its mode is Science's, as the survey array's is.
     */
    public static final ComponentTypeId STRUCTURAL_SCANNER =
            new ComponentTypeId("voidcraft", "sensor/structural_scanner");

    /** The placed block that authors {@link #SEARCH_ARRAY}. */
    public static final BlockTypeId SEARCH_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "search_array");

    /** The placed block that authors {@link #SURVEY_ARRAY}. */
    public static final BlockTypeId SURVEY_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "survey_array");

    /** The placed block that authors {@link #FIRE_CONTROL_ARRAY}. */
    public static final BlockTypeId FIRE_CONTROL_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "fire_control_array");

    /** The placed block that authors {@link #STRUCTURAL_SCANNER}. */
    public static final BlockTypeId STRUCTURAL_SCANNER_BLOCK =
            new BlockTypeId("voidcraft", "structural_scanner");

    /**
     * The classes every array is built in (Issue #271 and ADR-0174): all five. A class changes an array's
     * reach, target count and best tier — {@link SensorArrayTuning#inClass} — and nothing else.
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** Declared by every array type; the sweep's capability query. */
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

    /**
     * The fire-control array (plan 6.3, item 1): 800 m over a 20 degree cone, a revisit every 4 ticks, BETTER at
     * best, and an estimate a quarter as wide as the sweep's own. ADR-0087 found ENGAGE ALL missing small targets
     * because the search array's estimate was metres wide; this is the hardware a crew fits to aim at a smaller box.
     *
     * <p>Cool and cheap: 3 heat a sweep against 4 a tick of cooling, so even {@code FOCUSED}, which sweeps every 2
     * ticks and makes 3, sheds what it makes. It holds one target, because it is a gun-laying instrument and not a
     * search one, and it cannot analyse anything (the deep-scan time is never reached at {@code BETTER}).
     */
    public static final SensorArrayTuning FIRE_CONTROL_TUNING = new SensorArrayTuning(
            800, 20, ScanTier.BETTER, 4, 1, 240, 3, 4, 120, 90, 250, 250);

    /**
     * The structural scanner (plan 6.3, item 2): 400 m over a 30 degree cone, a revisit every 40 ticks, DEEP at best,
     * 120 heat a sweep and 400 W. A crew brings it close and holds it on one target, which is what it is for.
     *
     * <p>Its cooling, 6 a tick, is set against {@code FOCUSED}, as the survey array's is: that mode sweeps every 28
     * ticks and makes 156 heat, and 6 a tick sheds 162 between sweeps. Its estimate term is the sweep's own; what it
     * earns over the survey array is reach into the hull, which waits on the regional analysis (plan 4.2).
     */
    public static final SensorArrayTuning STRUCTURAL_TUNING = new SensorArrayTuning(
            400, 30, ScanTier.DEEP, 40, 1, 200, 120, 6, 480, 400, 250);

    private static final Map<ComponentTypeId, SensorArrayTuning> TUNINGS = Map.of(
            SEARCH_ARRAY, SEARCH_TUNING,
            SURVEY_ARRAY, SURVEY_TUNING,
            FIRE_CONTROL_ARRAY, FIRE_CONTROL_TUNING,
            STRUCTURAL_SCANNER, STRUCTURAL_TUNING);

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
        return tuningOf(record.typeId()).map(tuning -> tuning.inClass(record.grade()));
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
     * The fire-control array's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor fireControlDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                FIRE_CONTROL_ARRAY, Set.of(SENSOR_ARRAY), new SensorExtensionCodec(FIRE_CONTROL_ARRAY))
                .withSupportedGrades(GRADES);
    }

    /**
     * The structural scanner's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor structuralScannerDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                STRUCTURAL_SCANNER, Set.of(SENSOR_ARRAY), new SensorExtensionCodec(STRUCTURAL_SCANNER))
                .withSupportedGrades(GRADES);
    }

    /**
     * Whether an array's mode is Tactical's rather than Science's (ADR-0183).
     *
     * @param typeId a component type
     * @return true for the fire-control array
     */
    public static boolean firesControl(ComponentTypeId typeId) {
        return FIRE_CONTROL_ARRAY.equals(Objects.requireNonNull(typeId, "typeId"));
    }

    /**
     * A catalog containing every array type.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers every array type into an existing catalog.
     *
     * @param catalog the catalog
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        catalog.register(searchDescriptor());
        catalog.register(surveyDescriptor());
        catalog.register(fireControlDescriptor());
        catalog.register(structuralScannerDescriptor());
    }
}

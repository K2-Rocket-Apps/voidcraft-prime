package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarMode;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The two electronic-warfare emitter types Issue #36 registers, and the tuning each is configured
 * with.
 *
 * <p>Two types rather than one, and two <em>capabilities</em> rather than one, on
 * {@code LauncherTypes}' pattern rather than {@code SensorTypes}'. A jammer array and a decoy
 * launcher are both emitters and the power allocator, the station handler and the spoof store all
 * treat them differently: one raises a noise floor continuously, the other spends a cooldown to put
 * a short-lived projection into somebody else's plot. Giving each its own capability is what lets
 * every one of those callers ask {@link dev.voidcraft.domain.component.ComponentRegistry} an
 * indexed question and get back only the hardware it can actually drive.
 *
 * <p>{@link dev.voidcraft.model.ewar.EwarMode} then trades within whichever emitter is installed,
 * so the building decision (which instrument is bolted to the hull) and the operating decision
 * (what it is doing right now) stay separate.
 *
 * <p>The tuning lives beside the type rather than inside the extension so that retuning electronic
 * warfare is a catalog edit rather than a migration over every emitter anybody has ever built. That
 * is also why {@link #tuningOf(ComponentTypeId)} returns an optional: a type this catalog does not
 * know is a refusal, not a default set of numbers quietly applied to somebody's hardware.
 */
public final class EwarTypes {

    /** The wide-band noise emitter: the one that makes a hull hard to read. */
    public static final ComponentTypeId JAMMER_ARRAY =
            new ComponentTypeId("voidcraft", "ewar/jammer_array");

    /** The projector that puts short-lived false contacts into somebody else's plot. */
    public static final ComponentTypeId DECOY_LAUNCHER =
            new ComponentTypeId("voidcraft", "ewar/decoy_launcher");

    /** The block a jammer array is: place one on a hull and the discovery pass finds it. */
    public static final BlockTypeId JAMMER_ARRAY_BLOCK =
            new BlockTypeId("voidcraft", "jammer_array");

    /** The block a decoy launcher is. */
    public static final BlockTypeId DECOY_LAUNCHER_BLOCK =
            new BlockTypeId("voidcraft", "decoy_launcher");

    /** Declared by jammer arrays; the field builder's capability query. */
    public static final CapabilityId EWAR_EMITTER = new CapabilityId("voidcraft", "ewar/emitter");

    /**
     * The classes both emitters are built in (Issue #271): all three. A class changes an emitter's
     * strength and draw ({@link EwarEmitterTuning#inClass}), a light jammer is noise-only
     * ({@link #modeSupported}), and a capital decoy launcher launches twice as often
     * ({@code SpoofTuning.launchIntervalTicksFor}).
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** Declared by decoy launchers; the spoof store's capability query. */
    public static final CapabilityId EWAR_DECOY = new CapabilityId("voidcraft", "ewar/decoy");

    /**
     * The jammer array: 1,500 m over a 180 degree hemisphere, strong on the boresight and a
     * quarter as strong at the arc's edge. It is the instrument a ship fits to be hard to read,
     * and in {@link EwarMode#TARGETED} it trades that hemisphere for a 45 degree beam that reaches
     * half again as far and pushes back against one shooter's lock.
     *
     * <p>Its cooling rate is set against its <em>hottest</em> mode rather than its nominal one.
     * {@code TARGETED} makes 1.4 times nominal heat — 7 a tick against a nominal 5 — so 7 a tick of
     * cooling is what closes the duty cycle. A rate chosen against {@code BARRAGE} alone would
     * leave the one mode that exists for defeating a lock diverging, which switches the emitter off
     * permanently the first time a crew uses it properly and reads as a balance choice rather than
     * as the tuning defect it would be. {@code EwarTypesTest} asserts that for every mode of both
     * shipped types.
     */
    public static final EwarEmitterTuning JAMMER_TUNING =
            new EwarEmitterTuning(1500, 180, 800, 200, 5, 7, 400, 240, 300);

    /**
     * The decoy launcher: 900 m in every direction, weaker than a jammer array and cooler with it.
     * Its arc is a full sphere because a projection is put somewhere near the hull rather than
     * aimed through an aperture, and its reach is the distance at which an observer stops being
     * able to believe one at all.
     *
     * <p>Cooling is again set against {@link EwarMode#TARGETED}: 4 a tick made against 5 a tick
     * shed, so every mode closes.
     */
    public static final EwarEmitterTuning DECOY_TUNING =
            new EwarEmitterTuning(900, 360, 500, 500, 3, 5, 240, 120, 400);

    private static final Map<ComponentTypeId, EwarEmitterTuning> TUNINGS = Map.of(
            JAMMER_ARRAY, JAMMER_TUNING,
            DECOY_LAUNCHER, DECOY_TUNING);

    private EwarTypes() {
    }

    /**
     * The tuning a registered emitter type is configured with.
     *
     * @param typeId the component type
     * @return the tuning, empty when the type is not an electronic-warfare emitter
     */
    public static Optional<EwarEmitterTuning> tuningOf(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return Optional.ofNullable(TUNINGS.get(typeId));
    }

    /**
     * The tuning one installed emitter runs: its type's hardware in its class.
     *
     * @param record an emitter's live record
     * @return the tuning, empty when the type is not an emitter
     */
    public static Optional<EwarEmitterTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return tuningOf(record.typeId()).map(tuning -> tuning.inClass(record.grade()));
    }

    /**
     * Whether an emitter of this type and class can be commanded into a mode. A light jammer is a
     * noise jammer: it may radiate {@link EwarMode#BARRAGE} but has no {@link EwarMode#TARGETED}
     * lock-breaking mode. Every other combination supports every mode, as every emitter did before
     * Issue #271.
     *
     * @param typeId the emitter's type
     * @param grade the emitter's class
     * @param mode the requested mode
     * @return false only for a light jammer asked to go targeted
     */
    public static boolean modeSupported(ComponentTypeId typeId, ComponentGrade grade, EwarMode mode) {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(mode, "mode");
        return !(JAMMER_ARRAY.equals(typeId) && grade == ComponentGrade.LIGHT && mode == EwarMode.TARGETED);
    }

    /**
     * The jammer array's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor jammerDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                JAMMER_ARRAY, Set.of(EWAR_EMITTER), new EwarExtensionCodec(JAMMER_ARRAY))
                .withSupportedGrades(GRADES);
    }

    /**
     * The decoy launcher's descriptor.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor decoyDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                DECOY_LAUNCHER, Set.of(EWAR_DECOY), new EwarExtensionCodec(DECOY_LAUNCHER))
                .withSupportedGrades(GRADES);
    }

    /**
     * A catalog containing both emitter types.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers both emitter types into an existing catalog.
     *
     * @param catalog the catalog
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        catalog.register(jammerDescriptor());
        catalog.register(decoyDescriptor());
    }
}

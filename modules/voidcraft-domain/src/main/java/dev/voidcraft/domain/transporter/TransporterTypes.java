package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.transporter.TransporterTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The transporter's machinery as components (ADR-0152 D1, plan sections 5.2 to 5.5): the core that runs an
 * installation, the pads passengers stand on, the emitters over them and the pattern buffer.
 *
 * <p>The core and the buffer are loads fed by conduit ({@link #POWERED}); pads and emitters are the core's bound optics
 * and draw nothing of their own. The console arrives with its commands (T3) and the projector table with its hologram
 * (T6): ADR-0152 amendment 2.
 */
public final class TransporterTypes {

    /** The installation's controller, in every class. */
    public static final ComponentTypeId CORE = new ComponentTypeId("voidcraft", "transporter/core");
    /** A pad: one standing position. */
    public static final ComponentTypeId PAD = new ComponentTypeId("voidcraft", "transporter/pad");
    /** A ceiling emitter over a pad. */
    public static final ComponentTypeId EMITTER = new ComponentTypeId("voidcraft", "transporter/emitter");
    /** The pattern buffer. */
    public static final ComponentTypeId PATTERN_BUFFER = new ComponentTypeId("voidcraft", "transporter/pattern_buffer");

    /** Declared by the core, so installations are found without scanning. */
    public static final CapabilityId CONTROL = new CapabilityId("voidcraft", "transporter/control");
    /** Declared by the core and the buffer: the transporter loads the power allocator serves. */
    public static final CapabilityId POWERED = new CapabilityId("voidcraft", "transporter/powered");
    /** Declared by pads, emitters and buffers: the parts a core binds. */
    public static final CapabilityId BINDABLE = new CapabilityId("voidcraft", "transporter/bindable");

    /** The standard core's block; the light and capital cores are its graded variants. */
    public static final BlockTypeId CORE_BLOCK = new BlockTypeId("voidcraft", "transporter_core");
    /** The pad's block. */
    public static final BlockTypeId PAD_BLOCK = new BlockTypeId("voidcraft", "transporter_pad");
    /** The emitter's block. */
    public static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "transporter_emitter");
    /** The standard buffer's block; the capital buffer is its graded variant. */
    public static final BlockTypeId BUFFER_BLOCK = new BlockTypeId("voidcraft", "pattern_buffer");

    /**
     * A transport inhibitor (plan section 5.8, ADR-0152 Amendments 9 and 15): while served and not OFF, it refuses
     * transports into and out of the rooms it covers.
     */
    public static final ComponentTypeId INHIBITOR = new ComponentTypeId("voidcraft", "transporter/inhibitor");
    /** What an inhibitor does. */
    public static final CapabilityId INHIBITION = new CapabilityId("voidcraft", "transporter/inhibition");
    /** The inhibitor's block. */
    public static final BlockTypeId INHIBITOR_BLOCK = new BlockTypeId("voidcraft", "transporter_inhibitor");

    /**
     * A brig receiver (plan section 5.12): the only landing of an involuntary transport aboard a ship. It binds to the
     * nearest core as a pad does, and draws its own watts: {@value #BRIG_IDLE_WATTS} idle, {@value #BRIG_HOLDING_WATTS}
     * while it holds someone.
     */
    public static final ComponentTypeId BRIG_RECEIVER = new ComponentTypeId("voidcraft", "transporter/brig_receiver");
    /** The brig receiver's block. */
    public static final BlockTypeId BRIG_RECEIVER_BLOCK = new BlockTypeId("voidcraft", "brig_receiver");
    /** The cage a brig receiver raises round its prisoner: owned by the receiver, never placed by hand. */
    public static final BlockTypeId BRIG_FIELD_BLOCK = new BlockTypeId("voidcraft", "brig_field");
    /** A brig receiver's draw while empty, watts (PROPOSED). */
    public static final int BRIG_IDLE_WATTS = 50;
    /** A brig receiver's draw while it holds someone, watts (PROPOSED). */
    public static final int BRIG_HOLDING_WATTS = 300;

    /**
     * A holographic projector table (plan section 5.7): it draws the nearest transporter console's hologram larger and
     * higher in the room, while it is served; unserved, the console's own projector draws it again.
     */
    public static final ComponentTypeId PROJECTOR = new ComponentTypeId("voidcraft", "transporter/projector");
    /** What a projector table does. */
    public static final CapabilityId PROJECTION = new CapabilityId("voidcraft", "transporter/projection");
    /** The standard table's block; the capital table is its graded variant. */
    public static final BlockTypeId PROJECTOR_BLOCK = new BlockTypeId("voidcraft", "holo_projector");
    /** A table is standard or capital. */
    public static final Set<ComponentGrade> PROJECTOR_GRADES = ComponentGrade.standardAndCapital();
    /** The capital table's block. */
    public static final BlockTypeId PROJECTOR_CAPITAL_BLOCK =
            GradedBlocks.variant(PROJECTOR_BLOCK, ComponentGrade.CAPITAL);

    /**
     * A transport beacon on a ship (plan section 5.9, ADR-0152 Amendment 23): a registered destination and extraction
     * point with its own cell, recharged from the ship's power while it is below full. Off a ship a beacon is a world
     * record ({@link TransportBeacons}), not a component.
     */
    public static final ComponentTypeId BEACON = new ComponentTypeId("voidcraft", "transporter/beacon");
    /** What a beacon does. */
    public static final CapabilityId BEACON_SIGNAL = new CapabilityId("voidcraft", "transporter/beacon_signal");
    /** The beacon's block. */
    public static final BlockTypeId BEACON_BLOCK = new BlockTypeId("voidcraft", "transport_beacon");

    /** A core is built in every class. */
    public static final Set<ComponentGrade> CORE_GRADES = ComponentGrade.all();
    /** Pads and emitters have one class. */
    public static final Set<ComponentGrade> OPTIC_GRADES = ComponentGrade.standardOnly();
    /** A buffer is standard or capital. */
    public static final Set<ComponentGrade> BUFFER_GRADES = ComponentGrade.standardAndCapital();

    /** The light core's block. */
    public static final BlockTypeId CORE_LIGHT_BLOCK = GradedBlocks.variant(CORE_BLOCK, ComponentGrade.LIGHT);
    /** The capital core's block. */
    public static final BlockTypeId CORE_CAPITAL_BLOCK = GradedBlocks.variant(CORE_BLOCK, ComponentGrade.CAPITAL);
    /** The capital buffer's block. */
    public static final BlockTypeId BUFFER_CAPITAL_BLOCK = GradedBlocks.variant(BUFFER_BLOCK, ComponentGrade.CAPITAL);
    /** The inhibitor's three classes (plan section 5.8). */
    public static final Set<ComponentGrade> INHIBITOR_GRADES = ComponentGrade.all();
    /** The LIGHT inhibitor's block. */
    public static final BlockTypeId INHIBITOR_LIGHT_BLOCK = GradedBlocks.variant(INHIBITOR_BLOCK, ComponentGrade.LIGHT);
    /** The CAPITAL inhibitor's block. */
    public static final BlockTypeId INHIBITOR_CAPITAL_BLOCK =
            GradedBlocks.variant(INHIBITOR_BLOCK, ComponentGrade.CAPITAL);

    private TransporterTypes() {
    }

    /**
     * Registers the transporter's component types.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        catalog.register(ComponentTypeDescriptor.withoutExtension(CORE, Set.of(CONTROL, POWERED))
                .withSupportedGrades(CORE_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(PAD, Set.of(BINDABLE))
                .withSupportedGrades(OPTIC_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(EMITTER, Set.of(BINDABLE))
                .withSupportedGrades(OPTIC_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(PATTERN_BUFFER, Set.of(POWERED, BINDABLE))
                .withSupportedGrades(BUFFER_GRADES));
        catalog.register(new ComponentTypeDescriptor(INHIBITOR, Set.of(POWERED, INHIBITION), false,
                Optional.of(new InhibitorExtensionCodec())).withSupportedGrades(INHIBITOR_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(BRIG_RECEIVER, Set.of(POWERED, BINDABLE))
                .withSupportedGrades(OPTIC_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(PROJECTOR, Set.of(POWERED, PROJECTION))
                .withSupportedGrades(PROJECTOR_GRADES));
        catalog.register(ComponentTypeDescriptor.withoutExtension(BEACON, Set.of(POWERED, BEACON_SIGNAL))
                .withSupportedGrades(OPTIC_GRADES));
    }

    /**
     * @param type a component type
     * @return whether it is a transporter load the power allocator attaches: a core, a pattern buffer or an inhibitor
     */
    public static boolean isPoweredType(ComponentTypeId type) {
        return CORE.equals(type) || PATTERN_BUFFER.equals(type) || INHIBITOR.equals(type)
                || BRIG_RECEIVER.equals(type) || PROJECTOR.equals(type) || BEACON.equals(type);
    }

    /**
     * What an inhibitor draws while it is on (plan section 5.8, PROPOSED): 60, 150 or 400 W by class.
     *
     * @param grade its class
     * @return its watts
     */
    public static int inhibitorWatts(ComponentGrade grade) {
        return dev.voidcraft.model.transporter.InhibitorRatings.watts(grade);
    }

    /**
     * How far beyond its own room an inhibitor reaches, in rooms by the topology's connections (plan section 5.8,
     * PROPOSED): none, one or two by class.
     *
     * @param grade its class
     * @return its reach in rooms
     */
    public static int inhibitorReach(ComponentGrade grade) {
        return dev.voidcraft.model.transporter.InhibitorRatings.reach(grade);
    }

    /**
     * @param record a component
     * @return its core tuning, empty for anything that is not a transporter core
     */
    public static Optional<TransporterTuning> coreTuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return CORE.equals(record.typeId()) && CORE_GRADES.contains(record.grade())
                ? Optional.of(TransporterTuning.of(record.grade())) : Optional.empty();
    }
}

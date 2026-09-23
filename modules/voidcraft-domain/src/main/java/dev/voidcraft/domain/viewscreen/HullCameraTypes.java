package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The physical hull-camera component Issue #215 adds.
 *
 * <p>The camera remains one component: integrity, damage, and its power attachment all name the
 * same stable component key. It deliberately is not a {@code PowerTypes.CONSUMER}; the power
 * allocator attaches real gameplay loads (sensors and life support already use that route) to the
 * cell where their owning component sits.
 */
public final class HullCameraTypes {

    /** The physical component backed by one placed hull-camera block. */
    public static final ComponentTypeId HULL_CAMERA =
            new ComponentTypeId("voidcraft", "viewscreen/hull_camera");

    /** Capability used for bounded same-ship camera lookup. */
    public static final CapabilityId HULL_CAMERA_CAPABILITY =
            new CapabilityId("voidcraft", "viewscreen/hull_camera");

    /** The block that authors the camera component. */
    public static final BlockTypeId HULL_CAMERA_BLOCK =
            new BlockTypeId("voidcraft", "hull_camera");

    /** Four watts is visible to the allocation system without competing with life support. */
    public static final HullCameraTuning TUNING = new HullCameraTuning(4, 500);

    private HullCameraTypes() {
    }

    /**
     * Returns the fixed tuning only for this component type.
     *
     * @param typeId a component type
     * @return the camera tuning when the type is a hull camera
     */
    public static Optional<HullCameraTuning> tuningOf(ComponentTypeId typeId) {
        return HULL_CAMERA.equals(Objects.requireNonNull(typeId, "typeId"))
                ? Optional.of(TUNING)
                : Optional.empty();
    }

    /**
     * The camera component descriptor.
     *
     * @return a descriptor with no private extension payload
     */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(
                HULL_CAMERA, Set.of(HULL_CAMERA_CAPABILITY));
    }

    /**
     * Adds the camera descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}

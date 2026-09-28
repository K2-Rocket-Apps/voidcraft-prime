package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The catalog entry for one component type: its capabilities, whether it carries an extension, and
 * the codec that owns that extension's schema.
 *
 * @param typeId the type this descriptor is for
 * @param capabilities the capabilities this type declares; may be empty; defensively copied
 * @param extensionRequired whether register/restore must supply an extension of this type
 * @param extensionCodec the codec for the extension, empty when the type has no extra state
 * @param supportedGrades the classes a component of this type may be registered in (Issue #271);
 *     never empty and always containing {@link ComponentGrade#STANDARD}, because every type is
 *     standard first and a class is a variant of it. Defensively copied
 */
public record ComponentTypeDescriptor(
        ComponentTypeId typeId,
        Set<CapabilityId> capabilities,
        boolean extensionRequired,
        Optional<ComponentExtensionCodec> extensionCodec,
        Set<ComponentGrade> supportedGrades) {

    public ComponentTypeDescriptor {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(extensionCodec, "extensionCodec");
        Objects.requireNonNull(supportedGrades, "supportedGrades");
        capabilities = Set.copyOf(capabilities);
        supportedGrades = Set.copyOf(supportedGrades);
        if (!supportedGrades.contains(ComponentGrade.STANDARD)) {
            throw new IllegalArgumentException(
                    "type " + typeId + " must support the STANDARD class, got " + supportedGrades);
        }
        for (CapabilityId capability : capabilities) {
            Objects.requireNonNull(capability, "capability");
        }
        if (extensionRequired && extensionCodec.isEmpty()) {
            throw new IllegalArgumentException(
                    "type " + typeId + " requires an extension but registered no codec");
        }
        if (extensionCodec.isPresent() && !extensionCodec.get().typeId().equals(typeId)) {
            throw new IllegalArgumentException(
                    "extension codec type " + extensionCodec.get().typeId()
                            + " does not match descriptor type " + typeId);
        }
        if (extensionCodec.isPresent() && extensionCodec.get().schemaVersion() < 1) {
            throw new IllegalArgumentException(
                    "extension codec schema version must be positive, got "
                            + extensionCodec.get().schemaVersion());
        }
    }

    /**
     * A type that exists in {@link ComponentGrade#STANDARD} only, the shape every descriptor had
     * before Issue #271.
     *
     * @param typeId the type this descriptor is for
     * @param capabilities the capabilities this type declares
     * @param extensionRequired whether register/restore must supply an extension of this type
     * @param extensionCodec the codec for the extension, empty when the type has no extra state
     */
    public ComponentTypeDescriptor(
            ComponentTypeId typeId,
            Set<CapabilityId> capabilities,
            boolean extensionRequired,
            Optional<ComponentExtensionCodec> extensionCodec) {
        this(typeId, capabilities, extensionRequired, extensionCodec, ComponentGrade.standardOnly());
    }

    /**
     * This descriptor, admitting exactly {@code grades}.
     *
     * @param grades the supported classes; must contain {@link ComponentGrade#STANDARD}
     * @return the widened descriptor
     */
    public ComponentTypeDescriptor withSupportedGrades(Set<ComponentGrade> grades) {
        Objects.requireNonNull(grades, "grades");
        return new ComponentTypeDescriptor(
                typeId, capabilities, extensionRequired, extensionCodec, grades);
    }

    /**
     * Whether a component of this type may be registered in {@code grade}.
     *
     * @param grade the requested class
     * @return true when supported
     */
    public boolean supports(ComponentGrade grade) {
        return supportedGrades.contains(Objects.requireNonNull(grade, "grade"));
    }

    /**
     * A type with no extension payload.
     *
     * @param typeId the type
     * @param capabilities the capabilities
     * @return the descriptor
     */
    public static ComponentTypeDescriptor withoutExtension(
            ComponentTypeId typeId, Set<CapabilityId> capabilities) {
        return new ComponentTypeDescriptor(typeId, capabilities, false, Optional.empty());
    }

    /**
     * A type whose extra state is required and codec-owned.
     *
     * @param typeId the type
     * @param capabilities the capabilities
     * @param codec the extension codec
     * @return the descriptor
     */
    public static ComponentTypeDescriptor withRequiredExtension(
            ComponentTypeId typeId, Set<CapabilityId> capabilities, ComponentExtensionCodec codec) {
        return new ComponentTypeDescriptor(typeId, capabilities, true, Optional.of(codec));
    }
}

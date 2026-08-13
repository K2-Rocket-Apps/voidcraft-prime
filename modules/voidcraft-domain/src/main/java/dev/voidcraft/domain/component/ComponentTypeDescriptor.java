package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.CapabilityId;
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
 */
public record ComponentTypeDescriptor(
        ComponentTypeId typeId,
        Set<CapabilityId> capabilities,
        boolean extensionRequired,
        Optional<ComponentExtensionCodec> extensionCodec) {

    public ComponentTypeDescriptor {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(extensionCodec, "extensionCodec");
        capabilities = Set.copyOf(capabilities);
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

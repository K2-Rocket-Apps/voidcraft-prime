package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;

/**
 * The codec for one component type's extension payload.
 *
 * <p>The type owns the schema: the registry and the persistence codec both ask this object to
 * turn a typed extension into bytes and back. An unknown type or schema is a refusal, not a blob
 * stored for later.
 *
 * <p>Implementations must hold immutable configuration and no mutable per-call state. A persistence
 * codec's frozen type catalog can invoke this codec on a worker while the game thread uses the same descriptor.
 */
public interface ComponentExtensionCodec {

    /**
     * The type this codec serves.
     *
     * @return the type id
     */
    ComponentTypeId typeId();

    /**
     * The schema version this codec writes and currently reads.
     *
     * @return a positive schema version
     */
    int schemaVersion();

    /**
     * Encode a live extension into bytes.
     *
     * @param extension the payload, whose {@link ComponentExtension#typeId()} must match
     *     {@link #typeId()}
     * @return the encoded bytes, never null; may be empty
     */
    byte[] encode(ComponentExtension extension);

    /**
     * Decode bytes previously produced by {@link #encode(ComponentExtension)}.
     *
     * @param payload the encoded bytes
     * @param schemaVersion the schema version recorded next to the bytes
     * @return the typed extension
     * @throws IllegalArgumentException the bytes or version cannot be interpreted honestly
     */
    ComponentExtension decode(byte[] payload, int schemaVersion);
}

package dev.voidcraft.model.component;

/** Durable origin of a component's stable identity. */
public enum ComponentOrigin {

    /** Registered explicitly by a subsystem rather than inferred from a block. */
    EXPLICIT,

    /** Registered by physical block discovery and revalidated across later state changes. */
    PHYSICAL
}

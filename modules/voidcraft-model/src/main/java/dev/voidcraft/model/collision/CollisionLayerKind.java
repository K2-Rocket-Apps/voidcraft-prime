package dev.voidcraft.model.collision;

/** The layer a collision's authorized work is spent on (master plan sections 5.2 and 8.2). */
public enum CollisionLayerKind {
    /** A shield bubble face. */
    SHIELD,
    /** A hull polarization field. */
    HULL_FIELD,
    /** Hull or armour material. */
    MATERIAL
}

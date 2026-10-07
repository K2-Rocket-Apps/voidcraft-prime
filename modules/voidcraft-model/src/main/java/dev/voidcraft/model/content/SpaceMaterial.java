package dev.voidcraft.model.content;

/**
 * What one cell of a realized structure is made of, abstractly (ADR-0109 D7).
 *
 * <p>A blueprint says "hull plate here"; the platform decides which block that is. The inward modules
 * cannot name a block, and an abstract palette is what lets a blueprint be tested without a game and
 * lets the choice of blocks change without changing any object's shape.
 */
public enum SpaceMaterial {

    /** The light grey outer rock of an asteroid. */
    ROCK_STONE,

    /** The dark body of an asteroid. */
    ROCK_DEEP,

    /** Patches of paler rock in an asteroid. */
    ROCK_TUFF,

    /** Iron ore buried in an asteroid. */
    ORE_IRON,

    /** Copper ore buried in an asteroid. */
    ORE_COPPER,

    /** Structural hull skin. */
    HULL_PLATE,

    /** A structural rib at a hull's corners and a mast. */
    HULL_RIB,

    /** Interior wall panelling. */
    HULL_PANEL,

    /** A window. */
    HULL_WINDOW,

    /** A lit panel. */
    HULL_LIGHT,

    /** A floor you can walk on inside a structure. */
    WALKWAY,

    /** An open grating. */
    GRATING,

    /** Burnt, fused hull. */
    SLAG,

    /** A chest holding loot; the blueprint says what is in it. */
    LOOT_CHEST
}

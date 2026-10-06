package dev.voidcraft.model.content;

/**
 * What kind of content object something is (ADR-0108).
 *
 * <p>The class decides how an object is placed and, in later slices, how it is realized and what it
 * does. It never decides authority: the server owns every object whatever its class.
 *
 * <p><b>Append-only.</b> Later slices add classes with the code that realizes them; a constant
 * nothing produces is a placeholder, and ADR-0025 removed one for exactly that reason.
 */
public enum ContentClass {

    /** A rock. Block-built when it is near, so it is confined to the dimension's build slab. */
    ASTEROID(true);

    private final boolean blockForm;

    ContentClass(boolean blockForm) {
        this.blockForm = blockForm;
    }

    /**
     * Whether objects of this class are built from blocks, which confines them to the build slab
     * ({@link SlabBand}) because a block cannot exist outside the dimension's height.
     *
     * @return true for a block-built class
     */
    public boolean blockForm() {
        return blockForm;
    }
}

package dev.voidcraft.persistence.component;

/**
 * The global component-key minting counter, persisted alongside per-ship files so a restart never
 * reissues a key.
 *
 * @param nextKeyValue the next value {@link dev.voidcraft.model.component.ComponentKey} minting
 *     will use; positive
 */
public record ComponentCatalogSnapshot(long nextKeyValue) {

    /** The catalog a server with no prior component persistence starts from. */
    public static final ComponentCatalogSnapshot EMPTY = new ComponentCatalogSnapshot(1L);

    public ComponentCatalogSnapshot {
        if (nextKeyValue <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + nextKeyValue);
        }
    }
}

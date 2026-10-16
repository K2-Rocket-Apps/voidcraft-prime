package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import java.util.Map;
import java.util.Objects;

/**
 * How each celestial body that content describes is drawn and turned (ADR-0126 D1), beside
 * {@link AppearanceTable} and for the same reason: the registry's persisted bodies need no new
 * field, and the server attaches the look only when it projects a body. A body with no entry gets
 * {@link BodyLook#plain}.
 *
 * <p>Thread ownership: the server game thread. {@link #replace} swaps the whole table, and only
 * looks {@link VisualClearance} admitted are ever put in it.
 */
public final class LookTable {

    private Map<CelestialKey, BodyLook> byKey = Map.of();

    /**
     * Replace the table.
     *
     * @param newTable the looks by body key; copied
     */
    public void replace(Map<CelestialKey, BodyLook> newTable) {
        this.byKey = Map.copyOf(Objects.requireNonNull(newTable, "newTable"));
    }

    /**
     * @param key a body
     * @param kind what the body is
     * @return its look, or the plain look for its kind
     */
    public BodyLook of(CelestialKey key, CelestialKind kind) {
        BodyLook named = byKey.get(Objects.requireNonNull(key, "key"));
        return named != null ? named : BodyLook.plain(Objects.requireNonNull(kind, "kind"));
    }

    /** @return every look in the table */
    public Map<CelestialKey, BodyLook> all() {
        return byKey;
    }
}

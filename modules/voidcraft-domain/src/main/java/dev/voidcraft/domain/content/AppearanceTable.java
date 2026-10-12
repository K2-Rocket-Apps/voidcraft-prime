package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.Map;
import java.util.Objects;

/**
 * The look of each celestial body that is not the default for its kind (ADR-0109 D5).
 *
 * <p>Content data names an appearance; the server holds it here and attaches it when it projects the
 * body. The registry's persisted bodies therefore need no new field, and a client needs no table keyed
 * by body name. A body with no entry gets {@link SkyAppearance#defaultFor}.
 *
 * <p>Thread ownership: the server game thread. {@link #replace} swaps the whole table.
 */
public final class AppearanceTable {

    private Map<CelestialKey, SkyAppearance> byKey = Map.of();

    /**
     * Replace the table.
     *
     * @param newTable the appearances by body key; copied
     */
    public void replace(Map<CelestialKey, SkyAppearance> newTable) {
        this.byKey = Map.copyOf(Objects.requireNonNull(newTable, "newTable"));
    }

    /**
     * @param key a body
     * @param kind what the body is
     * @return its appearance, or the default for its kind
     */
    public SkyAppearance of(CelestialKey key, CelestialKind kind) {
        SkyAppearance named = byKey.get(Objects.requireNonNull(key, "key"));
        return named != null ? named : SkyAppearance.defaultFor(Objects.requireNonNull(kind, "kind"));
    }
}

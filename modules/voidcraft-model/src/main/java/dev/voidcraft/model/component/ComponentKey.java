package dev.voidcraft.model.component;

/**
 * Voidcraft's stable identity for one ship component.
 *
 * <p>Unlike a Valkyrien Skies ship id, this value is minted and owned entirely by Voidcraft. It
 * survives unload and restart because {@code voidcraft-persistence} writes it next to the
 * {@link dev.voidcraft.model.ship.ShipKey} it belongs to, not because an engine promised to keep
 * a block-entity id. Zero is refused so a default-initialised field cannot pass for a real
 * component.
 *
 * <p>It is not a client-facing identifier. Entitled projections currently copy this value into a
 * {@code ComponentToken} until Issue #34 makes contacts opaque. Possession of that wire value
 * still grants nothing: mutations go through {@code ComponentCommands}, which refuse every
 * {@code CLIENT} origin whether or not the named key exists.
 *
 * @param value the identity, positive
 */
public record ComponentKey(long value) {

    public ComponentKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("component key must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "component#" + value;
    }
}

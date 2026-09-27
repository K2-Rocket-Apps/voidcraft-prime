package dev.voidcraft.model.shield;

import java.util.Optional;

/**
 * The colour a ship's crew has chosen for its shield bubble (ADR-0063 D13).
 *
 * <p>A crew setting, not a presentation preference: it belongs to the ship, the server holds it on
 * the shield bank, a Tactical seat changes it through {@code voidcraft:shield.set_colour}, and every
 * committed impact carries it, so everybody near the ship sees the same bubble. It changes nothing
 * the simulation decides — no absorption, no frequency, no collapse reads it.
 *
 * <p>{@link #wireId()} is what a save file and a packet carry, and it is fixed per constant rather
 * than taken from {@link #ordinal()}: reordering or inserting a constant must never turn a saved blue
 * shield amber. A new colour takes the next unused id.
 */
public enum ShieldColour {

    /** A TNG-style shield blue; what every ship starts with. */
    BLUE(0),

    /** The green of ADR-0063's reference art, the bubble's colour before this setting existed. */
    GREEN(1),

    /** A warm amber. */
    AMBER(2),

    /** A violet. */
    VIOLET(3);

    /** The colour a ship has until its crew chooses another, and what older saves load as. */
    public static final ShieldColour DEFAULT = BLUE;

    private static final ShieldColour[] BY_WIRE_ID = byWireId();

    private final int wireId;

    ShieldColour(int wireId) {
        this.wireId = wireId;
    }

    /**
     * The stable id a save file or a packet carries for this colour.
     *
     * @return a small non-negative integer, unique per constant
     */
    public int wireId() {
        return wireId;
    }

    /**
     * The colour a stored or received id names.
     *
     * @param wireId the id
     * @return the colour, empty when this build has no colour with that id
     */
    public static Optional<ShieldColour> fromWire(int wireId) {
        return wireId < 0 || wireId >= BY_WIRE_ID.length || BY_WIRE_ID[wireId] == null
                ? Optional.empty()
                : Optional.of(BY_WIRE_ID[wireId]);
    }

    /**
     * The colour a console's cycle control offers after this one: the next id, wrapping round.
     *
     * @return the next colour
     */
    public ShieldColour next() {
        return BY_WIRE_ID[(wireId + 1) % BY_WIRE_ID.length];
    }

    private static ShieldColour[] byWireId() {
        ShieldColour[] table = new ShieldColour[values().length];
        for (ShieldColour colour : values()) {
            if (colour.wireId < 0 || colour.wireId >= table.length || table[colour.wireId] != null) {
                throw new ExceptionInInitializerError("shield colour ids must be dense and unique: " + colour);
            }
            table[colour.wireId] = colour;
        }
        return table;
    }
}

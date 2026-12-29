package dev.voidcraft.model.shield;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Objects;

/**
 * What struck a shield, as presentation reads it: the kind of weapon or contact behind one committed
 * hit, so that a client can draw a beam's hit differently from a torpedo's or a flak pellet's.
 *
 * <p>Derived on the server from the hit's own provenance (the weapon or munition kind the fire
 * pipeline already carries, the flak burst, point defence, or a collision); never decided by a
 * client and never consulted by any damage or shield arithmetic. Each constant has a stable one-byte
 * {@linkplain #wireId() wire id}; constants are append-only, and an id a reader does not know decodes
 * to {@link #OTHER}.
 */
public enum ShieldHitSource {

    /** Anything not named below: a fixture, a vanilla explosion, a developer {@code shield hit}. */
    OTHER(0),

    /** A beam mount's pulse. */
    BEAM(1),

    /** A phaser array (a bank, or one firing for point defence) or a handheld phaser. */
    PHASER(2),

    /** A spinal mount. */
    SPINAL(3),

    /** A torpedo's detonation. */
    TORPEDO(4),

    /** A missile's detonation. */
    MISSILE(5),

    /** A Nullstar's detonation. */
    NULLSTAR(6),

    /** A flak burst's pellets. */
    FLAK(7),

    /** Another hull or the ground meeting the field. */
    COLLISION(8);

    private static final ShieldHitSource[] BY_WIRE_ID = byWireId();

    private final byte wireId;

    ShieldHitSource(int wireId) {
        this.wireId = (byte) wireId;
    }

    /** This source's stable one-byte wire id. */
    public byte wireId() {
        return wireId;
    }

    /**
     * The source a ship-mounted weapon's shot is.
     *
     * @param kind the firing mount's kind
     * @return its source
     */
    public static ShieldHitSource of(WeaponKind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case BEAM -> BEAM;
            case SPINAL -> SPINAL;
            case PHASER_ARRAY -> PHASER;
            case NULLSTAR -> NULLSTAR;
            case FLAK -> FLAK;
        };
    }

    /**
     * The source a round's detonation is.
     *
     * @param kind the round's munition
     * @return its source
     */
    public static ShieldHitSource of(MunitionKind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case TORPEDO -> TORPEDO;
            case MISSILE -> MISSILE;
            case NULLSTAR -> NULLSTAR;
            case FLAK -> FLAK;
        };
    }

    /** The source a wire id names; an id this build does not know is {@link #OTHER}. */
    public static ShieldHitSource fromWireId(int wireId) {
        int id = wireId & 0xFF;
        if (id < BY_WIRE_ID.length && BY_WIRE_ID[id] != null) {
            return BY_WIRE_ID[id];
        }
        return OTHER;
    }

    private static ShieldHitSource[] byWireId() {
        int max = 0;
        for (ShieldHitSource source : values()) {
            max = Math.max(max, source.wireId & 0xFF);
        }
        ShieldHitSource[] table = new ShieldHitSource[max + 1];
        for (ShieldHitSource source : values()) {
            int id = source.wireId & 0xFF;
            if (table[id] != null) {
                throw new IllegalStateException("duplicate shield hit source wire id " + id);
            }
            table[id] = source;
        }
        return table;
    }
}

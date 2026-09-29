package dev.voidcraft.model.tractor;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one tractor emitter, persisted with its component (ADR-0072 D7, ADR-0081 D2).
 *
 * <p><b>What persists and what does not.</b> The crew's strength setting persists, as a weapon's
 * frequency does: it is a standing setting of the equipment. So does its tow length (ADR-0081), for the
 * same reason. Heat persists, quantised, because a restart must not cool an emitter that was about to
 * trip. The link itself does not — a restart releases every beam, exactly as it retires every lock and
 * every station session — so nothing about a target, a mode or a latch is here.
 *
 * @param typeId the registered tractor emitter type
 * @param strengthPermille the crew's strength setting, 100..1000
 * @param heat the emitter's heat, quantised by {@code TractorBehaviour#heatQuantum}, non-negative
 * @param tripped whether the emitter is tripped and has not yet cooled below its warning
 * @param towLengthDecimetres the crew's tow length in tenths of a metre, already clamped to the emitter's
 *     standoff and range when it was set; {@code 0} when none was set, which tows at the length the beam
 *     latched or changed to TOW at
 */
public record TractorEmitterExtension(
        ComponentTypeId typeId, int strengthPermille, int heat, boolean tripped, int towLengthDecimetres)
        implements ComponentExtension {

    /** Schema version 2: strength, heat, tripped, tow length, big-endian. Version 1 had no tow length. */
    public static final int SCHEMA_VERSION = 2;

    /** The lowest strength a crew may set; below it the emitter would draw its base load for nothing. */
    public static final int MIN_STRENGTH_PERMILLE = 100;

    /** Full strength, which is what a freshly placed emitter starts at. */
    public static final int MAX_STRENGTH_PERMILLE = 1000;

    /**
     * The longest tow length an emitter can hold as a setting, tenths of a metre: 300 m, past every
     * class's range, so every setting a command clamps into its class fits.
     */
    public static final int MAX_TOW_LENGTH_DECIMETRES = 3_000;

    public TractorEmitterExtension {
        Objects.requireNonNull(typeId, "typeId");
        if (strengthPermille < MIN_STRENGTH_PERMILLE || strengthPermille > MAX_STRENGTH_PERMILLE) {
            throw new IllegalArgumentException("tractor strength must be " + MIN_STRENGTH_PERMILLE + ".."
                    + MAX_STRENGTH_PERMILLE + " permille, got " + strengthPermille);
        }
        if (heat < 0) {
            throw new IllegalArgumentException("tractor heat must not be negative, got " + heat);
        }
        if (towLengthDecimetres < 0 || towLengthDecimetres > MAX_TOW_LENGTH_DECIMETRES) {
            throw new IllegalArgumentException("tractor tow length must be 0.." + MAX_TOW_LENGTH_DECIMETRES
                    + " decimetres, got " + towLengthDecimetres);
        }
    }

    /**
     * An extension with no tow length set: what every emitter persisted before ADR-0081 reads as.
     *
     * @param typeId the emitter type
     * @param strengthPermille the strength setting
     * @param heat the quantised heat
     * @param tripped whether it is tripped
     */
    public TractorEmitterExtension(ComponentTypeId typeId, int strengthPermille, int heat, boolean tripped) {
        this(typeId, strengthPermille, heat, tripped, 0);
    }

    /**
     * A freshly placed or installed emitter: full strength, cold, no tow length set.
     *
     * @param typeId the emitter type
     * @return the extension
     */
    public static TractorEmitterExtension initial(ComponentTypeId typeId) {
        return new TractorEmitterExtension(typeId, MAX_STRENGTH_PERMILLE, 0, false, 0);
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "tractor:strength=%d heat=%d tripped=%s tow=%.1fm", strengthPermille,
                heat, tripped, towLengthDecimetres / 10.0);
    }

    /** @return whether the crew has set a tow length */
    public boolean hasTowLength() {
        return towLengthDecimetres > 0;
    }

    /** @return the crew's tow length in metres, or zero when none is set */
    public double towLengthMetres() {
        return towLengthDecimetres / 10.0;
    }

    /**
     * This extension at another strength.
     *
     * @param permille the new setting
     * @return the updated payload
     */
    public TractorEmitterExtension withStrength(int permille) {
        return new TractorEmitterExtension(typeId, permille, heat, tripped, towLengthDecimetres);
    }

    /**
     * This extension with another heat state.
     *
     * @param nextHeat the quantised heat
     * @param nextTripped whether it is tripped
     * @return the updated payload
     */
    public TractorEmitterExtension withHeat(int nextHeat, boolean nextTripped) {
        return new TractorEmitterExtension(typeId, strengthPermille, nextHeat, nextTripped, towLengthDecimetres);
    }

    /**
     * This extension with another tow length.
     *
     * @param decimetres the new setting, tenths of a metre
     * @return the updated payload
     */
    public TractorEmitterExtension withTowLength(int decimetres) {
        return new TractorEmitterExtension(typeId, strengthPermille, heat, tripped, decimetres);
    }

    /**
     * A turned emitter keeps everything it had (ADR-0081): its heat and its trip, so a turn is not a way to
     * cool a beam or clear an overheat, and the crew's strength and tow length. Nothing here follows the axis.
     *
     * @param predecessor the displaced emitter's payload
     * @return the predecessor's state on this type, or this payload if the predecessor was not an emitter's
     */
    @Override
    public TractorEmitterExtension reauthoredFrom(ComponentExtension predecessor) {
        if (!(predecessor instanceof TractorEmitterExtension previous)) {
            return this;
        }
        return new TractorEmitterExtension(typeId, previous.strengthPermille(), previous.heat(), previous.tripped(),
                previous.towLengthDecimetres());
    }
}

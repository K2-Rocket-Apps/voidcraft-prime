package dev.voidcraft.model.tractor;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one tractor emitter, persisted with its component (ADR-0072 D7).
 *
 * <p><b>What persists and what does not.</b> The crew's strength setting persists, as a weapon's
 * frequency does: it is a standing setting of the equipment. Heat persists, quantised, because a
 * restart must not cool an emitter that was about to trip. The link itself does not — a restart
 * releases every beam, exactly as it retires every lock and every station session — so nothing about
 * a target, a mode or a latch is here.
 *
 * @param typeId the registered tractor emitter type
 * @param strengthPermille the crew's strength setting, 100..1000
 * @param heat the emitter's heat, quantised by {@code TractorBehaviour#heatQuantum}, non-negative
 * @param tripped whether the emitter is tripped and has not yet cooled below its warning
 */
public record TractorEmitterExtension(ComponentTypeId typeId, int strengthPermille, int heat, boolean tripped)
        implements ComponentExtension {

    /** Schema version 1: strength, heat, tripped, big-endian. */
    public static final int SCHEMA_VERSION = 1;

    /** The lowest strength a crew may set; below it the emitter would draw its base load for nothing. */
    public static final int MIN_STRENGTH_PERMILLE = 100;

    /** Full strength, which is what a freshly placed emitter starts at. */
    public static final int MAX_STRENGTH_PERMILLE = 1000;

    public TractorEmitterExtension {
        Objects.requireNonNull(typeId, "typeId");
        if (strengthPermille < MIN_STRENGTH_PERMILLE || strengthPermille > MAX_STRENGTH_PERMILLE) {
            throw new IllegalArgumentException("tractor strength must be " + MIN_STRENGTH_PERMILLE + ".."
                    + MAX_STRENGTH_PERMILLE + " permille, got " + strengthPermille);
        }
        if (heat < 0) {
            throw new IllegalArgumentException("tractor heat must not be negative, got " + heat);
        }
    }

    /**
     * A freshly placed or installed emitter: full strength, cold.
     *
     * @param typeId the emitter type
     * @return the extension
     */
    public static TractorEmitterExtension initial(ComponentTypeId typeId) {
        return new TractorEmitterExtension(typeId, MAX_STRENGTH_PERMILLE, 0, false);
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "tractor:strength=%d heat=%d tripped=%s", strengthPermille, heat, tripped);
    }

    /**
     * This extension at another strength.
     *
     * @param permille the new setting
     * @return the updated payload
     */
    public TractorEmitterExtension withStrength(int permille) {
        return new TractorEmitterExtension(typeId, permille, heat, tripped);
    }

    /**
     * This extension with another heat state.
     *
     * @param nextHeat the quantised heat
     * @param nextTripped whether it is tripped
     * @return the updated payload
     */
    public TractorEmitterExtension withHeat(int nextHeat, boolean nextTripped) {
        return new TractorEmitterExtension(typeId, strengthPermille, nextHeat, nextTripped);
    }
}

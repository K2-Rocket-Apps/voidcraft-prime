package dev.voidcraft.replication.tractor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;

/**
 * One visible tractor beam as the server's publisher tracks it (ADR-0073). Server side only: it still
 * carries the emitter's component key and the target's {@code ShipKey}, which is how an end the tractor
 * system reports is matched to the beam a client was shown. {@link #toSample} is the one place both are
 * dropped on the way to the wire.
 *
 * @param emitterKey the emitter component, server side only
 * @param emitter the emitter cell's centre in the source's model space
 * @param target the held ship, server side only
 * @param attachment the latched cell's centre in the target's model space
 * @param mode what the beam is doing
 * @param strainBand how hard it works, a {@link TractorBeamSample#bandOf band}
 * @param phase whether it holds, broke, or was let go
 */
public record TractorBeamVisual(
        ComponentKey emitterKey, ModelPoint emitter, ShipKey target, ModelPoint attachment, TractorMode mode,
        int strainBand, TractorBeamPhase phase) {

    public TractorBeamVisual {
        Objects.requireNonNull(emitterKey, "emitterKey");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
    }

    /**
     * The same beam, ended.
     *
     * @param ended how it ended
     * @return this beam in that phase
     */
    public TractorBeamVisual ended(TractorBeamPhase ended) {
        return new TractorBeamVisual(emitterKey, emitter, target, attachment, mode, strainBand, ended);
    }

    /**
     * What a client is shown of this beam.
     *
     * @param targetEngineId the Valkyrien Skies id of the held ship, which the client renders it by
     * @return the wire-level sample, carrying neither key
     */
    public TractorBeamSample toSample(long targetEngineId) {
        return new TractorBeamSample(emitter, targetEngineId, attachment, mode, strainBand, phase);
    }

    /** @return whether another visual is the same beam: one emitter holding one hull */
    boolean sameBeam(TractorBeamVisual other) {
        return emitterKey.equals(other.emitterKey) && target.equals(other.target);
    }
}

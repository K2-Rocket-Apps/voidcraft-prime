package dev.voidcraft.replication.tractor;

import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What of one ship's tractor beams a watching client may see (ADR-0073 D1): its latched links, in
 * emitter order, at most {@link TractorBeamStyle#MAX_BEAMS_PER_SHIP}.
 *
 * <p>An emitter that holds nothing is not in the result, so a hull's emitter layout is not disclosed
 * by this channel; a link's force, strain number, power, heat and faults never leave the server —
 * the strain is reduced to a {@linkplain TractorBeamSample#bandOf band}.
 */
public final class TractorBeamProjector {

    private TractorBeamProjector() {
    }

    /**
     * Projects one ship's live beams.
     *
     * @param emitters the ship's emitters, as {@code TractorSystem#emittersOf} reports them
     * @return the held beams, in component-key order, capped
     */
    public static List<TractorBeamVisual> project(List<TractorViews.Emitter> emitters) {
        Objects.requireNonNull(emitters, "emitters");
        List<TractorBeamVisual> beams = new ArrayList<>(Math.min(emitters.size(), TractorBeamStyle.MAX_BEAMS_PER_SHIP));
        for (TractorViews.Emitter emitter : emitters) {
            if (beams.size() >= TractorBeamStyle.MAX_BEAMS_PER_SHIP) {
                break;
            }
            emitter.link().ifPresent(link -> beams.add(new TractorBeamVisual(
                    emitter.emitter(), emitter.cell().centreInModel(), link.target(),
                    link.attachmentCell().centreInModel(), link.mode(),
                    TractorBeamSample.bandOf(link.strainLimit() > 0.0 ? link.strain() / link.strainLimit() : 1.0),
                    TractorBeamPhase.HELD)));
        }
        return List.copyOf(beams);
    }
}

package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.client.tractor.TractorEmitterStates;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.jetbrains.annotations.Nullable;

/**
 * The logic's side of the movie's readout (tractor v2, join item D): what the server said of the emitters of the group
 * in the film. Each is numbered as the ship's emitters are (server slot order, from 1). The group is the lead's: its
 * group's members when it has one, else the lead and the film's second emitter. Pure; it decides nothing.
 */
final class TractorReadout {

    /**
     * What charges.
     *
     * @param booting whether it is still booting (else charging)
     * @param quick the number of an emitter quick-charging to help, when it is that
     * @param done how far, 0 to 1
     * @param left seconds left
     */
    record Charge(boolean booting, OptionalInt quick, double done, double left) {
    }

    /**
     * @param emitters each emitter of the group, its number and heat
     * @param twentieths the hardest-working one's strain, when one is known
     * @param charge what boots or charges, when one does
     */
    record Readout(List<TractorMovieCard.Emitter> emitters, OptionalInt twentieths, Optional<Charge> charge) {
    }

    private TractorReadout() {
    }

    /**
     * @param ship every emitter of the film's source ship the client was told of, in the server's order
     * @param lead the film's lead emitter
     * @param second its second, when there is one
     * @param tick the client's tractor clock
     * @param partial the frame's part of a tick
     */
    static Readout of(List<TractorEmitterStates.View> ship, ModelPoint lead, @Nullable ModelPoint second, long tick,
            double partial) {
        BlockCell first = cell(lead);
        BlockCell other = second == null ? null : cell(second);
        int group = 0;
        for (TractorEmitterStates.View view : ship) {
            if (view.sample().cell().equals(first)) {
                group = view.sample().groupId();
            }
        }
        List<TractorMovieCard.Emitter> emitters = new ArrayList<>();
        int worst = -1;
        Charge charge = null;
        int number = 0;
        for (TractorEmitterStates.View view : ship) {
            number++;
            TractorEmitterSample sample = view.sample();
            boolean isLead = sample.cell().equals(first);
            boolean in = isLead || sample.cell().equals(other) || group > 0 && sample.groupId() == group;
            if (!in) {
                continue;
            }
            emitters.add(new TractorMovieCard.Emitter(number, sample.heat()));
            worst = Math.max(worst, sample.strainTwentieths());
            boolean booting = sample.phase() == TractorEmitterPhase.BOOTING;
            if ((booting || sample.phase() == TractorEmitterPhase.CHARGING) && (charge == null || isLead)) {
                OptionalInt quick = sample.has(TractorEmitterSample.QUICK) && !isLead ? OptionalInt.of(number)
                        : OptionalInt.empty();
                charge = new Charge(booting, quick, view.progress(tick, partial),
                        view.remainingSeconds(tick, partial));
            }
        }
        return new Readout(List.copyOf(emitters), worst < 0 ? OptionalInt.empty() : OptionalInt.of(worst),
                Optional.ofNullable(charge));
    }

    private static BlockCell cell(ModelPoint at) {
        return new BlockCell((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
    }
}

package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How long each beam has been there and how it ended, kept from one frame to the next. The store of beams says only
 * which there are; the film needs to know when each began and goes on for a moment after it ended. Render thread only.
 */
final class BeamLives {

    /** What the middle of each of the server's strain bands comes to. */
    private static final double[] STRAIN = {0.08, 0.36, 0.65, 0.95};
    /** After a gap this long, seconds, nothing that was there before is gone on with. */
    private static final double GAP = 1.0;
    private static final double SETTLES = 3.0;

    private final Map<Key, Life> lives = new HashMap<>();
    private double last = Double.NaN;

    /** A beam is the same one while its emitter holds the same hull, whatever its mode and its grip. */
    private record Key(long source, ModelPoint emitter, long target) {
    }

    /**
     * One beam now.
     *
     * @param source the ship it comes from
     * @param sample the last the server said of it
     * @param since when it began, on the caller's clock
     * @param age seconds since then
     * @param ended seconds since it ended, under 0 while it holds
     * @param endedAt when it ended, on the caller's clock
     * @param snapped whether it was torn
     * @param strain 0 to 1, running after what the server says
     */
    record Life(long source, TractorBeamSample sample, double since, double age, double ended, double endedAt,
            boolean snapped, double strain) {

        private boolean over() {
            return ended >= 0.0 && BeamFilm.pieces(sample.mode(), age, ended, snapped, strain).isEmpty();
        }
    }

    /**
     * @param seconds the clock
     * @param beams the beams the store has now
     * @return every beam to draw, those that just ended among them
     */
    List<Life> now(double seconds, List<Beam> beams) {
        double step = seconds - last;
        if (!(step >= 0.0 && step <= GAP) && !lives.isEmpty() && (step < 0.0 || beams.isEmpty() || step > 5.0)) {
            lives.clear();
        }
        double follow = 1.0 - Math.exp(-SETTLES * Math.max(0.0, Math.min(GAP, Double.isNaN(step) ? 0.0 : step)));
        last = seconds;
        Map<Key, Beam> told = new HashMap<>();
        for (Beam beam : beams) {
            told.put(new Key(beam.sourceId(), beam.sample().emitter(), beam.sample().targetId()), beam);
        }
        for (Map.Entry<Key, Beam> each : told.entrySet()) {
            Beam beam = each.getValue();
            boolean holds = beam.sample().phase() == TractorBeamPhase.HELD && !beam.ending();
            Life was = lives.get(each.getKey());
            double wanted = STRAIN[beam.sample().strainBand()];
            if (was == null || holds && was.endedAt() >= 0.0 && was.sample().phase() != TractorBeamPhase.HELD) {
                if (holds) {
                    lives.put(each.getKey(), new Life(beam.sourceId(), beam.sample(), seconds, 0.0, -1.0, -1.0, false,
                            wanted));
                }
                continue;
            }
            double strain = was.strain() + (wanted - was.strain()) * follow;
            double endedAt = holds ? -1.0 : was.endedAt() >= 0.0 ? was.endedAt() : seconds;
            lives.put(each.getKey(), new Life(was.source(), beam.sample(), was.since(), 0.0, 0.0, endedAt,
                    beam.sample().phase() == TractorBeamPhase.BROKEN, strain));
        }
        List<Life> shown = new ArrayList<>();
        lives.replaceAll((key, life) -> {
            double endedAt = life.endedAt() < 0.0 && !told.containsKey(key) ? seconds : life.endedAt();
            return new Life(life.source(), life.sample(), life.since(), seconds - life.since(),
                    endedAt < 0.0 ? -1.0 : seconds - endedAt, endedAt, life.snapped(), life.strain());
        });
        lives.values().removeIf(Life::over);
        shown.addAll(lives.values());
        return shown;
    }

    void clear() {
        lives.clear();
    }
}

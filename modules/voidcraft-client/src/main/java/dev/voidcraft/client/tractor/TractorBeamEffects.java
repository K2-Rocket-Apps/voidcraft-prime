package dev.voidcraft.client.tractor;

import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The client's bounded set of visible tractor beams, and the only thing that decides how long one is
 * drawn after the server stops saying so (ADR-0073 D3). Pure: no Minecraft or Valkyrien Skies type,
 * so the whole cap, fade and cue policy is unit-tested with no game running.
 *
 * <p><b>The client never decides that a beam holds.</b> A beam is drawn because an authoritative
 * sample said so and stops when the authoritative set stops carrying it — fading over
 * {@link TractorBeamCadence#CLIENT_FADE_TICKS}, whether it ended ({@code BROKEN}, {@code RELEASED}),
 * dropped out of the set, or its ship went unheard for {@link TractorBeamCadence#CLIENT_STALE_TICKS}.
 *
 * <p><b>Cues come from transitions this client saw.</b> {@link #accept} answers what it just learned:
 * a beam it had not been drawing is {@link Cue#ENGAGED}, and a beam it was drawing that arrives
 * {@code BROKEN} is {@link Cue#BROKE}. A {@code RELEASED} beam is silent, and so is an ended beam this
 * client never saw holding (a cut repeated for a watcher who arrived late). One limitation, recorded in
 * ADR-0073: a watcher who arrives mid-tow hears the latch once, when the keep-alive first reaches it.
 *
 * <p><b>Over the cap, the dimmest beams go.</b> At most {@link TractorBeamStyle#MAX_BEAMS_DRAWN} are
 * drawn across every ship, and a ship's packet is trusted for at most
 * {@link TractorWire#MAX_BEAMS_PER_SHIP}.
 *
 * <p>Single-threaded by contract: the client thread owns an instance.
 */
public final class TractorBeamEffects {

    /** How many source ships may hold state at once; beyond it the least recently heard is dropped. */
    static final int MAX_TRACKED_SHIPS = 32;

    private final Map<Long, ShipState> ships = new LinkedHashMap<>();

    /** A transition a sound may follow. */
    public enum Cue {
        /** A beam this client was not drawing now holds. */
        ENGAGED,
        /** A beam this client was drawing broke on a fault. */
        BROKE
    }

    /**
     * One transition, and the beam it concerns.
     *
     * @param cue what happened
     * @param sourceId the ship the beam leaves
     * @param beam the beam
     */
    public record Heard(Cue cue, long sourceId, TractorBeamSample beam) {
        public Heard {
            Objects.requireNonNull(cue, "cue");
            Objects.requireNonNull(beam, "beam");
        }
    }

    /**
     * One beam to draw this frame.
     *
     * @param sourceId the ship the beam leaves
     * @param sample the authoritative beam
     * @param intensity how much of it is left, in {@code (0, 1]}
     * @param ending whether it is fading out rather than holding
     */
    public record Beam(long sourceId, TractorBeamSample sample, double intensity, boolean ending) {
        public Beam {
            Objects.requireNonNull(sample, "sample");
            if (!Double.isFinite(intensity) || intensity <= 0.0 || intensity > 1.0) {
                throw new IllegalArgumentException("a drawable beam's intensity must be in (0, 1], got " + intensity);
            }
        }
    }

    /**
     * Records one ship's authoritative beam set.
     *
     * @param sourceId the ship the beams leave
     * @param beams the set; held beams replace what the ship held, ended ones start fading
     * @param nowTick the current client tick
     * @return what this client just saw happen, for the cues
     */
    public List<Heard> accept(long sourceId, List<TractorBeamSample> beams, long nowTick) {
        Objects.requireNonNull(beams, "beams");
        List<TractorBeamSample> trusted = beams.size() > TractorWire.MAX_BEAMS_PER_SHIP
                ? beams.subList(0, TractorWire.MAX_BEAMS_PER_SHIP)
                : beams;
        ShipState previous = ships.remove(sourceId);
        List<TractorBeamSample> held = new ArrayList<>();
        List<Fading> fading = new ArrayList<>();
        List<Heard> heard = new ArrayList<>();
        for (TractorBeamSample beam : trusted) {
            Objects.requireNonNull(beam, "beam");
            boolean wasHeld = previous != null && previous.holds(beam);
            if (beam.phase() == TractorBeamPhase.HELD) {
                held.add(beam);
                if (!wasHeld) {
                    heard.add(new Heard(Cue.ENGAGED, sourceId, beam));
                }
            } else if (wasHeld) {
                fading.add(new Fading(beam, nowTick));
                if (beam.phase() == TractorBeamPhase.BROKEN) {
                    heard.add(new Heard(Cue.BROKE, sourceId, beam));
                }
            }
        }
        if (previous != null) {
            for (Fading still : previous.fading()) {
                boolean fadingStill = nowTick - still.since() < TractorBeamCadence.CLIENT_FADE_TICKS;
                if (fadingStill && !covers(held, fading, still.beam())) {
                    fading.add(still);
                }
            }
            for (TractorBeamSample wasHeld : previous.held()) {
                if (!covers(held, fading, wasHeld)) {
                    // Gone from the set without an end this client heard: it fades, silently.
                    fading.add(new Fading(wasHeld, nowTick));
                }
            }
        }
        ships.put(sourceId, new ShipState(List.copyOf(held), List.copyOf(fading), nowTick));
        while (ships.size() > MAX_TRACKED_SHIPS) {
            ships.remove(ships.keySet().iterator().next());
        }
        return List.copyOf(heard);
    }

    /**
     * Every beam a renderer should draw this frame, inside the cap.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed
     * @return the beams, brightest first when the cap bites, otherwise least-recently-heard ship first
     */
    public List<Beam> beams(long nowTick, double partialTick) {
        List<Beam> beams = new ArrayList<>(live(nowTick, partialTick));
        if (beams.size() <= TractorBeamStyle.MAX_BEAMS_DRAWN) {
            return List.copyOf(beams);
        }
        beams.sort(Comparator.comparingDouble(Beam::intensity).reversed());
        return List.copyOf(beams.subList(0, TractorBeamStyle.MAX_BEAMS_DRAWN));
    }

    /**
     * Every beam the server names now, with its fade, and no drawing cap: what is heard and what a console shows
     * holding is every beam, not only the ones drawn ({@link #beams} keeps the brightest
     * {@link TractorBeamStyle#MAX_BEAMS_DRAWN}).
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed
     * @return the beams, least-recently-heard ship first
     */
    public List<Beam> live(long nowTick, double partialTick) {
        ships.entrySet().removeIf(entry -> entry.getValue().finished(nowTick));
        List<Beam> beams = new ArrayList<>();
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            ShipState state = entry.getValue();
            double stale = state.staleFade(nowTick, partialTick);
            if (stale > 0.0) {
                for (TractorBeamSample sample : state.held()) {
                    beams.add(new Beam(entry.getKey(), sample, stale, stale < 1.0));
                }
            }
            for (Fading fading : state.fading()) {
                double fade = TractorBeamCadence.fade(nowTick - fading.since(), partialTick);
                if (fade > 0.0) {
                    beams.add(new Beam(entry.getKey(), fading.beam(), fade, true));
                }
            }
        }
        return List.copyOf(beams);
    }

    /** Drops every ship, for a disconnect or on joining a world. */
    public void clear() {
        ships.clear();
    }

    private static boolean covers(List<TractorBeamSample> held, List<Fading> fading, TractorBeamSample beam) {
        for (TractorBeamSample sample : held) {
            if (sample.sameBeam(beam)) {
                return true;
            }
        }
        for (Fading already : fading) {
            if (already.beam().sameBeam(beam)) {
                return true;
            }
        }
        return false;
    }

    /** A beam on its way out, since a client tick. */
    private record Fading(TractorBeamSample beam, long since) {
    }

    /** One ship's held beams, its fading ones, and when it was last heard from. */
    private record ShipState(List<TractorBeamSample> held, List<Fading> fading, long heardTick) {

        boolean holds(TractorBeamSample beam) {
            for (TractorBeamSample sample : held) {
                if (sample.sameBeam(beam)) {
                    return true;
                }
            }
            return false;
        }

        double staleFade(long nowTick, double partialTick) {
            long staleSince = heardTick + TractorBeamCadence.CLIENT_STALE_TICKS;
            return nowTick < staleSince ? 1.0 : TractorBeamCadence.fade(nowTick - staleSince, partialTick);
        }

        boolean finished(long nowTick) {
            long silentFor = nowTick - heardTick;
            boolean heldGone = held.isEmpty()
                    || silentFor >= TractorBeamCadence.CLIENT_STALE_TICKS + TractorBeamCadence.CLIENT_FADE_TICKS;
            if (!heldGone) {
                return false;
            }
            for (Fading fading : fading) {
                if (nowTick - fading.since() < TractorBeamCadence.CLIENT_FADE_TICKS) {
                    return false;
                }
            }
            return true;
        }
    }
}

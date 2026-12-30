package dev.voidcraft.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The client's bounded, per-ship set of exhaust plumes, and the only thing that decides how long
 * one is still heard after the server stops saying it burns.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Valkyrien Skies type — so
 * the whole cap, decay, and degradation policy is unit-testable with no game running. It holds
 * ship-local geometry exactly as it arrived; the conversion to world space happens once, later, at
 * the renderer's coordinate boundary.
 *
 * <p><b>The client never decides that a ship is burning.</b> Nothing here reads velocity, a key
 * press, or a physics result: a plume exists because an authoritative
 * {@link ActuatorPlumeSample} said an actuator was applying thrust, and it stops existing when the
 * authoritative set stops carrying it. That is why the only inputs below are a ship id, a set, and
 * a tick.
 *
 * <p><b>Two views of it.</b> {@link #freshExhaust} is what the server says burns now, and is all
 * that is drawn: the frame after a cut arrives the engine is dark. {@link #exhaust} also holds a
 * plume that left the authoritative set for {@link ThrusterPlumeCadence#CLIENT_DECAY_TICKS}, so
 * that the engine sound fades rather than clicks off; nothing else reads it. A whole ship that has
 * not been heard from within {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS} drops out of the
 * fresh view and fades out of the other, which is what stops a ship that unloaded, left the
 * interest radius, or was never told to stop from burning forever on one client.
 *
 * <p><b>Over the caps, the dimmest plumes go — never a whole ship.</b> Both caps are enforced
 * where the frame is assembled rather than where a packet lands, and they take the dimmest plumes
 * first: {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP} over one hull's live and fading plumes
 * together, then {@link ThrusterPlumeStyle#MAX_PLUMES_TOTAL} across every hull. The first draft
 * evicted whole ships on arrival instead, and a review measured what that looks like with five
 * burning hulls in view: each hull's entire exhaust blinking out for up to a heartbeat at a time,
 * in rotation. A capped frame should lose the plumes nobody can see, not the hull somebody is
 * looking at.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class ThrusterPlumeEffects {

    /**
     * How many ships may hold state at once.
     *
     * <p>Memory, not frame budget — the frame budget is {@link ThrusterPlumeStyle#MAX_PLUMES_TOTAL}
     * and is applied when the frame is assembled. A ship contributes at least one plume, so this
     * is the point past which extra ships cannot reach a frame anyway, and the least recently
     * updated one is dropped. That eviction is invisible: at the total cap its plumes were already
     * the ones being trimmed.
     */
    private static final int MAX_TRACKED_SHIPS = ThrusterPlumeStyle.MAX_PLUMES_TOTAL;

    private final int maxPerShip;
    private final int maxTotal;
    private final Map<Long, ShipState> ships = new LinkedHashMap<>();

    /** A store with the shipped caps. */
    public ThrusterPlumeEffects() {
        this(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, ThrusterPlumeStyle.MAX_PLUMES_TOTAL);
    }

    /**
     * @param maxPerShip the most plumes one ship may draw, live and fading together, positive
     * @param maxTotal the most plumes every ship may draw together, at least {@code maxPerShip}
     */
    public ThrusterPlumeEffects(int maxPerShip, int maxTotal) {
        if (maxPerShip <= 0) {
            throw new IllegalArgumentException("maxPerShip must be positive, got " + maxPerShip);
        }
        if (maxTotal < maxPerShip) {
            throw new IllegalArgumentException(
                    "maxTotal must be at least maxPerShip, got " + maxTotal + " against "
                            + maxPerShip);
        }
        this.maxPerShip = maxPerShip;
        this.maxTotal = maxTotal;
    }

    /**
     * Records one ship's authoritative plume set, replacing whatever it held before.
     *
     * @param shipId the renderer's identity for the ship
     * @param plumes the authoritative set; an empty one cuts every plume this ship was drawing
     * @param nowTick the current client tick
     */
    public void accept(long shipId, List<ActuatorPlumeSample> plumes, long nowTick) {
        accept(shipId, dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.ZERO, plumes, nowTick);
    }

    /** Holds the producer's explicit origin with the samples, including while they decay. */
    public boolean accept(long shipId, ModelPoint modelAnchor, List<ActuatorPlumeSample> plumes, long nowTick) {
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        if (!dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.validAnchor(modelAnchor)) {
            throw new IllegalArgumentException("plume model anchor exceeds the shipyard coordinate bound");
        }
        Objects.requireNonNull(plumes, "plumes");
        List<ActuatorPlumeSample> accepted = brightest(visible(plumes), maxPerShip);
        ShipState previous = ships.remove(shipId);
        boolean originChanged = previous != null && !previous.modelAnchor().equals(modelAnchor);
        if (originChanged) {
            previous = null;
        }
        List<Fading> fading = new ArrayList<>();
        if (previous != null) {
            for (Fading stillFading : previous.fading()) {
                if (!contains(accepted, stillFading.sample())) {
                    fading.add(stillFading);
                }
            }
            for (ActuatorPlumeSample wasLive : previous.live()) {
                if (!contains(accepted, wasLive)) {
                    fading.add(new Fading(wasLive, nowTick));
                }
            }
        }
        // Re-inserted last, so the map's iteration order is least-recently-updated first.
        ships.put(shipId, new ShipState(modelAnchor, accepted, List.copyOf(fading), nowTick));
        while (ships.size() > MAX_TRACKED_SHIPS) {
            ships.remove(ships.keySet().iterator().next());
        }
        return originChanged;
    }

    /**
     * Every plume still heard this frame, per ship, inside both caps: the fresh set and the plumes
     * fading after a cut. The engine sound reads it; the picture draws {@link #freshExhaust}.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return the live exhaust, ships in least-recently-updated order; a ship with nothing left to
     *     draw does not appear at all
     */
    public List<ShipExhaust> exhaust(long nowTick, double partialTick) {
        prune(nowTick);
        List<ShipExhaust> exhaust = new ArrayList<>();
        int drawn = 0;
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            List<Plume> plumes = drawableOf(entry.getValue(), nowTick, partialTick);
            if (plumes.isEmpty()) {
                continue;
            }
            exhaust.add(new ShipExhaust(entry.getKey(), entry.getValue().modelAnchor(), plumes));
            drawn += plumes.size();
        }
        return drawn <= maxTotal ? List.copyOf(exhaust) : trimToTotal(exhaust, drawn);
    }

    /**
     * Fresh authoritative entries only: what is drawn. Fading and stale plumes are neither drawn nor
     * able to seed a new wake point.
     */
    public List<ShipExhaust> freshExhaust(long nowTick) {
        prune(nowTick);
        List<ShipExhaust> fresh = new ArrayList<>();
        int count = 0;
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            ShipState state = entry.getValue();
            if (nowTick - state.updateTick() >= ThrusterPlumeCadence.CLIENT_STALE_TICKS) {
                continue;
            }
            List<Plume> plumes = new ArrayList<>();
            for (ActuatorPlumeSample sample : state.live()) {
                plumes.add(new Plume(sample, sample.magnitude()));
            }
            if (!plumes.isEmpty()) {
                fresh.add(new ShipExhaust(entry.getKey(), state.modelAnchor(), plumes));
                count += plumes.size();
            }
        }
        return count <= maxTotal ? List.copyOf(fresh) : trimToTotal(fresh, count);
    }

    /**
     * How many plumes are drawable right now, across every ship.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return the drawable count, never above the configured total cap
     */
    public int activePlumeCount(long nowTick, double partialTick) {
        int count = 0;
        for (ShipExhaust ship : exhaust(nowTick, partialTick)) {
            count += ship.plumes().size();
        }
        return count;
    }

    /** Drops every ship, for a disconnect or on joining a world. */
    public void clear() {
        ships.clear();
    }

    /** One ship's drawable plumes this frame, brightest first and inside the per-ship cap. */
    private List<Plume> drawableOf(ShipState state, long nowTick, double partialTick) {
        List<Plume> plumes = new ArrayList<>();
        double staleFade = state.staleFade(nowTick, partialTick);
        if (staleFade > 0.0) {
            for (ActuatorPlumeSample sample : state.live()) {
                plumes.add(new Plume(sample, sample.magnitude() * staleFade));
            }
        }
        for (Fading fadingPlume : state.fading()) {
            double fade = ThrusterPlumeCadence.cutoffFade(
                    nowTick - fadingPlume.fadeStartTick(), partialTick);
            if (fade > 0.0) {
                plumes.add(new Plume(
                        fadingPlume.sample(), fadingPlume.sample().magnitude() * fade));
            }
        }
        if (plumes.size() > maxPerShip) {
            plumes.sort(Comparator.comparingDouble(Plume::intensity).reversed());
            plumes = new ArrayList<>(plumes.subList(0, maxPerShip));
        }
        return List.copyOf(plumes);
    }

    /**
     * Drops the dimmest plumes across every ship until the frame fits the total cap.
     *
     * <p>A ship whose every plume is trimmed away disappears from the frame, which is the one case
     * where a hull can still go dark — but it takes the dimmest plumes of every hull first, so the
     * hull that loses its last plume is the one that was contributing least to the picture.
     */
    private List<ShipExhaust> trimToTotal(List<ShipExhaust> exhaust, int drawn) {
        List<Plume> all = new ArrayList<>(drawn);
        for (ShipExhaust ship : exhaust) {
            all.addAll(ship.plumes());
        }
        all.sort(Comparator.comparingDouble(Plume::intensity).reversed());
        double dimmestKept = all.get(maxTotal - 1).intensity();
        int budget = maxTotal;
        List<ShipExhaust> trimmed = new ArrayList<>(exhaust.size());
        for (ShipExhaust ship : exhaust) {
            List<Plume> kept = new ArrayList<>(ship.plumes().size());
            for (Plume plume : ship.plumes()) {
                if (plume.intensity() >= dimmestKept && budget > 0) {
                    kept.add(plume);
                    budget--;
                }
            }
            if (!kept.isEmpty()) {
                trimmed.add(new ShipExhaust(ship.shipId(), ship.modelAnchor(), kept));
            }
        }
        return List.copyOf(trimmed);
    }

    private void prune(long nowTick) {
        ships.entrySet().removeIf(entry -> entry.getValue().finished(nowTick));
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            entry.setValue(entry.getValue().withoutExpiredFading(nowTick));
        }
    }

    private static List<ActuatorPlumeSample> visible(List<ActuatorPlumeSample> plumes) {
        List<ActuatorPlumeSample> visible = new ArrayList<>(plumes.size());
        for (ActuatorPlumeSample sample : plumes) {
            Objects.requireNonNull(sample, "sample");
            if (sample.visible()) {
                visible.add(sample);
            }
        }
        return visible;
    }

    /**
     * The brightest {@code limit} samples, in the order they arrived.
     *
     * <p>Enforced here rather than trusted from the wire: the server applies the same per-ship cap,
     * and a client that took a longer list on faith would let a malformed packet set its own frame
     * budget.
     */
    private static List<ActuatorPlumeSample> brightest(
            List<ActuatorPlumeSample> samples, int limit) {
        if (samples.size() <= limit) {
            return List.copyOf(samples);
        }
        List<ActuatorPlumeSample> byMagnitude = new ArrayList<>(samples);
        byMagnitude.sort(Comparator
                .comparingDouble(ActuatorPlumeSample::magnitude)
                .reversed());
        List<ActuatorPlumeSample> kept = new ArrayList<>(byMagnitude.subList(0, limit));
        List<ActuatorPlumeSample> ordered = new ArrayList<>(limit);
        for (ActuatorPlumeSample sample : samples) {
            if (kept.remove(sample)) {
                ordered.add(sample);
            }
        }
        return List.copyOf(ordered);
    }

    private static boolean contains(
            List<ActuatorPlumeSample> plumes, ActuatorPlumeSample candidate) {
        for (ActuatorPlumeSample sample : plumes) {
            if (sample.position().equals(candidate.position())
                    && sample.actuatorClass() == candidate.actuatorClass()) {
                return true;
            }
        }
        return false;
    }

    /** One ship's drawable exhaust for one frame. */
    public record ShipExhaust(long shipId, ModelPoint modelAnchor, List<Plume> plumes) {

        public ShipExhaust(long shipId, List<Plume> plumes) {
            this(shipId, dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.ZERO, plumes);
        }

        public ShipExhaust {
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(plumes, "plumes");
            plumes = List.copyOf(plumes);
        }
    }

    /**
     * One drawable plume: the authoritative sample, and how brightly it burns this frame.
     *
     * @param sample the authoritative per-actuator state
     * @param intensity the sample's magnitude scaled by whatever fade it is under, in
     *     {@code (0, 1]}; a plume at zero is not returned at all
     */
    public record Plume(ActuatorPlumeSample sample, double intensity) {

        public Plume {
            Objects.requireNonNull(sample, "sample");
            if (!Double.isFinite(intensity) || intensity <= 0.0 || intensity > 1.0) {
                throw new IllegalArgumentException(
                        "a drawable plume's intensity must be in (0, 1], got " + intensity);
            }
        }
    }

    /** A plume that has left the authoritative set and is on its way out. */
    private record Fading(ActuatorPlumeSample sample, long fadeStartTick) {
    }

    /** One ship's live set, its fading set, and when the ship was last heard from. */
    private record ShipState(
            ModelPoint modelAnchor, List<ActuatorPlumeSample> live, List<Fading> fading, long updateTick) {

        /**
         * How brightly the live set still burns.
         *
         * <p>One while the ship is fresh; then the same bounded cutoff fade a single plume gets,
         * starting at the moment the ship went stale; then nothing.
         */
        double staleFade(long nowTick, double partialTick) {
            long staleSince = updateTick + ThrusterPlumeCadence.CLIENT_STALE_TICKS;
            if (nowTick < staleSince) {
                return 1.0;
            }
            return ThrusterPlumeCadence.cutoffFade(nowTick - staleSince, partialTick);
        }

        boolean finished(long nowTick) {
            boolean liveGone = live.isEmpty() || nowTick - updateTick
                    >= ThrusterPlumeCadence.CLIENT_STALE_TICKS
                    + ThrusterPlumeCadence.CLIENT_DECAY_TICKS;
            if (!liveGone) {
                return false;
            }
            for (Fading fadingPlume : fading) {
                if (nowTick - fadingPlume.fadeStartTick()
                        < ThrusterPlumeCadence.CLIENT_DECAY_TICKS) {
                    return false;
                }
            }
            return true;
        }

        ShipState withoutExpiredFading(long nowTick) {
            List<Fading> kept = new ArrayList<>(fading.size());
            for (Fading fadingPlume : fading) {
                if (nowTick - fadingPlume.fadeStartTick()
                        < ThrusterPlumeCadence.CLIENT_DECAY_TICKS) {
                    kept.add(fadingPlume);
                }
            }
            return kept.size() == fading.size()
                    ? this : new ShipState(modelAnchor, live, List.copyOf(kept), updateTick);
        }
    }
}

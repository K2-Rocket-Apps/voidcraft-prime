package dev.voidcraft.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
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
 * one keeps burning after the server stops saying so.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Valkyrien Skies type — so
 * the whole cap, decay, and eviction policy is unit-testable with no game running. It holds
 * ship-local geometry exactly as it arrived; the conversion to world space happens once, later, at
 * the renderer's coordinate boundary.
 *
 * <p><b>The client never decides that a ship is burning.</b> Nothing here reads velocity, a key
 * press, or a physics result: a plume exists because an authoritative
 * {@link ActuatorPlumeSample} said an actuator was applying thrust, and it stops existing when the
 * authoritative set stops carrying it. That is why the only inputs below are a ship id, a set, and
 * a tick.
 *
 * <p><b>Two clocks, and both of them end at nothing drawn.</b> A plume that leaves the
 * authoritative set fades over {@link ThrusterPlumeCadence#CLIENT_DECAY_TICKS} and is then
 * dropped — the issue's clean cutoff. A whole ship that has not been heard from within
 * {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS} fades the same way and is dropped as well, which
 * is what stops a ship that unloaded, left the interest radius, or lost its last packet from
 * burning forever on one client.
 *
 * <p><b>What bounds the work.</b> {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP} bounds one hull
 * and {@link ThrusterPlumeStyle#MAX_PLUMES_TOTAL} bounds every hull together; over the total, the
 * least recently updated ship is evicted, because the stalest burn is the one whose picture is
 * least current. Both caps are enforced here rather than trusted from the wire: the server applies
 * the same per-ship cap, and a client that took a longer list on faith would let a malformed
 * packet set its own frame budget.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class ThrusterPlumeEffects {

    private final int maxPerShip;
    private final int maxTotal;
    private final Map<Long, ShipState> ships = new LinkedHashMap<>();

    /** A store with the shipped caps. */
    public ThrusterPlumeEffects() {
        this(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, ThrusterPlumeStyle.MAX_PLUMES_TOTAL);
    }

    /**
     * @param maxPerShip the most plumes one ship may hold, positive
     * @param maxTotal the most plumes every ship may hold together, at least {@code maxPerShip}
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
        Objects.requireNonNull(plumes, "plumes");
        List<ActuatorPlumeSample> accepted = cap(plumes);
        ShipState previous = ships.remove(shipId);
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
        // Re-inserted last, so the map's iteration order is least-recently-updated first and the
        // eviction below never has to sort.
        ships.put(shipId, new ShipState(accepted, capFading(fading), nowTick));
        evictOverTotal(nowTick);
    }

    /**
     * Every plume a renderer should draw this frame, per ship.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return the live exhaust, ships in least-recently-updated order; a ship with nothing left to
     *     draw does not appear at all
     */
    public List<ShipExhaust> exhaust(long nowTick, double partialTick) {
        prune(nowTick);
        List<ShipExhaust> exhaust = new ArrayList<>();
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            ShipState state = entry.getValue();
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
            if (!plumes.isEmpty()) {
                exhaust.add(new ShipExhaust(entry.getKey(), List.copyOf(plumes)));
            }
        }
        return List.copyOf(exhaust);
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

    /**
     * Drops one ship, for an unload.
     *
     * @param shipId the ship to forget
     */
    public void forget(long shipId) {
        ships.remove(shipId);
    }

    /** Drops every ship, for a disconnect or a dimension change. */
    public void clear() {
        ships.clear();
    }

    private void prune(long nowTick) {
        ships.entrySet().removeIf(entry -> entry.getValue().finished(nowTick));
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            entry.setValue(entry.getValue().withoutExpiredFading(nowTick));
        }
    }

    private void evictOverTotal(long nowTick) {
        while (total() > maxTotal) {
            Long stalest = null;
            long stalestTick = Long.MAX_VALUE;
            for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
                if (entry.getValue().updateTick() < stalestTick) {
                    stalestTick = entry.getValue().updateTick();
                    stalest = entry.getKey();
                }
            }
            if (stalest == null) {
                return;
            }
            ships.remove(stalest);
        }
    }

    private int total() {
        int count = 0;
        for (ShipState state : ships.values()) {
            count += state.live().size() + state.fading().size();
        }
        return count;
    }

    private List<ActuatorPlumeSample> cap(List<ActuatorPlumeSample> plumes) {
        List<ActuatorPlumeSample> visible = new ArrayList<>();
        for (ActuatorPlumeSample sample : plumes) {
            Objects.requireNonNull(sample, "sample");
            if (sample.visible()) {
                visible.add(sample);
            }
        }
        if (visible.size() <= maxPerShip) {
            return List.copyOf(visible);
        }
        List<ActuatorPlumeSample> brightest = new ArrayList<>(visible);
        brightest.sort(Comparator
                .comparingDouble(ActuatorPlumeSample::magnitude)
                .reversed());
        List<ActuatorPlumeSample> kept = new ArrayList<>(brightest.subList(0, maxPerShip));
        // Back into the order it arrived in, so a renderer's output does not reshuffle whenever
        // two actuators trade places in brightness.
        List<ActuatorPlumeSample> ordered = new ArrayList<>(maxPerShip);
        for (ActuatorPlumeSample sample : visible) {
            if (kept.remove(sample)) {
                ordered.add(sample);
            }
        }
        return List.copyOf(ordered);
    }

    private List<Fading> capFading(List<Fading> fading) {
        if (fading.size() <= maxPerShip) {
            return List.copyOf(fading);
        }
        return List.copyOf(fading.subList(fading.size() - maxPerShip, fading.size()));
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
    public record ShipExhaust(long shipId, List<Plume> plumes) {

        public ShipExhaust {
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
            List<ActuatorPlumeSample> live, List<Fading> fading, long updateTick) {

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
                    ? this : new ShipState(live, List.copyOf(kept), updateTick);
        }
    }
}

package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Every decoy every observer currently believes, bounded on every axis a player could push on.
 *
 * <p>Four bounds, and each one exists because the unbounded version is something a player drives by
 * pressing a button. {@link SpoofTuning#maxPerEmitter()} stops one launcher filling a plot;
 * {@link SpoofTuning#maxPerObserver()} stops a squadron of launchers doing it between them;
 * {@link SpoofTuning#lifetimeTicks()} stops a projection outliving the engagement that made it; and
 * {@link #retire(ObserverId)} stops a per-observer store outliving its observer, which is the leak
 * a player grows simply by sitting down and standing up.
 *
 * <p>The per-emitter cap refuses and the per-observer cap evicts, and the difference is
 * deliberate. A launcher that is already sustaining its allowance has spent its budget, and letting
 * it evict its own older projections would make the cap meaningless — it would simply cycle. An
 * observer's total, by contrast, is a display limit rather than an emitter's allowance, so the
 * newest believable contact wins and the oldest one falls off the bottom.
 *
 * <p><b>Counter-detection is a policy, not a flag.</b> An observer whose own suite reads this
 * emitter's returns at or above {@link SpoofTuning#discriminationThresholdPermille()} stops
 * accepting new projections from it, and the ones they already hold simply expire. Nothing here
 * ever records that a contact was a decoy, and nothing here ever tells anyone they were fooled,
 * because that is the answer the whole subsystem exists to withhold. A good sensor operator stops
 * being fooled; they are never told they were.
 *
 * <p>{@code retire} is shaped to be usable directly as a
 * {@code dev.voidcraft.domain.sensor.ObserverRetiredHook} — {@code store::retire} binds to it, the
 * count being discarded — so the composition root wires the retirement hook without this class
 * having to name the sensor package's interface.
 */
public final class SpoofProjectionStore {

    private final SpoofTuning tuning;
    private final Map<ObserverId, List<SpoofProjection>> held = new LinkedHashMap<>();
    private long nextDecoySequence;

    /**
     * @param tuning the configured bounds every projection lives inside
     */
    public SpoofProjectionStore(SpoofTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /** What happened to a projection offered to this store. */
    public enum Admission {

        /** Believed. It may have cost the observer their oldest projection to make room. */
        ACCEPTED,

        /** The observer's own suite is good enough to see through this emitter. */
        DISCRIMINATED,

        /** This emitter is already sustaining everything it is allowed to sustain here. */
        EMITTER_SATURATED
    }

    /** @return the bounds this store enforces */
    public SpoofTuning tuning() {
        return tuning;
    }

    /**
     * Offers one projection to one observer.
     *
     * @param projection the decoy, carrying the observer that would believe it
     * @param observerSuiteQualityPermille how well the observer's own suite reads this emitter's
     *     returns, 0 to 1000; at or above the tuned discrimination threshold nothing is accepted
     * @return what happened
     */
    public Admission accept(SpoofProjection projection, int observerSuiteQualityPermille) {
        Objects.requireNonNull(projection, "projection");
        Admission admissible = admissionFor(
                projection.observer(), projection.emittingShip(), observerSuiteQualityPermille);
        if (admissible != Admission.ACCEPTED) {
            return admissible;
        }
        List<SpoofProjection> observed =
                held.computeIfAbsent(projection.observer(), key -> new ArrayList<>());
        while (observed.size() >= tuning.maxPerObserver()) {
            observed.remove(0);
        }
        observed.add(projection);
        return Admission.ACCEPTED;
    }

    /**
     * Whether a projection from this emitter would be accepted by this observer, without building
     * or storing one.
     *
     * <p>A caller that asks this first spends nothing on a projection nobody will believe, and that
     * matters because a decoy the observer never believes must cost them nothing they can observe.
     * The observable resource is the contact token: the ledger mints one when a projection is
     * merged into the observer's ordinary contact stream, it is on the wire for every contact they
     * hold, and it comes from a monotonic per-observer counter. Only an accepted projection is ever
     * merged, so a refused decoy skips no number and the victim cannot count the decoys fired at
     * them by sampling their own counter — which would be an attacker-timed source count delivered
     * to the one person this whole subsystem exists to keep in the dark. Asking first also spends
     * no decoy key, though that counter is server-side and nobody can see it. {@code accept}
     * re-checks everything this answers, so asking first is an optimisation of disclosure, not a
     * gate that can be skipped.
     *
     * @param observer the seat that would believe it
     * @param emittingShip the hull that would launch it
     * @param observerSuiteQualityPermille how well the observer reads this emitter's returns
     * @return what {@code accept} would answer for such a projection
     */
    public Admission admissionFor(
            ObserverId observer, ShipKey emittingShip, int observerSuiteQualityPermille) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(emittingShip, "emittingShip");
        if (observerSuiteQualityPermille < 0 || observerSuiteQualityPermille > 1000) {
            throw new IllegalArgumentException(
                    "suite quality must be 0..1000 permille, got " + observerSuiteQualityPermille);
        }
        if (observerSuiteQualityPermille >= tuning.discriminationThresholdPermille()) {
            return Admission.DISCRIMINATED;
        }
        List<SpoofProjection> observed = held.get(observer);
        if (observed != null && countFrom(observed, emittingShip) >= tuning.maxPerEmitter()) {
            return Admission.EMITTER_SATURATED;
        }
        return Admission.ACCEPTED;
    }

    /**
     * Everything one observer currently believes, oldest first.
     *
     * @param observer the seat
     * @return the projections, never null
     */
    /**
     * A decoy key nothing else will use.
     *
     * <p>One counter in launch order rather than a key derived from the observer, the emitter or
     * the tick. A derived key is a key somebody could predict, and a decoy whose identity can be
     * recomputed is a decoy that can be recognised. Launch order is already deterministic, so a
     * replay hands out the same keys.
     *
     * @return the next reserved key
     */
    public ShipKey mintPhantom() {
        ShipKey phantom = DecoyIdentity.ofSequence(nextDecoySequence);
        nextDecoySequence = Math.addExact(nextDecoySequence, 1L);
        return phantom;
    }

    public List<SpoofProjection> of(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return List.copyOf(held.getOrDefault(observer, List.of()));
    }

    /**
     * How many projections one observer holds.
     *
     * @param observer the seat
     * @return the count
     */
    public int countOf(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return held.getOrDefault(observer, List.of()).size();
    }

    /**
     * How many of one observer's projections came from one emitter.
     *
     * @param observer the seat
     * @param emittingShip the hull that launched them
     * @return the count
     */
    public int countFrom(ObserverId observer, ShipKey emittingShip) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(emittingShip, "emittingShip");
        return countFrom(held.getOrDefault(observer, List.of()), emittingShip);
    }

    /**
     * Drops every projection whose lifetime has run out.
     *
     * @param now the current tick
     * @return how many were dropped
     */
    public int expire(TickStamp now) {
        Objects.requireNonNull(now, "now");
        int dropped = 0;
        for (Map.Entry<ObserverId, List<SpoofProjection>> entry : held.entrySet()) {
            List<SpoofProjection> observed = entry.getValue();
            int before = observed.size();
            observed.removeIf(projection -> !projection.activeAt(now));
            dropped += before - observed.size();
        }
        held.values().removeIf(List::isEmpty);
        return dropped;
    }

    /**
     * Forgets everything one observer believed, for a seat that no longer exists.
     *
     * @param observer the retired seat
     * @return how many projections were dropped
     */
    /**
     * Drops every projection an emitting hull put out, wherever it landed.
     *
     * <p>A jammer that has been shot off stops deceiving people immediately. Without this a
     * destroyed hull's decoys kept being re-merged for the rest of their lifetime, and because a
     * merge refreshes a contact rather than letting it age, the victim's console carried a live,
     * freshly-observed, plotted track put there by a ship that no longer exists.
     *
     * @param emittingShip the hull that is gone
     * @return how many projections were dropped
     */
    public int forgetEmitter(ShipKey emittingShip) {
        Objects.requireNonNull(emittingShip, "emittingShip");
        int dropped = 0;
        for (List<SpoofProjection> observed : held.values()) {
            int before = observed.size();
            observed.removeIf(projection -> projection.emittingShip().equals(emittingShip));
            dropped += before - observed.size();
        }
        held.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        return dropped;
    }

    public int retire(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        List<SpoofProjection> observed = held.remove(observer);
        return observed == null ? 0 : observed.size();
    }

    /** @return how many projections are held, across every observer */
    public int size() {
        int size = 0;
        for (List<SpoofProjection> observed : held.values()) {
            size += observed.size();
        }
        return size;
    }

    private static int countFrom(List<SpoofProjection> observed, ShipKey emittingShip) {
        int count = 0;
        for (SpoofProjection projection : observed) {
            if (projection.emittingShip().equals(emittingShip)) {
                count++;
            }
        }
        return count;
    }
}

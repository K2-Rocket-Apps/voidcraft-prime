package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170 D1: decides whether one request may start, from facts the runtime gathered from committed
 * state. Pure and ordered: availability, body, ship lifecycle and epoch, duplicate in hand, condition and policy,
 * route stage, crew, cross-transfer compatibility, then backpressure. The first failing check names the refusal.
 */
public final class PlanetTransitionValidator {

    private PlanetTransitionValidator() { }

    /** Where the ship is relative to the requested body. */
    public sealed interface Location {
        /** In the body's space dimension: Chebyshev height above its face at this tick. */
        record InSpace(double height) implements Location { }
        /** On the body's surface world: chart height and the region the runtime holds for her. */
        record OnSurface(double height, PlanetRegion region) implements Location {
            public OnSurface { Objects.requireNonNull(region, "region"); }
        }
        /** Anywhere else, or outside every chart of the surface world. */
        record Elsewhere(String where) implements Location {
            public Elsewhere { Objects.requireNonNull(where, "where"); }
        }
    }

    /** The players and the other entities standing aboard, counted before any request is admitted. */
    public record Crew(int players, int others) {
        public Crew {
            if (players < 0 || others < 0) { throw new IllegalArgumentException("negative crew count"); }
        }
    }

    public record Facts(boolean runtimeUsable, boolean enabled, boolean bodyKnown, Optional<PlanetBinding> binding,
            boolean active, long currentEpoch, boolean inHand, boolean destroyed, Optional<String> policy,
            Location location, Crew crew, List<String> incompatible, int queued) {
        public Facts {
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(policy, "policy");
            Objects.requireNonNull(location, "location");
            Objects.requireNonNull(crew, "crew");
            incompatible = List.copyOf(incompatible);
            if (queued < 0) { throw new IllegalArgumentException("negative queue"); }
        }
    }

    public record Verdict(Refusal refusal, String detail) {
        public Verdict {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(detail, "detail");
        }
        public boolean accepted() { return refusal == Refusal.NONE; }
        static Verdict refuse(Refusal refusal, String detail) { return new Verdict(refusal, detail); }
    }

    private static final Verdict ACCEPT = new Verdict(Refusal.NONE, "");

    public static Verdict validate(PlanetTransitionRequests.Ask ask, Facts facts) {
        Objects.requireNonNull(ask, "ask");
        Objects.requireNonNull(facts, "facts");
        if (!facts.runtimeUsable()) { return Verdict.refuse(Refusal.UNAVAILABLE, "journal unusable or recovering"); }
        if (!facts.enabled()) { return Verdict.refuse(Refusal.DISABLED, ""); }
        if (ask.intent() == Intent.CANCEL) {
            return facts.inHand() ? ACCEPT : Verdict.refuse(Refusal.NOTHING_TO_CANCEL, "");
        }
        if (!facts.bodyKnown()) { return Verdict.refuse(Refusal.UNKNOWN_BODY, ask.body().toString()); }
        if (facts.binding().isEmpty()) { return Verdict.refuse(Refusal.NOT_BOUND, ask.body().toString()); }
        PlanetBinding binding = facts.binding().orElseThrow();
        if (!facts.active()) { return Verdict.refuse(Refusal.SHIP_NOT_ACTIVE, ""); }
        if (ask.ship().epoch().value() != facts.currentEpoch()) {
            return Verdict.refuse(Refusal.STALE_EPOCH, "asked for epoch " + ask.ship().epoch().value()
                    + ", ship is at " + facts.currentEpoch());
        }
        if (facts.inHand()) { return Verdict.refuse(Refusal.BUSY, ""); }
        if (facts.destroyed()) { return Verdict.refuse(Refusal.SHIP_DESTROYED, ""); }
        if (facts.policy().isPresent()) { return Verdict.refuse(Refusal.POLICY, facts.policy().orElseThrow()); }
        Verdict route = route(ask, binding, facts.location());
        if (!route.accepted()) { return route; }
        if (facts.crew().players() > PlanetTransfer.MAX_PLAYERS
                || facts.crew().players() + facts.crew().others() > PlanetTransfer.MAX_PASSENGERS) {
            return Verdict.refuse(Refusal.CREW, facts.crew().players() + " players and " + facts.crew().others()
                    + " other entities aboard; at most " + PlanetTransfer.MAX_PLAYERS + " players and "
                    + PlanetTransfer.MAX_PASSENGERS + " in all");
        }
        if (!facts.incompatible().isEmpty()) {
            return Verdict.refuse(Refusal.INCOMPATIBLE_STATE, String.join("; ", facts.incompatible()));
        }
        if (facts.queued() >= PlanetTransition.MAX_QUEUED) {
            return Verdict.refuse(Refusal.QUEUE_FULL, facts.queued() + " waiting");
        }
        return ACCEPT;
    }

    private static Verdict route(PlanetTransitionRequests.Ask ask, PlanetBinding binding, Location location) {
        if (ask.intent() == Intent.ENTER_ORBIT) {
            if (!(location instanceof Location.InSpace space)) {
                return Verdict.refuse(Refusal.WRONG_DIMENSION, describe(location));
            }
            double range = PlanetInsertion.rendezvousHeight(binding);
            if (!Double.isFinite(space.height()) || space.height() > range) {
                return Verdict.refuse(Refusal.OUT_OF_RANGE, Math.round(space.height() / 1000) + " km above the face; "
                        + "the rendezvous range is " + Math.round(range / 1000) + " km");
            }
            if (ask.target().isPresent() && !PlanetInsertion.onChart(binding, ask.target().orElseThrow())) {
                return Verdict.refuse(Refusal.TARGET_OUTSIDE_CHART, ask.target().orElseThrow().toString());
            }
            return ACCEPT;
        }
        if (!(location instanceof Location.OnSurface surface)) {
            return Verdict.refuse(Refusal.WRONG_DIMENSION, describe(location));
        }
        if (surface.region() != PlanetRegion.UPPER_ORBIT) {
            return Verdict.refuse(Refusal.WRONG_REGION, "in " + surface.region() + " at "
                    + Math.round(surface.height()) + " m; climb above "
                    + (long) PlanetApproach.lowOrbitHeight(binding) + " m");
        }
        return ACCEPT;
    }

    private static String describe(Location location) {
        if (location instanceof Location.InSpace) { return "in space"; }
        if (location instanceof Location.OnSurface) { return "on the surface world"; }
        return ((Location.Elsewhere) location).where();
    }
}

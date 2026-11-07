package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The ships a transporter console offers as destinations (ADR-0152 Amendment 24): her own, then every ship her crew's
 * sensors hold, nearest first, each with why it cannot be chosen when it cannot. A ship her sensors do not hold is
 * never offered, whatever the engine knows of it: the console sees what Tactical sees. Being offered and being
 * choosable are kept apart, so a contact out of reach, hostile without the boarding rules, or not yet surveyed for a
 * landing is still listed, with its reason. Every reason is decided from what the crew are told (a disclosed position
 * or range band), never from where the ship truly is, and a decoy is listed as a hostile contact. A destination needs
 * no transporter equipment of its own: a friendly ship without pads is landed on at one of her landing sites. Pure:
 * the platform supplies the picture and the rules.
 */
public final class TransportDestinationShips {

    /** The most ships a console lists, her own included. */
    public static final int MAX_SHIPS = 8;

    /**
     * One ship as her crew's sensors hold it.
     *
     * @param ship the ship the contact is of
     * @param state its track's state for the crew
     * @param estimate where the crew believe it is, when that is disclosed to them
     * @param bearing its bearing sector as disclosed, when its position is not
     * @param range its range band as disclosed, when its position is not
     */
    public record Sensed(ShipKey ship, ContactState state, Optional<WorldPoint> estimate,
            Optional<DisclosedValue.Bucket> bearing, Optional<DisclosedValue.Bucket> range) {

        public Sensed {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(estimate, "estimate");
            Objects.requireNonNull(bearing, "bearing");
            Objects.requireNonNull(range, "range");
        }

        /**
         * A contact whose position is disclosed.
         *
         * @param ship the ship
         * @param state its track's state
         * @param estimate where the crew believe it is
         */
        public Sensed(ShipKey ship, ContactState state, Optional<WorldPoint> estimate) {
            this(ship, state, estimate, Optional.empty(), Optional.empty());
        }
    }

    /**
     * What the console needs to know of a ship it may offer.
     */
    public interface Rules {

        /**
         * @param from the console's ship
         * @param to another ship
         * @return whether she is hostile to it
         */
        boolean hostile(ShipKey from, ShipKey to);

        /**
         * @param from the console's ship
         * @param to a hostile ship
         * @return whether the server's boarding rules let her crew board it (Amendment 9)
         */
        boolean mayBoard(ShipKey from, ShipKey to);

        /**
         * @param ship a ship
         * @return whether a landing is known on her now: a pad in service, or a landing site of her catalog
         */
        boolean hasLanding(ShipKey ship);
    }

    /**
     * One ship the console offers.
     *
     * @param ship the ship (server side only: the console is told a row, never the key)
     * @param own whether she is the console's own ship
     * @param hostile whether she is hostile to the console's ship
     * @param estimate where the crew believe she is, when disclosed
     * @param bearing her bearing sector as disclosed, when her position is not
     * @param range her range band as disclosed, when her position is not
     * @param unavailable why she cannot be chosen now, empty when she can
     */
    public record Candidate(ShipKey ship, boolean own, boolean hostile, Optional<WorldPoint> estimate,
            Optional<DisclosedValue.Bucket> bearing, Optional<DisclosedValue.Bucket> range,
            Optional<TransportFaultCode> unavailable) {

        public Candidate {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(estimate, "estimate");
            Objects.requireNonNull(bearing, "bearing");
            Objects.requireNonNull(range, "range");
            Objects.requireNonNull(unavailable, "unavailable");
        }

        /** @return whether the console may choose her */
        public boolean available() {
            return unavailable.isEmpty();
        }
    }

    private TransportDestinationShips() {
    }

    /**
     * @param own the console's ship
     * @param here where she is, for which contact is nearest; empty when her frame is not readable
     * @param picture every contact her crew's sensors hold
     * @param reachMetres the installation's effective range
     * @param rules what is known of each ship
     * @return her own ship first, then at most {@code MAX_SHIPS - 1} contacts, nearest first
     */
    public static List<Candidate> of(ShipKey own, Optional<WorldPoint> here, Collection<Sensed> picture,
            double reachMetres, Rules rules) {
        Objects.requireNonNull(own, "own");
        Objects.requireNonNull(here, "here");
        Objects.requireNonNull(picture, "picture");
        Objects.requireNonNull(rules, "rules");
        List<Candidate> out = new ArrayList<>();
        out.add(new Candidate(own, true, false, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty()));
        // One row a ship: the crew's freshest track of it.
        Map<ShipKey, Sensed> bestOf = new LinkedHashMap<>();
        for (Sensed sensed : picture) {
            if (sensed.ship().equals(own) || !sensed.state().plotted()) {
                continue;
            }
            bestOf.merge(sensed.ship(), sensed, (a, b) -> rank(b.state()) < rank(a.state()) ? b : a);
        }
        List<Sensed> sorted = new ArrayList<>(bestOf.values());
        // Nearest first by what the crew believe: a disclosed position, else the disclosed range band.
        sorted.sort(Comparator.comparingDouble((Sensed sensed) -> sensed.range()
                .map(band -> (band.index() + 0.5) / band.bucketCount()).orElse(2.0))
                .thenComparingDouble(sensed -> sensed.estimate()
                        .flatMap(at -> here.map(from -> at.distanceTo(from))).orElse(Double.MAX_VALUE))
                .thenComparingLong(sensed -> sensed.ship().value()));
        // A decoy wears a key nothing resolves (DecoyIdentity); it is listed as a hostile contact whose boarding rules
        // are those of the real hostiles she holds, so the list cannot tell it from a ship.
        boolean boardsAHostile = sorted.stream().map(Sensed::ship)
                .filter(other -> !DecoyIdentity.isDecoy(other) && rules.hostile(own, other))
                .anyMatch(other -> rules.mayBoard(own, other));
        for (Sensed sensed : sorted) {
            if (out.size() >= MAX_SHIPS) {
                break;
            }
            boolean decoy = DecoyIdentity.isDecoy(sensed.ship());
            boolean hostile = decoy || rules.hostile(own, sensed.ship());
            boolean mayBoard = decoy ? boardsAHostile : hostile && rules.mayBoard(own, sensed.ship());
            out.add(new Candidate(sensed.ship(), false, hostile, sensed.estimate(), sensed.bearing(), sensed.range(),
                    unavailable(sensed, hostile, mayBoard, believedDistance(sensed, here), reachMetres,
                            !hostile && rules.hasLanding(sensed.ship()))));
        }
        return out;
    }

    /**
     * How far the crew believe a contact is: from its disclosed position, else the near edge of its disclosed range
     * band, never from the truth (a row that said "out of range" from the true distance would tell what the sensors
     * withhold). Empty when neither is disclosed.
     */
    static OptionalDouble believedDistance(Sensed sensed, Optional<WorldPoint> here) {
        if (sensed.estimate().isPresent() && here.isPresent()) {
            return OptionalDouble.of(sensed.estimate().orElseThrow().distanceTo(here.orElseThrow()));
        }
        return sensed.range().map(band -> OptionalDouble.of(
                band.index() * TruthReduction.RANGE_SCALE_METRES / band.bucketCount())).orElse(OptionalDouble.empty());
    }

    private static Optional<TransportFaultCode> unavailable(Sensed sensed, boolean hostile, boolean mayBoard,
            OptionalDouble distance, double reachMetres, boolean hasLanding) {
        if (sensed.state() == ContactState.STALE) {
            // Plotted as a memory: no track to lock on.
            return Optional.of(TransportFaultCode.NO_TRACK);
        }
        if (hostile && !mayBoard) {
            return Optional.of(TransportFaultCode.NOT_AUTHORIZED);
        }
        if (distance.isPresent() && distance.getAsDouble() > reachMetres) {
            return Optional.of(TransportFaultCode.OUT_OF_RANGE);
        }
        if (!hostile && !hasLanding) {
            // Her landing sites are still being surveyed (Amendment 7): offered, not yet choosable.
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        return Optional.empty();
    }

    private static int rank(ContactState state) {
        return switch (state) {
            case TRACKED -> 0;
            case ACQUIRING -> 1;
            case DEGRADED -> 2;
            default -> 3;
        };
    }
}

package dev.voidcraft.model.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * A route the server planned for one ship (ADR-0169 D5, D6): an ordered list of legs from the ship's position to a
 * charted destination, under the celestial and navigation data at {@link #catalogRevision}.
 *
 * <p>This is the contract Issue #43's warp and ordinary orbit and surface operations consume. A plan names every
 * place by its stable key and every warp leg by its lane, and it records the catalog revision it was planned under,
 * so a consumer can always ask whether it is still true ({@code RoutePlanBook.check}). It never carries a world
 * coordinate: positions move, keys do not.
 *
 * @param ship the ship it is for
 * @param destination where it ends
 * @param preference what it was chosen for
 * @param catalogRevision the navigation catalog revision it was planned under
 * @param plannedTick the celestial tick its estimates were computed at
 * @param legs the legs, in order, at least one and at most {@link #MAX_LEGS}
 */
public record RoutePlan(
        ShipKey ship,
        CelestialKey destination,
        RoutePreference preference,
        long catalogRevision,
        long plannedTick,
        List<RouteLeg> legs) {

    /** The most legs a plan may have. */
    public static final int MAX_LEGS = 24;

    public RoutePlan {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(preference, "preference");
        legs = List.copyOf(Objects.requireNonNull(legs, "legs"));
        if (legs.isEmpty() || legs.size() > MAX_LEGS) {
            throw new IllegalArgumentException("a plan has 1 to " + MAX_LEGS + " legs, got " + legs.size());
        }
        if (!legs.get(legs.size() - 1).to().equals(destination)) {
            throw new IllegalArgumentException("a plan's last leg ends at its destination");
        }
        if (legs.get(0).from().isPresent()) {
            throw new IllegalArgumentException("a plan's first leg starts where the ship is");
        }
        for (int i = 1; i < legs.size(); i++) {
            if (!legs.get(i).from().equals(java.util.Optional.of(legs.get(i - 1).to()))) {
                throw new IllegalArgumentException("leg " + i + " does not start where leg " + (i - 1) + " ends");
            }
        }
    }

    /** @return the sum of the legs' estimated times, in seconds */
    public long estimatedSeconds() {
        long total = 0;
        for (RouteLeg leg : legs) {
            total = Math.addExact(total, leg.estimatedSeconds());
        }
        return total;
    }

    /** @return whether any leg needs warp */
    public boolean warpRequired() {
        return legs.stream().anyMatch(RouteLeg::warpRequired);
    }

    /** @return how many legs end somewhere the ship has charted but not surveyed */
    public int unsurveyedLegs() {
        return (int) legs.stream().filter(leg -> leg.knowledge() != ChartLevel.SURVEYED).count();
    }

    /** @return how many known features lie on the route */
    public int knownFeatures() {
        return legs.stream().mapToInt(RouteLeg::knownFeatures).sum();
    }

    /** @return how many suspected features lie on the route */
    public int suspectedFeatures() {
        return legs.stream().mapToInt(RouteLeg::suspectedFeatures).sum();
    }

    /**
     * The route's shape: which places in which order, flown how, along which lanes. Two plans with one digest are
     * the same route even when their estimates differ because the bodies moved between them, which is how a
     * confirmation proves the route the pilot reviewed is the route the server would fly.
     *
     * @param legs the legs
     * @return a 64-bit FNV-1a digest of every leg's ends, mode and lane
     */
    public static long digestOf(List<RouteLeg> legs) {
        long hash = 0xcbf29ce484222325L;
        for (RouteLeg leg : legs) {
            hash = mix(hash, leg.from().map(CelestialKey::toString).orElse("@"));
            hash = mix(hash, leg.to().toString());
            hash = mix(hash, leg.mode().name());
            hash = mix(hash, leg.lane().map(CelestialKey::toString).orElse("-"));
        }
        return hash;
    }

    /** @return {@link #digestOf} of this plan's legs */
    public long digest() {
        return digestOf(legs);
    }

    private static long mix(long hash, String text) {
        for (byte b : text.getBytes(StandardCharsets.US_ASCII)) {
            hash ^= b & 0xff;
            hash *= 0x100000001b3L;
        }
        hash ^= 0x1f;
        return hash * 0x100000001b3L;
    }
}

package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every ship's confirmed route (ADR-0169 D6): the server-owned plan Issue #43's warp and ordinary orbit and
 * surface operations consume.
 *
 * <p>One plan a ship. It is set only by {@code nav.set_route} through the station pipeline, so the Helm lease
 * decides who may set it, and it is checked again whenever the catalog or the ship's charts change
 * ({@link #revalidate}): a plan that names a destination or lane no longer in the catalog, or a place no longer
 * charted or now known to be blocked, is marked {@link PlanStatus#STALE} with its reason, kept so the crew can see
 * why, and refused to every consumer by {@link #check}. A stale plan is never repaired silently: the crew plans
 * again.
 *
 * <p>Thread ownership: the server thread. Bounded by {@link NavigationKnowledge#MAX_KNOWERS} ships.
 */
public final class RoutePlanBook {

    /**
     * A confirmed plan and whether it is still true.
     *
     * @param plan the plan
     * @param status whether it may be executed
     * @param reason why not, {@link StaleReason#NONE} when it may
     * @param confirmedTick the server tick it was confirmed on
     * @param checkedRevision the catalog revision it was last checked against
     */
    public record Confirmed(RoutePlan plan, PlanStatus status, StaleReason reason, long confirmedTick,
            long checkedRevision) {
        public Confirmed {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(reason, "reason");
            if ((status == PlanStatus.CURRENT) != (reason == StaleReason.NONE)) {
                throw new IllegalArgumentException("exactly a current plan has no stale reason");
            }
        }
    }

    /** What a consumer is told when it asks whether it may execute a ship's plan. */
    public enum Check {
        /** The plan is current under the catalog it was last checked against, and is the one asked about. */
        CURRENT,
        /** The ship has a plan, but it is stale. */
        STALE,
        /** The ship's plan is not the one asked about: it was replaced or cleared. */
        SUPERSEDED,
        /** The ship has no plan. */
        NO_PLAN
    }

    private final Map<ShipKey, Confirmed> plans = new LinkedHashMap<>();
    private final Map<ShipKey, Long> checkedKnowledge = new LinkedHashMap<>();
    private long version;

    /**
     * Confirms a plan for its ship, replacing any she had.
     *
     * @param plan the plan, just planned under {@code catalog}
     * @param tick the server tick
     * @param knowledgeRevision the ship's charts revision it was planned under
     * @return whether it was held; false only when the book is full of other ships' plans
     */
    public boolean confirm(RoutePlan plan, long tick, long knowledgeRevision) {
        Objects.requireNonNull(plan, "plan");
        if (!plans.containsKey(plan.ship()) && plans.size() >= NavigationKnowledge.MAX_KNOWERS) {
            return false;
        }
        plans.put(plan.ship(), new Confirmed(plan, PlanStatus.CURRENT, StaleReason.NONE, tick,
                plan.catalogRevision()));
        checkedKnowledge.put(plan.ship(), knowledgeRevision);
        version++;
        return true;
    }

    /**
     * @param ship a ship
     * @return whether she had a plan to clear
     */
    public boolean clear(ShipKey ship) {
        checkedKnowledge.remove(ship);
        boolean had = plans.remove(Objects.requireNonNull(ship, "ship")) != null;
        if (had) {
            version++;
        }
        return had;
    }

    /**
     * @param ship a ship
     * @return her confirmed plan, current or stale
     */
    public Optional<Confirmed> of(ShipKey ship) {
        return Optional.ofNullable(plans.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * What Issue #43 (and any other consumer) asks before it acts on a plan: is the plan it holds still this
     * ship's, and still true.
     *
     * @param ship the ship
     * @param digest the plan's {@link RoutePlan#digest}, as the consumer read it
     * @return the answer
     */
    public Check check(ShipKey ship, long digest) {
        Confirmed confirmed = plans.get(Objects.requireNonNull(ship, "ship"));
        if (confirmed == null) {
            return Check.NO_PLAN;
        }
        if (confirmed.plan().digest() != digest) {
            return Check.SUPERSEDED;
        }
        return confirmed.status() == PlanStatus.CURRENT ? Check.CURRENT : Check.STALE;
    }

    /**
     * Checks every plan against a catalog and the ships' charts. A plan already checked against this catalog
     * revision and its ship's current charts is not checked again, so this is cheap to call every pass.
     *
     * @param catalog the catalog now
     * @param knowledge every ship's charts now
     * @return how many plans went stale
     */
    public int revalidate(NavigationCatalog catalog, NavigationKnowledge knowledge) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(knowledge, "knowledge");
        int stale = 0;
        for (Map.Entry<ShipKey, Confirmed> entry : plans.entrySet()) {
            Confirmed confirmed = entry.getValue();
            long charts = knowledge.revision(entry.getKey());
            if (confirmed.status() == PlanStatus.STALE || confirmed.checkedRevision() == catalog.revision()
                    && checkedKnowledge.getOrDefault(entry.getKey(), -1L) == charts) {
                continue;
            }
            StaleReason reason = reasonFor(confirmed.plan(), catalog, knowledge);
            checkedKnowledge.put(entry.getKey(), charts);
            if (reason == StaleReason.NONE) {
                if (confirmed.checkedRevision() != catalog.revision()) {
                    entry.setValue(new Confirmed(confirmed.plan(), PlanStatus.CURRENT, StaleReason.NONE,
                            confirmed.confirmedTick(), catalog.revision()));
                    version++;
                }
            } else {
                entry.setValue(new Confirmed(confirmed.plan(), PlanStatus.STALE, reason, confirmed.confirmedTick(),
                        catalog.revision()));
                version++;
                stale++;
            }
        }
        return stale;
    }

    /**
     * Why a plan may not be executed under a catalog and the ship's charts.
     *
     * @param plan the plan
     * @param catalog the catalog
     * @param knowledge the charts
     * @return the reason, {@link StaleReason#NONE} when it may be
     */
    public static StaleReason reasonFor(RoutePlan plan, NavigationCatalog catalog, NavigationKnowledge knowledge) {
        for (RouteLeg leg : plan.legs()) {
            for (CelestialKey key : leg.from().map(from -> List.of(from, leg.to())).orElse(List.of(leg.to()))) {
                Optional<Destination> destination = catalog.destination(key);
                if (destination.isEmpty()) {
                    return StaleReason.DESTINATION_MISSING;
                }
                ChartLevel level = knowledge.levelOf(plan.ship(), destination.get());
                if (level == ChartLevel.UNCHARTED || blocked(destination.get().details().disclosedFeatures(level))) {
                    return StaleReason.ROUTE_BLOCKED;
                }
            }
            if (leg.lane().isPresent()) {
                Optional<Lane> lane = catalog.lane(leg.lane().get());
                if (lane.isEmpty()) {
                    return StaleReason.LANE_MISSING;
                }
                ChartLevel level = knowledge.levelOf(plan.ship(), lane.get(), catalog);
                if (level == ChartLevel.UNCHARTED || blocked(lane.get().details().disclosedFeatures(level))) {
                    return StaleReason.ROUTE_BLOCKED;
                }
            }
        }
        return StaleReason.NONE;
    }

    private static boolean blocked(List<dev.voidcraft.model.navigation.DisclosedFeature> features) {
        return features.stream().anyMatch(feature -> feature.state() == KnowledgeState.KNOWN && feature.blocking()
                && feature.category() == FeatureCategory.OBSTACLE);
    }

    /** @return a counter that changes whenever a plan or its status does, for the save */
    public long version() {
        return version;
    }

    /** @return how many ships have a plan */
    public int size() {
        return plans.size();
    }

    /** @return every confirmed plan, for a save */
    public List<Confirmed> snapshot() {
        return new ArrayList<>(plans.values());
    }

    /**
     * Restores a save's plans. They are held as they were saved, checked against nothing: the caller revalidates
     * them against the catalog that boot built, which is what turns a plan whose destination vanished while the
     * server was down into a stale one.
     *
     * @param saved the plans
     */
    public void restore(List<Confirmed> saved) {
        for (Confirmed confirmed : Objects.requireNonNull(saved, "saved")) {
            if (plans.size() < NavigationKnowledge.MAX_KNOWERS || plans.containsKey(confirmed.plan().ship())) {
                plans.put(confirmed.plan().ship(), confirmed);
                // -1 never matches a charts revision, so the first revalidate checks every restored plan.
                checkedKnowledge.put(confirmed.plan().ship(), -1L);
            }
        }
        version++;
    }
}

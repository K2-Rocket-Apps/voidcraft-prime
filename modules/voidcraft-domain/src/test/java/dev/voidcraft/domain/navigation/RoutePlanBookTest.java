package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D6: the server-owned plan, what stales it, and what its consumers read. */
class RoutePlanBookTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();

    private RoutePlan confirm(dev.voidcraft.model.celestial.CelestialKey destination) {
        RoutePlan plan = rig.service.plan(SHIP, destination, RoutePreference.FASTEST).plan().orElseThrow();
        assertTrue(rig.service.plans().confirm(plan, 1L, rig.service.knowledge().revision(SHIP)));
        return plan;
    }

    @Test
    @DisplayName("a consumer is told CURRENT for the plan it holds, SUPERSEDED for any other, NO_PLAN once cleared")
    void checks() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan plan = confirm(BARNARD);
        assertEquals(RoutePlanBook.Check.CURRENT, rig.service.plans().check(SHIP, plan.digest()));
        assertEquals(RoutePlanBook.Check.SUPERSEDED, rig.service.plans().check(SHIP, plan.digest() + 1));
        rig.service.plans().clear(SHIP);
        assertEquals(RoutePlanBook.Check.NO_PLAN, rig.service.plans().check(SHIP, plan.digest()));
    }

    @Test
    @DisplayName("a registry update that removes the Moon stales a plan to lunar orbit, with its reason")
    void registryUpdateStales() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan plan = confirm(LUNA_LOW);
        rig.service.rebuild(NavigationFixtures.charts(), NavigationFixtures.registry(false));
        RoutePlanBook.Confirmed confirmed = rig.service.plans().of(SHIP).orElseThrow();
        assertEquals(PlanStatus.STALE, confirmed.status());
        assertEquals(StaleReason.DESTINATION_MISSING, confirmed.reason());
        assertEquals(RoutePlanBook.Check.STALE, rig.service.plans().check(SHIP, plan.digest()));
        rig.service.rebuild(NavigationFixtures.charts(), NavigationFixtures.registry(true));
        assertEquals(PlanStatus.STALE, rig.service.plans().of(SHIP).orElseThrow().status(),
                "a stale plan is never repaired silently: the crew plans again");
    }

    @Test
    @DisplayName("a rebuild that changes nothing leaves a plan CURRENT; a lane removed stales a plan that warps it")
    void laneRemoved() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan plan = confirm(BARNARD);
        rig.service.rebuild(NavigationFixtures.charts(), rig.registry);
        assertEquals(RoutePlanBook.Check.CURRENT, rig.service.plans().check(SHIP, plan.digest()));
        String without = NavigationFixtures.CHARTS.replace("\"id\": \"voidcraft:lane/sol-barnard\"",
                "\"id\": \"voidcraft:lane/sol-barnard-closed\"");
        rig.service.rebuild(NavigationChartsParser.parse(without, "edit"), rig.registry);
        assertEquals(StaleReason.LANE_MISSING, rig.service.plans().of(SHIP).orElseThrow().reason());
    }

    @Test
    @DisplayName("a plan saved before a restart comes back stale when its destination vanished meanwhile")
    void restoreThenRevalidate() {
        rig.placeNear(SHIP, EARTH, 0);
        confirm(LUNA_LOW);
        var saved = rig.service.plans().snapshot();
        NavigationFixtures.Rig rebooted = new NavigationFixtures.Rig(NavigationFixtures.registry(false));
        rebooted.service.plans().restore(saved);
        rebooted.service.plans().revalidate(rebooted.service.catalog(), rebooted.service.knowledge());
        assertEquals(StaleReason.DESTINATION_MISSING, rebooted.service.plans().of(SHIP).orElseThrow().reason());
    }

    @Test
    @DisplayName("ADR-0163's surface operations read a descent leg as an address on the body's binding")
    void surfaceConsumer() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan plan = confirm(NavigationFixtures.HOME);
        var descent = plan.legs().get(plan.legs().size() - 1);
        assertEquals(LegMode.DESCENT, descent.mode());
        PlanetBinding binding = PlanetBinding.atSpawn(EARTH, 1, new DimensionKey("minecraft", "overworld"),
                145_000, 5_800, 0, 0);
        PlanetAddress address = descent.site().orElseThrow().addressOn(binding);
        assertEquals(EARTH, address.body());
        assertEquals(binding.revision(), address.revision());
    }
}

package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: {@code /voidcraftdev scenario galaxy-crossing} puts the player aboard an Endeavour at Vael, her route to
 * Ilith in Andromeda set and her Transwarp field charging, with her trip shortened for looking only;
 * {@code galaxy-crossing-full} is the same crossing at its real length. Her orders here go to the stand-in drive of
 * {@link WarpScenarioLegTest}, which records them; the production drive decides what they do.
 */
class GalaxyCrossingScenarioTest {

    private static final ShipKey SHIP = new ShipKey(7);

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** The stand-in drive, with every navigation order kept. */
    private static final class Recorded implements WarpScenario.Orders {
        final WarpScenarioLegTest.Drive drive = new WarpScenarioLegTest.Drive(false);
        final List<String> navigation = new ArrayList<>();

        @Override
        public List<String> navigation(String request) {
            navigation.add(request);
            return drive.navigation(request);
        }

        @Override
        public List<String> drive(String request) {
            return drive.drive(request);
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return drive.progress(ship);
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return drive.readiness(ship);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }
    }

    private final List<String> beats = new ArrayList<>();

    private void fly(Recorded orders, WarpScenario.Leg leg) {
        for (long now = 0; now < 12_000 && !leg.over(); now++) {
            orders.drive.tick();
            leg.tick(SHIP, orders.drive.progress(SHIP), now, beats::add, note -> { });
        }
    }

    @Test
    void bothCrossingsAreRegisteredByNameAndGoByTranswarp() {
        Recorded orders = new Recorded();
        ScenarioRegistry registry = ScenarioCatalog.builtIn()
                .register(new WarpScenario(false, Warp.Kind.TRANSWARP, orders, WarpScenario.Course.ANDROMEDA))
                .register(new WarpScenario(false, Warp.Kind.TRANSWARP, orders, WarpScenario.Course.ANDROMEDA_FULL));
        ScenarioDefinition looking = registry.find("galaxy-crossing").orElseThrow();
        ScenarioDefinition full = registry.find("galaxy-crossing-full").orElseThrow();
        assertTrue(looking.title().contains("ANDROMEDA"), looking.title());
        assertTrue(looking.summary().contains("shortened"), looking.summary());
        assertFalse(full.summary().contains("shortened"), full.summary());
        assertTrue(full.summary().contains("real length"), full.summary());
        assertFalse(looking.guardsArena());
        // The Centauri scenarios keep their names.
        assertEquals("transwarp", new WarpScenario(false, Warp.Kind.TRANSWARP, orders).id());
        assertEquals(WarpScenario.Course.CENTAURI.centre(), WarpScenario.CENTRE);
    }

    @Test
    void sheIsBuiltInSpaceOffVaelAsTheWarpScenarioBuildsHerOffSol() {
        UUID player = UUID.randomUUID();
        ScenarioStartRequest asked = new ScenarioStartRequest(new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 70, 2), 90, Optional.of(player));
        ScenarioStartRequest settled = new WarpScenario(false, Warp.Kind.TRANSWARP, new Recorded(),
                WarpScenario.Course.ANDROMEDA).settle(asked);
        assertEquals(SpaceDimension.KEY, settled.dimension());
        assertEquals(Optional.of(player), settled.player());
        SectorLayout layout = SectorLayout.standard();
        // Vael's anchor sector in the default pack.
        SectorIndex vael = new SectorIndex(-5, 0, -5);
        assertEquals(Optional.of(vael), layout.sectorOf(settled.origin()).value());
        WorldPoint vaelCentre = layout.centreOf(vael).value().orElseThrow();
        WorldPoint solCentre = layout.centreOf(SectorIndex.ORIGIN).value().orElseThrow();
        // The same place from her star as the warp scenario's from Sol's: open space, clear of the well.
        assertEquals(WarpScenario.CENTRE.x() - solCentre.x(), settled.origin().x() - 0.5 - vaelCentre.x(), 1e-9);
        assertEquals(WarpScenario.CENTRE.z() - solCentre.z(), settled.origin().z() - 0.5 - vaelCentre.z(), 1e-9);
        assertEquals(WarpScenario.CENTRE.y(), settled.origin().y(), 1e-9);
    }

    @Test
    void herLegChartsIlithShortensHerTripAndPlansTheCrossing() {
        Recorded orders = new Recorded();
        WarpScenario.Leg leg = new WarpScenario.Leg(orders, false, Warp.Kind.TRANSWARP,
                WarpScenario.Course.ANDROMEDA);
        fly(orders, leg);
        assertEquals(List.of("chart 7 voidcraft:lane/vael-ilith charted", "chart 7 voidcraft:ilith charted",
                "plan 7 confirm voidcraft:ilith fastest"),
                orders.navigation, "the lane and Ilith are charted for her before her route is planned, once");
        List<String> drive = orders.drive.orders;
        int trip = drive.indexOf("trip " + WarpScenario.Course.ANDROMEDA.tripPercent());
        assertTrue(trip >= 0 && trip < drive.indexOf("arm"), drive::toString);
        assertEquals(1, orders.drive.count("transwarp"), drive::toString);
        assertEquals(1, orders.drive.count("arm"), drive::toString);
        assertEquals(1, orders.drive.count("engage"), drive::toString);
        assertEquals(Warp.Kind.TRANSWARP, orders.drive.kind);
        assertTrue(leg.over());
        String arrived = beats.get(beats.size() - 1);
        assertTrue(arrived.startsWith("She is out of warp at " + WarpScenario.Course.ANDROMEDA.far()), arrived);
        assertTrue(WarpScenario.Course.ANDROMEDA.tripPercent() < 100);
    }

    @Test
    void theFullCrossingIsFlownAtItsRealLength() {
        Recorded orders = new Recorded();
        WarpScenario.Leg leg = new WarpScenario.Leg(orders, false, Warp.Kind.TRANSWARP,
                WarpScenario.Course.ANDROMEDA_FULL);
        fly(orders, leg);
        assertEquals(100, WarpScenario.Course.ANDROMEDA_FULL.tripPercent());
        assertTrue(orders.drive.orders.stream().noneMatch(order -> order.startsWith("trip")),
                orders.drive.orders::toString);
        assertEquals(List.of("chart 7 voidcraft:lane/vael-ilith charted", "chart 7 voidcraft:ilith charted",
                "plan 7 confirm voidcraft:ilith fastest"),
                orders.navigation);
        assertTrue(beats.get(beats.size() - 1).startsWith("She is out of warp at Ilith"), beats::toString);
    }

    @Test
    void theCentauriLegIsUnchanged() {
        Recorded orders = new Recorded();
        WarpScenario.Leg leg = new WarpScenario.Leg(orders, false, Warp.Kind.TRANSWARP);
        fly(orders, leg);
        assertEquals(List.of("plan 7 confirm voidcraft:centauri fastest"), orders.navigation);
        assertTrue(orders.drive.orders.stream().noneMatch(order -> order.startsWith("trip")),
                orders.drive.orders::toString);
        assertTrue(beats.get(beats.size() - 1).startsWith("She is out of warp at " + WarpScenario.Leg.FAR),
                beats::toString);
    }
}

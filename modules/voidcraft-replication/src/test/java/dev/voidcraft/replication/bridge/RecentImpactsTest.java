package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.domain.collision.ImpactReport;
import dev.voidcraft.model.collision.EpisodeId;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RecentImpactsTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final EpisodeId EPISODE = new EpisodeId(new DimensionKey("minecraft", "overworld"), SHIP,
            Optional.empty(), 1, 1, 1, new BlockCell(0, 0, 0));

    @Test
    void theHelmCountsConsecutiveFracturesOfTheSameCrash() {
        var impacts = new RecentImpacts(() -> 7);
        for (int i = 0; i < 3; i++) {
            impacts.accept(new ImpactReport(SHIP, EPISODE, ShieldRegion.FORWARD, ImpactReport.Layer.HULL, false,
                    100, 12_000_000, 8, i));
        }
        assertEquals(24, impacts.of(SHIP).orElseThrow().cells());
    }

    @Test
    void aHelmIsAnsweredForTenSecondsWithHerLastImpact() {
        AtomicLong tick = new AtomicLong(1_000);
        RecentImpacts impacts = new RecentImpacts(tick::get);
        assertTrue(impacts.of(SHIP).isEmpty());
        impacts.accept(new ImpactReport(SHIP, EPISODE, ShieldRegion.FORWARD, ImpactReport.Layer.HULL, false, 12.36,
                400, 3, 9));
        HelmImpactProjection impact = impacts.of(SHIP).orElseThrow();
        assertEquals("IMPACT: FWD HULL 12.4 m/s", impact.words());
        assertEquals(3, impact.cells());
        // The next slice replaces it.
        impacts.accept(new ImpactReport(SHIP, EPISODE, ShieldRegion.VENTRAL, ImpactReport.Layer.HULL, true, 29.94,
                10, 0, 10));
        assertEquals("SCRAPE: VENTRAL HULL 29.9 m/s", impacts.of(SHIP).orElseThrow().words());
        tick.addAndGet(RecentImpacts.HOLD_TICKS - 1);
        assertTrue(impacts.of(SHIP).isPresent());
        tick.incrementAndGet();
        assertTrue(impacts.of(SHIP).isEmpty());
        assertTrue(impacts.of(new ShipKey(8)).isEmpty());
    }

    @Test
    void theSpeedIsClampedIntoWhatTheWireCarries() {
        HelmImpactProjection impact = new HelmImpactProjection(false, ShieldRegion.PORT,
                HelmImpactProjection.Layer.HULL, HelmImpactProjection.decis(6_000), 0);
        assertEquals("IMPACT: PORT HULL 6000.0 m/s", impact.words());
        assertEquals(HelmImpactProjection.MAX_DECIS, HelmImpactProjection.decis(1e9));
        assertEquals(0, HelmImpactProjection.decis(Double.NaN));
    }

    @Test
    void aWarningIsSentWithoutItsContact() {
        var result = dev.voidcraft.domain.collision.CollisionWarning.assess(new dev.voidcraft.model.space.WorldPoint(0,
                100, 0), new dev.voidcraft.model.space.WorldVector(0, 0, 30), 5,
                java.util.List.of(new dev.voidcraft.domain.collision.CollisionWarning.Contact(42,
                        new dev.voidcraft.model.space.WorldPoint(0, 100, 200),
                        new dev.voidcraft.model.space.WorldVector(0, 0, -10), 5)), java.util.List.of());
        var sent = HelmWarnings.project(result);
        assertEquals("COLLISION CONTACT 4.8 s 40.0 m/s", sent.words());
        assertTrue(sent.shown());
    }
}

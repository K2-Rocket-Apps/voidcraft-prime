package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WorkLedgerTest {
    private final AtomicLong time = new AtomicLong();
    private final WorkLedger ledger = new WorkLedger(time::get);
    private final ShipHandle first = new ShipHandle(new ShipKey(52), ShipEpoch.INITIAL);
    private final ShipHandle second = new ShipHandle(new ShipKey(54), ShipEpoch.INITIAL);

    @Test
    void reconcilesNestedDamageAndUnattributedCostsWithoutChargingTwice() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        time.addAndGet(2000);
        ledger.outside();
        time.addAndGet(6000);
        ledger.next(6, TickWork.SHIELDS, first);
        time.addAndGet(2000);
        ledger.next(7, TickWork.DAMAGE);
        time.addAndGet(1000);
        ledger.enter(second);
        time.addAndGet(4000);
        ledger.leave();
        time.addAndGet(1000);
        ledger.finish(17_000, 14_000, 0);
        var ships = ledger.page(ProfilePage.SHIPS, 0, 0);
        assertEquals(6, ships.shipsUs());
        assertEquals(6, ships.selectionUs());
        assertEquals(6, ledger.page(ProfilePage.SYSTEM, TickWork.DAMAGE.ordinal(), 0).selectionUs());
        assertEquals(1, ships.solves());
        assertEquals(4, ships.sharedUs());
        assertEquals(6, ships.outsideUs());
        assertEquals(1, ships.otherUs());
        assertEquals(2, ships.shipCount());
        var top = ships.rows().get(0);
        assertEquals(4, top.meanUs());
        assertNotEquals(54, top.id());
        var inspect = ledger.page(ProfilePage.SHIP, top.id(), 0);
        assertEquals(4, inspect.selectionUs());
        assertEquals(TickWork.DAMAGE.ordinal(), inspect.rows().get(0).id());
        assertEquals(4, inspect.rows().get(0).peakUs());
        assertEquals(6, ledger.page(ProfilePage.SYSTEMS, 0, 0).rows().get(0).meanUs());
        assertEquals(6, ledger.page(ProfilePage.PHASES, 0, 0).rows().get(0).meanUs());
        assertEquals(4, ledger.page(ProfilePage.SYSTEM, TickWork.DAMAGE.ordinal(), 0).rows().get(0).meanUs());
    }

    @Test
    void boundedOverflowAndResetPreventHistoricalOrReincarnatedLookups() {
        ledger.begin(true);
        for (int i = 1; i <= 257; i++) {
            ledger.next(6, TickWork.PROPULSION, new ShipHandle(new ShipKey(i), ShipEpoch.INITIAL));
            time.addAndGet(1000);
        }
        ledger.finish(257_000, -1, 0);
        var page = ledger.page(ProfilePage.SHIPS, 0, 0);
        assertEquals(1, page.overflowUs());
        assertEquals(12, page.rows().size());
        assertEquals(22, page.pages());
        int alias = page.rows().get(0).id();
        ledger.roll();
        ledger.begin(true);
        ledger.next(6, TickWork.PROPULSION, new ShipHandle(new ShipKey(1), new ShipEpoch(2)));
        time.addAndGet(1000);
        ledger.finish(1000, -1, 0);
        assertTrue(ledger.page(ProfilePage.SHIP, alias, 0).rows().isEmpty());
        assertEquals(1, ledger.page(ProfilePage.SHIPS, 0, 0).shipCount());
        ledger.reset();
        assertEquals(0, ledger.page(ProfilePage.SHIPS, 0, 0).shipCount());
    }

    @Test
    void offDoesNotReadClockAndSkippedSystemContributesZeroToMean() {
        var off = new WorkLedger(() -> { throw new AssertionError("timed disabled detail"); });
        off.begin(false);
        assertFalse(off.enabled());
        ledger.begin(true);
        assertTrue(ledger.enabled());
        ledger.finish(1000, -1, 0);
        assertFalse(ledger.enabled());
        ledger.reset();
        off.next(7, TickWork.DAMAGE);
        off.enter(first);
        off.leave();
        off.outside();
        off.finish(123, -1, 0);
        ledger.begin(true);
        ledger.next(7, TickWork.DAMAGE, first);
        time.addAndGet(8000);
        ledger.finish(8000, -1, 0);
        ledger.begin(true);
        ledger.finish(1000, -1, 0);
        var row = ledger.page(ProfilePage.SYSTEMS, 0, 0).rows().get(0);
        assertEquals(4, row.meanUs());
        assertEquals(8, row.peakUs());
        assertEquals(1, row.active());
        assertEquals(1, row.calls());
    }

    @Test
    void rejectsAnImpossibleMeasurementInsteadOfInventingAResidual() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        time.addAndGet(10_000);
        ledger.finish(6_000, 0, 0);
        assertEquals(0, ledger.ticks());
    }

    @Test
    void nestingBeyondTheSupportedDepthIsUnassigned() {
        ledger.begin(true);
        ledger.next(3, TickWork.STATIONS);
        for (int n = 0; n < 9; n++) {
            ledger.enter(first);
        }
        time.addAndGet(10_000);
        for (int n = 0; n < 9; n++) {
            ledger.leave();
        }
        time.addAndGet(3_000);
        ledger.finish(13_000, 0, 0);
        var page = ledger.page(ProfilePage.SHIPS, 0, 0);
        assertEquals(10, page.otherUs());
        assertEquals(3, page.sharedUs());
    }

    @Test
    void priorSlackCannotCoverOverbillingAnotherTick() {
        ledger.begin(true);
        ledger.finish(10_000, 0, 0);
        ledger.begin(true);
        ledger.next(7, TickWork.SENSORS);
        time.addAndGet(10_000);
        ledger.finish(6_000, 0, 0);
        assertEquals(0, ledger.ticks());
    }
}

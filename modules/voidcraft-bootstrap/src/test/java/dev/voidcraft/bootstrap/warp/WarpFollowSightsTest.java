package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpWakes;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 D18: what a follow through warp is given to decide by, from her scanner's picture and her own drive. */
class WarpFollowSightsTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, VAEL, 77L, 4.0e16, 0, "Sol", "Vael");
    private static final ShipKey HERS = new ShipKey(2);

    private static Warp.Progress drive(Warp.State state, boolean confirmed, Warp.Refusal holding, Warp.Kind kind,
            int factor, int top) {
        return new Warp.Progress(1, state, holding, Warp.DropCause.NONE, "", "", 0, 0, 0, 0, confirmed, 0f, 0f,
                List.of(), false, 0, 0, Warp.Refusal.NONE, List.of(), 0.0, kind, factor, top, 1);
    }

    private static WarpFieldReading reading(boolean lane, int factor) {
        return new WarpFieldReading(Optional.of(Warp.State.CHARGING), 400, false, Optional.of(ComponentGrade.CAPITAL),
                8, lane ? Optional.of(LANE) : Optional.empty(), lane ? Optional.of(VAEL) : Optional.empty(),
                lane ? "Sol" : "", lane ? "Vael" : "", WarpFieldReading.UNKNOWN, Optional.of(Warp.Kind.TRANSWARP),
                factor, factor == 0 ? 0 : 9);
    }

    private static WarpScanService.Read read(int handle, WarpFieldReading reading) {
        return new WarpScanService.Read(HERS, handle, reading, new WorldPoint(0, 100, 0), 3_000, 20, 0, false, 0);
    }

    @Test
    void noPictureIsNoScanner() {
        WarpPursuit.Sight sight = WarpFollowSights.of(Optional.empty(), Warp.Progress.idle(), Warp.ChaseJoin.NONE,
                Warp.Refusal.NONE, Warp.Refusal.NONE);
        assertEquals(WarpPursuit.Scanner.NONE, sight.scanner());
        assertTrue(sight.field().isEmpty());
        assertTrue(sight.wake().isEmpty());
        assertEquals(Warp.State.IDLE, sight.drive().state());
    }

    @Test
    void eachScannerStatusIsItsOwn() {
        for (WarpScanProjection.Status status : WarpScanProjection.Status.values()) {
            WarpPursuit.Sight sight = WarpFollowSights.of(Optional.of(new WarpScanService.Seen(status,
                    Optional.empty(), Optional.empty())), Warp.Progress.idle(), Warp.ChaseJoin.NONE,
                    Warp.Refusal.NONE, Warp.Refusal.NONE);
            WarpPursuit.Scanner expected = status == WarpScanProjection.Status.NO_SCANNER ? WarpPursuit.Scanner.NONE
                    : WarpPursuit.Scanner.valueOf(status.name());
            assertEquals(expected, sight.scanner(), status.name());
        }
    }

    @Test
    void herFieldByItsHandleAndWhatHerClassReads() {
        WarpPursuit.Sight capital = WarpFollowSights.of(Optional.of(new WarpScanService.Seen(
                WarpScanProjection.Status.READING, Optional.of(read(7, reading(true, 6))), Optional.empty())),
                Warp.Progress.idle(), Warp.ChaseJoin.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE);
        WarpPursuit.Field field = capital.field().orElseThrow();
        assertEquals(7, field.handle());
        assertTrue(field.laneRead());
        assertEquals(6, field.factor());
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), field.kind());
        WarpPursuit.Sight light = WarpFollowSights.of(Optional.of(new WarpScanService.Seen(
                WarpScanProjection.Status.READING, Optional.of(read(3, WarpFieldReading.charging())),
                Optional.empty())), Warp.Progress.idle(), Warp.ChaseJoin.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE);
        assertFalse(light.field().orElseThrow().laneRead(), "a light scanner reads that a field forms, no lane");
        assertEquals(0, light.field().orElseThrow().factor());
        assertEquals(Optional.empty(), light.field().orElseThrow().kind());
    }

    @Test
    void herWakeByItsHandle() {
        WarpWakes.Wake wake = new WarpWakes.Wake(HERS, WarpWakes.End.DEPARTED, new WorldPoint(0, 100, 0), LEG, 10,
                Warp.Kind.RIPTIDE, 5);
        WarpPursuit.Sight sight = WarpFollowSights.of(Optional.of(new WarpScanService.Seen(
                WarpScanProjection.Status.READING, Optional.empty(), Optional.of(new WarpScanService.SeenWake(4,
                        wake)))), Warp.Progress.idle(), Warp.ChaseJoin.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE);
        assertEquals(new WarpPursuit.Wake(4, 5, Warp.Kind.RIPTIDE), sight.wake().orElseThrow());
    }

    @Test
    void herOwnDrive() {
        WarpPursuit.Sight sight = WarpFollowSights.of(Optional.empty(),
                drive(Warp.State.READY, true, Warp.Refusal.INSUFFICIENT_POWER, Warp.Kind.TRANSWARP, 4, 8),
                Warp.ChaseJoin.FAILED, Warp.Refusal.CATCH_TOO_LATE, Warp.Refusal.NOT_LINED_UP);
        WarpPursuit.Drive drive = sight.drive();
        assertEquals(Warp.State.READY, drive.state());
        assertTrue(drive.confirmed());
        assertEquals(4, drive.factor());
        assertEquals(8, drive.topFactor());
        assertEquals(Warp.Kind.TRANSWARP, drive.kind());
        assertEquals(Warp.ChaseJoin.FAILED, drive.chase());
        assertEquals(Warp.Refusal.CATCH_TOO_LATE, drive.chaseWhy());
        assertEquals(Warp.Refusal.NOT_LINED_UP, drive.lastAnswer());
        assertEquals(Warp.Refusal.INSUFFICIENT_POWER, drive.holding());
    }
}

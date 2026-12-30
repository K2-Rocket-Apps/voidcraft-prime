package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * A group goes at its slowest ship's factor (ADR-0185 with the owner's order of 2026-12-29): the drive the machine is
 * told of ({@link WarpRuntime#flown}) is held to the slowest of the others, so a fast ship and a slow one take the same
 * time over the same lane, and the group drops out on its beats rather than the slow one being flown past her coils.
 */
class WarpGroupFactorTest {

    private static final double SECONDS_PER_LIGHT_YEAR = 30;
    private static final double LIGHT_YEAR = 9.4607e15;
    private static final WarpFacts.DriveCoreFacts NO_CORES =
            new WarpFacts.DriveCoreFacts(Optional.empty(), Optional.empty(), 0, 0);

    private static WarpDriveModel coils(ComponentGrade grade) {
        return new WarpDriveModel(4, 0, 4_000, 2_000, Optional.of(grade), WarpDriveModel.REFERENCE_MASS_KILOGRAMS,
                SECONDS_PER_LIGHT_YEAR, Warp.Kind.NORMAL, 1);
    }

    /** Her record at rest, with the factor her crew chose (0 for her top). */
    private static WarpRecord chose(int factor) {
        WarpRecord r = WarpRecord.idle(new ShipKey(7));
        return new WarpRecord(r.ship(), r.state(), r.request(), r.sinceTick(), r.leg(), r.chargeWattTicks(),
                r.servedWattTicks(), r.spentWattTicks(), r.heatMicro(), r.confirmed(), r.transitStartTick(),
                r.transitTicks(), r.reachedPermille(), r.dropCause(), r.refusal(), r.lowPowerTicks(), r.interrupted(),
                r.emergency(), r.kind(), factor, r.coreAtArm());
    }

    @Test
    void aloneSheFliesHerOwnFactor() {
        assertEquals(7, WarpRuntime.flown(coils(ComponentGrade.CAPITAL), chose(0), NO_CORES).factor(),
                "her top, when her crew chose none");
        assertEquals(4, WarpRuntime.flown(coils(ComponentGrade.CAPITAL), chose(4), NO_CORES, OptionalInt.empty())
                .factor());
    }

    @Test
    void inAGroupSheIsHeldToTheSlowestOfTheOthers() {
        WarpDriveModel fast = coils(ComponentGrade.STRATEGIC);
        assertEquals(3, WarpRuntime.flown(fast, chose(0), NO_CORES, OptionalInt.of(3)).factor());
        assertEquals(3, WarpRuntime.flown(fast, chose(8), NO_CORES, OptionalInt.of(3)).factor());
        assertEquals(2, WarpRuntime.flown(fast, chose(2), NO_CORES, OptionalInt.of(5)).factor(),
                "a crew that chose slower than the others go at their own");
        assertEquals(3, WarpRuntime.flown(coils(ComponentGrade.LIGHT), chose(0), NO_CORES, OptionalInt.of(9))
                .factor(), "and no group lifts her past her own coils");
    }

    @Test
    void aFastAndASlowShipOfOneGroupTakeTheSameTimeOverTheSameLane() {
        // What the runtime does each tick: each tells her group what she would fly at alone, and is flown at no more
        // than the others'.
        WarpGroups groups = new WarpGroups();
        ShipKey fast = new ShipKey(1);
        ShipKey slow = new ShipKey(2);
        WorldPoint here = new WorldPoint(0, 64, 0);
        WarpGroups.Group group = groups.engaged(fast, "lane", Warp.Kind.NORMAL, here, 80, 30, 1_000);
        groups.engaged(slow, "lane", Warp.Kind.NORMAL, here, 80, 30, 1_001);
        WarpDriveModel fastCoils = coils(ComponentGrade.STRATEGIC);
        WarpDriveModel slowCoils = coils(ComponentGrade.LIGHT);
        group.flies(fast, 9);
        group.flies(slow, 3);
        WarpDriveModel fastFlown = WarpRuntime.flown(fastCoils, chose(0), NO_CORES, group.besides(fast));
        WarpDriveModel slowFlown = WarpRuntime.flown(slowCoils, chose(0), NO_CORES, group.besides(slow));
        double lane = 4 * LIGHT_YEAR;
        assertEquals(slowFlown.transitTicks(lane, lane), fastFlown.transitTicks(lane, lane));
        long alone = WarpRuntime.flown(fastCoils, chose(0), NO_CORES).transitTicks(lane, lane);
        assertTrue(alone < fastFlown.transitTicks(lane, lane), "alone the fast one would have been there first");
        groups.left(slow);
        assertEquals(9, WarpRuntime.flown(fastCoils, chose(0), NO_CORES, group.besides(fast)).factor(),
                "once the slow one has gone, nothing holds her back");
    }
}

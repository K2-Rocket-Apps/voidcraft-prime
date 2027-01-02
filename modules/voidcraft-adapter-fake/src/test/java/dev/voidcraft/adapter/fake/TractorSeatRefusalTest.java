package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorOrderRefusal.Reason;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The owner's Aeternum bug of 1 January 2027, its second half: an order nothing carries out is told to the seat that
 * gave it, by name, on its designation, until it succeeds, the seat designates another hull, or the words are old.
 * No other seat is told.
 */
class TractorSeatRefusalTest {

    private static final int START = 70;
    private static final ObserverId SEAT = new ObserverId(7L);
    private static final ObserverId OTHER_SEAT = new ObserverId(8L);
    private static final ModelVector MINUS_X = new ModelVector(-1, 0, 0);
    private static final WorldPoint AIM = new WorldPoint(32.5, 101.0, 2.5);

    private static TractorWorld rig(TractorAutoLevel level, TractorDesignations designations) {
        TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
        rig.useDesignations(designations);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, level);
        return rig;
    }

    private static TractorWorld rig(WorldPoint aim) {
        TractorWorld[] made = new TractorWorld[1];
        made[0] = rig(TractorAutoLevel.AUTO_GROUP,
                (observer, source, tick) -> TractorDesignations.Resolution.of(made[0].target, aim));
        return made[0];
    }

    private static void group(TractorWorld rig, TractorMode mode) {
        rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source), mode, Optional.of(SEAT),
                Optional.empty(), rig.world.tick());
    }

    private static Optional<TractorOrderRefusal> told(TractorWorld rig, ObserverId seat) {
        return rig.tractors.orderRefusalOf(seat, rig.handle(rig.source), rig.world.tick());
    }

    private static Optional<Reason> reason(TractorWorld rig) {
        return told(rig, SEAT).map(TractorOrderRefusal::reason);
    }

    private static void block(TractorWorld rig, BlockCell cell) {
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(rig.source), new PlanId(9_000L + cell.z()),
                List.of(new BlockMutation.SetBlock(cell, TractorWorld.STONE)))).orElseThrow();
    }

    @Test
    @DisplayName("none faces her: the seat is told at once, and no other seat is")
    void outOfArcIsToldToTheSeat() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        assertEquals(Optional.of(Reason.OUT_OF_ARC), reason(rig));
        assertEquals(Optional.empty(), told(rig, OTHER_SEAT), "another seat gave no order");
    }

    @Test
    @DisplayName("too far: the seat is told the distance to the nearest emitter and its reach, in whole metres")
    void outOfRangeCarriesTheNumbers() {
        TractorWorld rig = rig(new WorldPoint(4.5 + 200.0, 101.5, 2.5));
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        TractorOrderRefusal refusal = told(rig, SEAT).orElseThrow();
        assertEquals(Reason.OUT_OF_RANGE, refusal.reason());
        assertTrue(refusal.reachMetres() > 0 && refusal.metres() > refusal.reachMetres(), refusal.toString());
        assertTrue(Math.abs(refusal.metres() - 200) <= 1, refusal.toString());
    }

    @Test
    @DisplayName("every line blocked: when the walk ends the seat is told her own hull is in the way")
    void aWalkThatEndsIsTold() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.installEmitter(rig.source, new BlockCell(4, 1, 0), TractorWorld.PLUS_X);
        block(rig, new BlockCell(6, 1, 2));
        block(rig, new BlockCell(6, 1, 0));
        rig.tick();
        group(rig, TractorMode.HOLD);
        assertEquals(Optional.empty(), reason(rig), "an order on its way is not refused yet");
        rig.ticks(START);
        assertEquals(Optional.of(Reason.OWN_HULL), reason(rig));
    }

    @Test
    @DisplayName("an order that reaches an emitter clears the words; so do old age and a changed designation")
    void theWordsClear() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        assertTrue(reason(rig).isPresent());
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        rig.ticks(START);
        assertEquals(Optional.empty(), reason(rig), "she is held: nothing to tell");

        TractorWorld aged = rig(AIM);
        aged.installEmitter(aged.source, new BlockCell(0, 1, 2), MINUS_X);
        aged.tick();
        group(aged, TractorMode.PULL);
        aged.ticks(TractorOrderRefusal.SHOWN_TICKS - 1);
        assertTrue(reason(aged).isPresent(), "still shown just before it is old");
        aged.ticks(2);
        assertEquals(Optional.empty(), reason(aged), "about ten seconds on, the words go");

        TractorWorld moved = new TractorWorld(ShieldFieldLookup.none(), false);
        ShipKey other = moved.addShip(-30.0, TractorWorld.box(5, 2, 5), 30_000.0);
        Object[] designated = {moved.target, AIM};
        moved.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(
                (ShipKey) designated[0], (WorldPoint) designated[1]));
        moved.tractors.setAutoLevel(TractorCommandOrigin.SERVER, moved.source, TractorAutoLevel.AUTO_GROUP);
        moved.installEmitter(moved.source, new BlockCell(0, 1, 2), MINUS_X);
        moved.tick();
        group(moved, TractorMode.PULL);
        assertTrue(reason(moved).isPresent());
        designated[0] = other;
        designated[1] = new WorldPoint(-27.5, 101.0, 2.5);
        assertEquals(Optional.empty(), reason(moved), "the words were about the hull she no longer designates");
    }

    @Test
    @DisplayName("a designation with no lock on her yet is told, not lost in the station log")
    void noLockIsTold() {
        TractorWorld rig = rig(TractorAutoLevel.AUTO_GROUP,
                (observer, source, tick) -> TractorDesignations.Resolution.refused(TractorFaultCode.NO_LOCK));
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        assertEquals(Optional.of(Reason.NO_LOCK), reason(rig));
    }

    @Test
    @DisplayName("at Manual, an order at her that every emitter stood by for is told too")
    void manualStandByIsTold() {
        TractorWorld[] made = new TractorWorld[1];
        made[0] = rig(TractorAutoLevel.MANUAL,
                (observer, source, tick) -> TractorDesignations.Resolution.of(made[0].target, AIM));
        TractorWorld rig = made[0];
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        rig.tick();
        assertTrue(rig.tractors.requestModeAll(TractorCommandOrigin.SERVER, rig.handle(rig.source), TractorMode.PULL,
                TractorAim.DESIGNATED, Optional.of(SEAT), Optional.empty(), rig.world.tick()).isApplied());
        rig.ticks(START);
        assertEquals(Optional.of(Reason.OUT_OF_ARC), reason(rig));
    }

    @Test
    @DisplayName("another seat's beam comes to hold her: the words were about a hull that is now held, and go")
    void anotherSeatsBeamClearsIt() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        assertEquals(Optional.of(Reason.OUT_OF_ARC), reason(rig));
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source), TractorMode.PULL,
                Optional.of(OTHER_SEAT), Optional.empty(), rig.world.tick());
        assertEquals(Optional.of(Reason.OUT_OF_ARC), reason(rig), "not yet: nothing holds her");
        rig.ticks(START);
        assertEquals(Optional.empty(), reason(rig), "the other seat's beam holds her now");
    }

    @Test
    @DisplayName("the same refusal given again is told as new: its count moves on")
    void theSameRefusalAgainIsNew() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        TractorOrderRefusal first = told(rig, SEAT).orElseThrow();
        rig.tick();
        group(rig, TractorMode.PULL);
        TractorOrderRefusal again = told(rig, SEAT).orElseThrow();
        assertEquals(first.reason(), again.reason());
        assertNotEquals(first.count(), again.count(), "the page flashes the line again");
        assertNotEquals(first, again, "and the report changes, so it is sent");
    }

    /**
     * The seat's designation as a test sets it: the hull, whether the seat holds a guiding lock on her, and whether
     * it still designates her at all. Only an engage needs the lock.
     */
    private static final class Designation implements TractorDesignations {
        private final TractorWorld rig;
        boolean designated = true;
        boolean locked = true;

        Designation(TractorWorld rig) {
            this.rig = rig;
        }

        @Override
        public Resolution resolve(ObserverId observer, ShipHandle source, TickStamp tick) {
            return !designated ? Resolution.refused(TractorFaultCode.NO_DESIGNATION)
                    : !locked ? Resolution.refused(TractorFaultCode.NO_LOCK) : Resolution.of(rig.target, AIM);
        }

        @Override
        public Optional<ShipKey> designatedHull(ObserverId observer, ShipHandle source, TickStamp tick) {
            return designated ? Optional.of(rig.target) : Optional.empty();
        }
    }

    private static boolean held(TractorWorld rig) {
        return rig.tractors.emittersOf(rig.source).stream().anyMatch(emitter -> emitter.link().isPresent());
    }

    @Test
    @DisplayName("her lock lapsed while a beam holds her: Release lets her go, and nothing is refused or told")
    void aLapsedLockStillReleases() {
        TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
        Designation designation = new Designation(rig);
        rig.useDesignations(designation);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP);
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        rig.ticks(START);
        assertTrue(held(rig), "the beam holds her");
        designation.locked = false;
        assertTrue(rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                TractorMode.RELEASE, Optional.of(SEAT), Optional.empty(), rig.world.tick()).isApplied(),
                "a Release is never refused for want of a lock");
        assertEquals(Optional.empty(), told(rig, SEAT));
        rig.ticks(2);
        assertFalse(held(rig), "and she is let go");
    }

    @Test
    @DisplayName("the seat designates nobody: the group key has nothing to let go, and is not refused or told")
    void noDesignationIsNotARefusedRelease() {
        TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
        Designation designation = new Designation(rig);
        rig.useDesignations(designation);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP);
        var emitter = rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.tick();
        group(rig, TractorMode.PULL);
        rig.ticks(START);
        assertTrue(held(rig));
        designation.designated = false;
        assertTrue(rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                TractorMode.RELEASE, Optional.of(SEAT), Optional.empty(), rig.world.tick()).isApplied());
        assertEquals(Optional.empty(), told(rig, SEAT));
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), emitter,
                TractorMode.RELEASE, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(),
                rig.world.tick()).isApplied(), "the beam's own key lets her go without a designation");
        assertTrue(rig.tractors.requestModeAll(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                TractorMode.RELEASE, TractorAim.DESIGNATED, Optional.of(SEAT), Optional.empty(),
                rig.world.tick()).isApplied(), "and so does Release all");
        rig.ticks(2);
        assertFalse(held(rig));
    }

    @Test
    @DisplayName("Release all with no emitter to take it: refused to the station, never told to the seat as refused")
    void aReleaseIsNeverToldAsRefused() {
        TractorWorld rig = rig(AIM);
        rig.tick();
        assertFalse(rig.tractors.requestModeAll(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                TractorMode.RELEASE, TractorAim.DESIGNATED, Optional.of(SEAT), Optional.empty(),
                rig.world.tick()).isApplied(), "no emitter aboard");
        assertEquals(Optional.empty(), told(rig, SEAT));
    }
}

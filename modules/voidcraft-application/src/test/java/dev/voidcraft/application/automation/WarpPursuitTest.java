package dev.voidcraft.application.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.automation.WarpPursuit.Drive;
import dev.voidcraft.application.automation.WarpPursuit.Field;
import dev.voidcraft.application.automation.WarpPursuit.Press;
import dev.voidcraft.application.automation.WarpPursuit.Scanner;
import dev.voidcraft.application.automation.WarpPursuit.Sight;
import dev.voidcraft.application.automation.WarpPursuit.Wake;
import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The follow's rule (ADR-0187 D18): what a PURSUE or ENGAGE ALL Helm seat presses when its target goes to warp, from
 * what her own warp scanner reads and her own drive, and the words it says.
 */
class WarpPursuitTest {

    private static final int HANDLE = 7;

    private static Drive idle(int factor, int top) {
        return drive(Warp.State.IDLE, false, factor, top);
    }

    private static Drive drive(Warp.State state, boolean confirmed, int factor, int top) {
        return new Drive(state, confirmed, factor, top, Warp.Kind.NORMAL, Warp.ChaseJoin.NONE, Warp.Refusal.NONE,
                Warp.Refusal.NONE, Warp.Refusal.NONE);
    }

    private static Sight field(int herFactor, Drive drive) {
        return new Sight(Scanner.READING, Optional.of(new Field(HANDLE, true, herFactor,
                Optional.of(Warp.Kind.NORMAL))), Optional.empty(), drive);
    }

    private static Sight gone(Drive drive) {
        return new Sight(Scanner.READING, Optional.empty(), Optional.empty(), drive);
    }

    private static Optional<Press> step(WarpPursuit follow, Sight sight, boolean seen, long now) {
        return follow.step(sight, true, false, seen, now);
    }

    @Test
    @DisplayName("faster than her: SLIPSTREAM on her field from the Helm seat, and the target is held for it")
    void slipstreamsWhenSheCanBeCaught() {
        WarpPursuit follow = new WarpPursuit();
        assertEquals(Optional.of(new Press(Press.Kind.SLIPSTREAM, HANDLE)), step(follow, field(3, idle(5, 5)),
                true, 100));
        assertEquals(WarpFollowStage.ORDERED, follow.stage());
        assertEquals(WarpFollowMode.SLIPSTREAM, follow.mode());
        assertTrue(follow.holds());
        assertTrue(follow.words().contains("SLIPSTREAM"), follow.words());
    }

    @Test
    @DisplayName("her own factor below her top: raised to the top first, then SLIPSTREAM")
    void raisesHerFactorFirst() {
        WarpPursuit follow = new WarpPursuit();
        assertEquals(Optional.of(new Press(Press.Kind.FACTOR, 5)), step(follow, field(3, idle(2, 5)), true, 100));
        assertEquals(Optional.empty(), step(follow, field(3, idle(5, 5)), true, 101), "one press, then a wait");
        assertEquals(Optional.of(new Press(Press.Kind.SLIPSTREAM, HANDLE)),
                step(follow, field(3, idle(5, 5)), true, 100 + WarpPursuit.PRESS_EVERY_TICKS));
    }

    @Test
    @DisplayName("her warp as fast as ours: INTERCEPT to the end of her lane, and says why not SLIPSTREAM")
    void interceptsWhenSheCannotBeCaught() {
        WarpPursuit follow = new WarpPursuit();
        assertEquals(Optional.of(new Press(Press.Kind.INTERCEPT, HANDLE)), step(follow, field(5, idle(5, 5)),
                true, 100));
        assertEquals(WarpFollowMode.INTERCEPT, follow.mode());
        assertEquals(WarpFollowWhy.NOT_FASTER, follow.why());
        assertTrue(follow.words().contains("as fast as ours"), follow.words());
        assertTrue(follow.words().contains("end of her lane"), follow.words());
    }

    @Test
    @DisplayName("only her departed wake is read: SLIPSTREAM on the wake")
    void followsAWake() {
        WarpPursuit follow = new WarpPursuit();
        Sight wake = new Sight(Scanner.READING, Optional.empty(), Optional.of(new Wake(12, 2, Warp.Kind.NORMAL)),
                idle(4, 4));
        assertEquals(Optional.of(new Press(Press.Kind.SLIPSTREAM, 12)), step(follow, wake, false, 100));
    }

    @Test
    @DisplayName("her lane unread, she is not followed until her departed wake is: then SLIPSTREAM on the wake")
    void anUnreadLaneWaitsForHerWake() {
        WarpPursuit follow = new WarpPursuit();
        Sight noLane = new Sight(Scanner.READING, Optional.of(new Field(HANDLE, false, 0, Optional.empty())),
                Optional.empty(), idle(4, 4));
        assertEquals(Optional.empty(), step(follow, noLane, true, 100));
        assertEquals(WarpFollowWhy.LANE_NOT_READ, follow.why());
        assertFalse(follow.over(), "her wake may yet be read");
        Sight wake = new Sight(Scanner.READING, Optional.empty(), Optional.of(new Wake(12, 2, Warp.Kind.NORMAL)),
                idle(4, 4));
        assertEquals(Optional.of(new Press(Press.Kind.SLIPSTREAM, 12)), step(follow, wake, false, 200));
        assertTrue(follow.holds(), follow.words());
    }

    @Test
    @DisplayName("ready and confirmed, she goes only once she has gone: her field gone and out of her sensors")
    void engagesOnlyOnceSheHasGone() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(3, idle(5, 5)), true, 100);
        Drive ready = drive(Warp.State.READY, true, 5, 5);
        assertEquals(Optional.empty(), step(follow, field(3, ready), true, 200), "her field still forms");
        assertEquals(WarpFollowStage.READY, follow.stage());
        assertTrue(follow.words().contains("when she goes"), follow.words());
        assertEquals(Optional.empty(), step(follow, gone(ready), true, 230), "still held by her sensors");
        assertEquals(Optional.of(new Press(Press.Kind.ENGAGE, 0)), step(follow, gone(ready), false, 260));
    }

    @Test
    @DisplayName("ready but not confirmed: the Helm confirms; with Engineering crewed it waits for their sign-off")
    void confirmsOrWaitsForEngineering() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(3, idle(5, 5)), true, 100);
        Drive unconfirmed = drive(Warp.State.READY, false, 5, 5);
        Optional<Press> press = step(follow, field(3, unconfirmed), true, 200);
        assertEquals(Optional.of(new Press(Press.Kind.CONFIRM, 0)), press);
        follow.refused(press.orElseThrow(), 201);
        Drive answered = new Drive(Warp.State.READY, false, 5, 5, Warp.Kind.NORMAL, Warp.ChaseJoin.NONE,
                Warp.Refusal.NONE, Warp.Refusal.NOT_AUTHORISED, Warp.Refusal.NONE);
        step(follow, field(3, answered), true, 202);
        assertEquals(WarpFollowStage.CONFIRMING, follow.stage());
        assertTrue(follow.holds());
        assertTrue(follow.words().contains("Engineering"), follow.words());
        assertEquals(Optional.of(new Press(Press.Kind.CONFIRM, 0)),
                step(follow, field(3, answered), true, 201 + WarpPursuit.PRESS_EVERY_TICKS), "asked again, no more");
        step(follow, field(3, drive(Warp.State.READY, true, 5, 5)), true, 300);
        assertEquals(WarpFollowStage.READY, follow.stage());
    }

    @Test
    @DisplayName("in warp, in her bubble, then out of warp: held while she is looked for, and done when seen")
    void ridesThroughAndTakesUpThePursuit() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(3, idle(5, 5)), true, 100);
        step(follow, gone(drive(Warp.State.TRANSIT, true, 5, 5)), false, 400);
        assertEquals(WarpFollowStage.IN_WARP, follow.stage());
        Drive inside = new Drive(Warp.State.TRANSIT, true, 5, 5, Warp.Kind.NORMAL, Warp.ChaseJoin.IN_BUBBLE,
                Warp.Refusal.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE);
        step(follow, gone(inside), true, 600);
        assertEquals(WarpFollowStage.IN_HER_BUBBLE, follow.stage());
        step(follow, gone(drive(Warp.State.COOLDOWN, false, 5, 5)), false, 900);
        assertEquals(WarpFollowStage.ARRIVED, follow.stage());
        assertTrue(follow.holds(), "held while she is looked for at the end of her lane");
        step(follow, gone(drive(Warp.State.COOLDOWN, false, 5, 5)), true, 950);
        assertFalse(follow.holds(), "seen again: the pursuit takes her up");
        assertEquals(WarpFollowStage.NONE, follow.stage());
    }

    @Test
    @DisplayName("out of warp and never found: not held any longer, and says so")
    void notFoundAtTheEndOfHerLane() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(5, idle(5, 5)), true, 100);
        step(follow, gone(drive(Warp.State.TRANSIT, true, 5, 5)), false, 400);
        step(follow, gone(drive(Warp.State.COOLDOWN, false, 5, 5)), false, 900);
        step(follow, gone(drive(Warp.State.IDLE, false, 5, 5)), false, 900 + WarpPursuit.ARRIVAL_WAIT_TICKS + 1);
        assertFalse(follow.holds());
        assertEquals(WarpFollowWhy.NOT_FOUND, follow.why());
    }

    @Test
    @DisplayName("a chase that fails in the corridor rides on to the end of her lane, and says why")
    void aFailedChaseRidesOn() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(3, idle(5, 5)), true, 100);
        Drive failed = new Drive(Warp.State.TRANSIT, true, 5, 5, Warp.Kind.NORMAL, Warp.ChaseJoin.FAILED,
                Warp.Refusal.CATCH_TOO_LATE, Warp.Refusal.NONE, Warp.Refusal.NONE);
        step(follow, gone(failed), false, 500);
        assertEquals(WarpFollowStage.IN_WARP, follow.stage());
        assertTrue(follow.holds());
        assertTrue(follow.words().contains(Warp.Refusal.CATCH_TOO_LATE.text()), follow.words());
    }

    @Test
    @DisplayName("refused before anything is pressed: switched off, a Fleet Battle, a lane not read")
    void refusalsBeforeAnyPress() {
        WarpPursuit off = new WarpPursuit();
        assertEquals(Optional.empty(), off.step(field(3, idle(5, 5)), false, false, true, 100));
        assertEquals(WarpFollowWhy.SWITCHED_OFF, off.why());
        assertFalse(off.holds());
        assertTrue(off.words().startsWith("NOT FOLLOWING"), off.words());

        WarpPursuit match = new WarpPursuit();
        assertEquals(Optional.empty(), match.step(field(3, idle(5, 5)), true, true, true, 100));
        assertEquals(WarpFollowWhy.FLEET_BATTLE, match.why());

        WarpPursuit standard = new WarpPursuit();
        Sight noLane = new Sight(Scanner.READING, Optional.of(new Field(HANDLE, false, 0, Optional.empty())),
                Optional.empty(), idle(5, 5));
        assertEquals(Optional.empty(), step(standard, noLane, true, 100));
        assertEquals(WarpFollowWhy.LANE_NOT_READ, standard.why());
        assertTrue(standard.words().contains("capital"), standard.words());
    }

    @Test
    @DisplayName("a drive that cannot charge says so, in the drive's own words")
    void noCharge() {
        WarpPursuit follow = new WarpPursuit();
        Optional<Press> press = step(follow, field(3, idle(5, 5)), true, 100);
        follow.refused(press.orElseThrow(), 101);
        Drive refused = new Drive(Warp.State.IDLE, false, 5, 5, Warp.Kind.NORMAL, Warp.ChaseJoin.NONE,
                Warp.Refusal.NONE, Warp.Refusal.INSUFFICIENT_POWER, Warp.Refusal.NONE);
        step(follow, field(3, refused), true, 102);
        assertFalse(follow.holds());
        assertEquals(WarpFollowWhy.NO_CHARGE, follow.why());
        assertTrue(follow.words().contains(Warp.Refusal.INSUFFICIENT_POWER.text()), follow.words());

        WarpPursuit held = new WarpPursuit();
        held.refused(step(held, field(3, idle(5, 5)), true, 100).orElseThrow(), 101);
        step(held, field(3, new Drive(Warp.State.IDLE, false, 5, 5, Warp.Kind.NORMAL, Warp.ChaseJoin.NONE,
                Warp.Refusal.NONE, Warp.Refusal.POLICY, Warp.Refusal.NONE)), true, 102);
        assertEquals(WarpFollowWhy.FLEET_BATTLE, held.why());
    }

    @Test
    @DisplayName("her field collapses and she is still there: the chase is called off and the drive stood down")
    void sheStayed() {
        WarpPursuit follow = new WarpPursuit();
        step(follow, field(3, idle(5, 5)), true, 100);
        Drive charging = drive(Warp.State.CHARGING, false, 5, 5);
        assertEquals(Optional.empty(), step(follow, gone(charging), true, 150));
        assertEquals(Optional.of(new Press(Press.Kind.CANCEL, 0)),
                step(follow, gone(charging), true, 150 + WarpPursuit.STAYED_TICKS));
        assertEquals(Optional.of(new Press(Press.Kind.ABORT, 0)),
                step(follow, gone(charging), true, 150 + WarpPursuit.STAYED_TICKS + WarpPursuit.PRESS_EVERY_TICKS));
        assertEquals(WarpFollowWhy.SHE_STAYED, follow.why());
        assertFalse(follow.holds());
    }

    @Test
    @DisplayName("a target lost with no warp scanner reading: says nothing aboard could tell where she went")
    void unseenWords() {
        assertEquals(WarpFollowWhy.NO_SCANNER, WarpPursuit.unseen(Scanner.NONE).orElseThrow());
        assertEquals(WarpFollowWhy.SCANNER_UNPOWERED, WarpPursuit.unseen(Scanner.UNPOWERED).orElseThrow());
        assertEquals(Optional.empty(), WarpPursuit.unseen(Scanner.READING));
        assertTrue(WarpFollowWhy.NO_SCANNER.text().contains("no warp scanner"));
    }
}

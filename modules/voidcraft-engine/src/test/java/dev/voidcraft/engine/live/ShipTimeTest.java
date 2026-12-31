package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.engine.body.Activity;
import org.junit.jupiter.api.Test;

class ShipTimeTest {

    @Test
    void eachShipPaysThreeFinishedStepsForOneTickEvenThroughASaveAndWait() {
        ShipTime slow = new ShipTime(30, 0, 75);
        ShipTime fast = slow;
        ShipTime resting = slow;
        long[] completed = {76, 76, 77, 78, 79, 82, 84};
        long[] expected = {30, 30, 30, 31, 31, 32, 33};
        for (int index = 0; index < completed.length; index++) {
            slow = slow.next(Activity.AWAKE, completed[index]);
            assertEquals(expected[index], slow.tick());
            slow = new ShipTime(slow.tick(), slow.remainder(), slow.finished());
            fast = fast.next(Activity.AWAKE, fast.finished() + 3);
            resting = resting.next(Activity.RESTING, resting.finished());
            assertEquals(31 + index, fast.tick());
            assertEquals(fast.tick(), resting.tick());
        }
    }

    @Test
    void startingToCoastOrSleepDoesNotDiscardPartOfACrashTick() {
        ShipTime partial = new ShipTime(90, 2, 270);
        for (Activity idle : new Activity[] {Activity.RESTING, Activity.COASTING}) {
            ShipTime parked = partial.next(idle, 273);
            assertEquals(new ShipTime(91, 2, 273), parked);
            assertEquals(new ShipTime(92, 0, 274), parked.next(Activity.AWAKE, 274));
        }
    }

    @Test
    void aDifferentIncarnationMustStartWithItsOwnClock() {
        ShipTime old = new ShipTime(90, 2, 270);
        assertThrows(IllegalArgumentException.class, () -> old.next(Activity.AWAKE, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShipTime(91, 3, 273));
        assertThrows(IllegalArgumentException.class, () -> new ShipTime(-1, 0, 273));
    }
}

package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.gravity.PlacedFeet.Step;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Somebody logs in aboard a ship under way: the server's word comes first, then she does, then her deck. */
class PlacedFeetTest {

    private static final long SHIP = 7;
    private static final ModelPoint FEET = new ModelPoint(-28_669_956.5, 129, 12_290_047.5);

    private final PlacedFeet placed = new PlacedFeet();

    @Test
    void theyWaitForHerAndForHerDeckBeforeTheyStandOnIt() {
        placed.put(SHIP, FEET);
        assertEquals(Step.WAIT, placed.step(SHIP, false, false), "nothing of her is here yet");
        assertEquals(Step.CARRY, placed.step(SHIP, true, false), "she is here and flies on, her deck is not here");
        assertEquals(Optional.of(FEET), placed.on(SHIP), "the place is kept meanwhile");
        assertEquals(Step.BOARD, placed.step(SHIP, true, true));
    }

    @Test
    void nobodyWaitsWhoWasPutNowhere() {
        assertEquals(Step.NONE, placed.step(SHIP, false, false));
        placed.put(SHIP + 1, FEET);
        assertEquals(Step.NONE, placed.step(SHIP, true, true), "on another ship");
        placed.put(SHIP, FEET);
        placed.forget();
        assertEquals(Step.NONE, placed.step(SHIP, true, true));
    }
}

package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.BreachRole;
import dev.voidcraft.model.warp.Warp.BreachStage;
import org.junit.jupiter.api.Test;

/** The Warp camera only watches, so a pilot who has broken into her bubble is told that the Helm answers again. */
class WarpHelmPromptTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long OPENED = 30 * SECOND;
    private static final long TEAR = 40 * SECOND;
    private static final long FREE = 53 * SECOND;

    private final WarpHelmFree helm = new WarpHelmFree();

    private boolean shown(long now) {
        return WarpHelmPrompt.shown(helm.since(), OPENED, now);
    }

    private static Warp.Breach freed() {
        return new Warp.Breach(BreachStage.FREE, BreachRole.CHASER, 41, 9, 0, 0, 0, 0);
    }

    @Test
    void nothingIsSaidOfTheHelmUntilTheServerLetsHerGo() {
        assertFalse(shown(OPENED + SECOND), "she never broke in");
        helm.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), TEAR);
        assertFalse(shown(TEAR + 600 * SECOND), "a slow server leads her longer, and that is no news");
    }

    @Test
    void itIsSaidOnceSheIsLetGoAndForLongEnoughToRead() {
        helm.told(freed(), FREE);
        assertTrue(shown(FREE));
        assertTrue(shown(FREE + WarpHelmPrompt.READ - 1));
        assertFalse(shown(FREE + WarpHelmPrompt.READ));
    }

    @Test
    void itIsSaidAgainToAPilotWhoOpensTheViewLater() {
        helm.told(freed(), FREE);
        long later = FREE + 300 * SECOND;
        assertTrue(WarpHelmPrompt.shown(helm.since(), later, later + SECOND));
        assertFalse(WarpHelmPrompt.shown(helm.since(), later, later + WarpHelmPrompt.OPENED + 1));
    }

    @Test
    void itIsForgottenWhenTheTripIsOver() {
        helm.told(freed(), FREE);
        helm.clear();
        assertFalse(shown(FREE + SECOND));
    }
}

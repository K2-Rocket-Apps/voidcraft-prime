package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** A console makes way for the view from outside and comes back after it; none is left open with no screen. */
class ConsoleAsideTest {

    private static final class Client implements ConsoleAside.Hands<String, String> {
        private String menu = "helm menu";
        private String screen = "warp panel";
        private int left;

        @Override
        public String menu() {
            return menu;
        }

        @Override
        public String screen() {
            return screen;
        }

        @Override
        public void show(String up) {
            screen = up;
        }

        @Override
        public void leave() {
            left++;
            menu = "own";
            screen = null;
        }
    }

    private final Client client = new Client();
    private final ConsoleAside<String, String> aside = new ConsoleAside<>();

    @Test
    void thePilotIsAtTheSameConsoleAgainAfterWatching() {
        aside.put(client);
        assertNull(client.screen, "nothing in front of the picture");
        aside.tick(client, true);
        assertNull(client.screen);
        aside.tick(client, false);
        assertEquals("warp panel", client.screen);
        assertEquals(0, client.left, "the server never heard of it");

        client.screen = null;
        aside.tick(client, false);
        assertNull(client.screen, "once only: closed by the player it stays closed");
    }

    @Test
    void itWaitsForAnotherScreenToClose() {
        aside.put(client);
        client.screen = "pause";
        aside.tick(client, false);
        assertEquals("pause", client.screen);
        client.screen = null;
        aside.tick(client, false);
        assertEquals("warp panel", client.screen);
    }

    @Test
    void oneHurtIsNotPutBackBehindItAndItIsClosedOnTheServerToo() {
        aside.put(client);
        aside.giveUp();
        aside.tick(client, false);
        assertNull(client.screen);
        assertEquals(1, client.left);
        aside.tick(client, false);
        assertEquals(1, client.left);
    }

    @Test
    void onlyOneStillAboardAndUnhurtIsPutBack() {
        for (WarpCameraKeeper.Close why : WarpCameraKeeper.Close.values()) {
            assertEquals(why == WarpCameraKeeper.Close.KEY || why == WarpCameraKeeper.Close.TRIP_OVER,
                    why.backToConsole(), why.name());
        }
    }

    @Test
    void aConsoleTheServerClosedMeanwhileDoesNotComeBack() {
        aside.put(client);
        client.menu = "own";
        aside.tick(client, false);
        assertNull(client.screen);
        client.menu = "helm menu";
        aside.tick(client, false);
        assertNull(client.screen);
        assertEquals(0, client.left);
    }

    @Test
    void withNoScreenUpThereIsNothingToGiveBack() {
        client.screen = null;
        aside.put(client);
        aside.giveUp();
        aside.tick(client, false);
        assertNull(client.screen);
        assertEquals(0, client.left);
    }
}

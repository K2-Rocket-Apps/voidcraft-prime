package dev.voidcraft.adapter.fabric.client.warp;

/**
 * The console a player was at when they opened a view from outside. Its screen makes way for the picture and comes back
 * when the view closes, so that the pilot who watched her charge is at the Helm again for ENGAGE.
 *
 * <p>The screen used to be taken down alone, and the server still had the console open: opened again by hand, the
 * server closed the old one over the new and the pilot sat at a console that took no order (the owner's chase of
 * 1 January 2027). Here a console that is not given back is closed, and nothing is left half open.
 *
 * <p>Pure; the render thread's.
 *
 * @param <M> what the server has open for the player
 * @param <S> a screen
 */
final class ConsoleAside<M, S> {

    /** What the client has up, and how to change it. */
    interface Hands<M, S> {
        /** @return what the server has open for the player, as this client knows it */
        M menu();

        /** @return the screen that is up, or null */
        S screen();

        /** @param screen the screen to put up, or null for none */
        void show(S screen);

        /** Closes what the server has open. */
        void leave();
    }

    private S screen;
    private M menu;
    private boolean leaves;

    /**
     * Takes down the screen that is up, for a view that has just opened.
     *
     * @param hands the client
     */
    void put(Hands<M, S> hands) {
        S up = hands.screen();
        if (up == null) {
            return;
        }
        screen = up;
        menu = hands.menu();
        leaves = false;
        hands.show(null);
    }

    /** The player was hurt or is no longer aboard: they are not put back behind a console, it is closed. */
    void giveUp() {
        leaves = screen != null;
    }

    /** The world it was in is gone. */
    void forget() {
        screen = null;
        menu = null;
        leaves = false;
    }

    /**
     * Once a tick: gives the console back as soon as nothing is watched and no other screen is up.
     *
     * @param hands the client
     * @param watching whether a view from outside is still open
     */
    void tick(Hands<M, S> hands, boolean watching) {
        if (screen == null || watching) {
            return;
        }
        if (hands.menu() != menu) {
            // The server closed it, or they are at another one.
            forget();
        } else if (leaves) {
            forget();
            hands.leave();
        } else if (hands.screen() == null) {
            S back = screen;
            forget();
            hands.show(back);
        }
    }
}

package dev.voidcraft.adapter.fabric.client.gamepad;

/** A screen with tabs, which the bumpers turn, and leaves within a tab, which the triggers turn. */
interface PadPages {
    void tab(int by);

    void leaf(int by);
}

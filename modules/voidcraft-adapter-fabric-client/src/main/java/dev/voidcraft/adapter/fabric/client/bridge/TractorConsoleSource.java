package dev.voidcraft.adapter.fabric.client.bridge;

import java.util.OptionalInt;
import java.util.OptionalLong;

/** Where the Tractor console gets what it shows, and who it tells what the seat wants. */
interface TractorConsoleSource {

    /**
     * What the ship reports now.
     *
     * @param group the number of the group the seat picked, for which keys do something and which are lit
     * @param emitter the number of the emitter it picked
     */
    TractorConsoleView view(OptionalInt group, OptionalInt emitter);

    /** Sends an order. @param view the view it was given on */
    void order(TractorConsoleDesk.Order order, TractorConsoleView view);

    /** @return the ship the console is aboard */
    OptionalLong ship();

    /** @return the ship the picked group holds or is about to, as this client knows her */
    OptionalLong target(TractorConsoleView view);
}

package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.adapter.fabric.bridge.ConsoleMenu;
import dev.voidcraft.model.drone.DroneConsoleReport;
import java.util.Optional;

/** A menu-local copy on each side. Closing or changing the menu discards the previous ship's report. */
public interface DroneConsoleSeat extends ConsoleMenu {
    State drones();

    final class State {
        public Optional<DroneConsoleReport> report = Optional.empty();
        public String feedback = "";
        public boolean initialized;
        public int selectedNavigationSlot = -1;
        long selectedNavigationShip;
        long lastDetailRequest = Long.MIN_VALUE;
        long lastRequest = Long.MIN_VALUE;
        long lastPublished = Long.MIN_VALUE;
        String sentFeedback = "";
    }
}

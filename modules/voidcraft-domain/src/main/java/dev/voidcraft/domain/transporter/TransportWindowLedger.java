package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Every open transport window (ADR-0156, plan section 12.3): one shield region of one ship stood down until a tick, for
 * transports of that ship or a friendly one. The shield itself is really down for the window, so fire passes; a
 * hostile transport is still refused across it by {@link ShieldPathEvaluator}.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportWindowLedger {

    /**
     * One window.
     *
     * @param ship the ship whose region is down
     * @param region the region
     * @param opensTick when it opened
     * @param closesTick when it closes
     */
    public record Window(ShipKey ship, ShieldRegion region, long opensTick, long closesTick) {

        public Window {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(region, "region");
            if (closesTick <= opensTick) {
                throw new IllegalArgumentException("a window closes after it opens");
            }
        }
    }

    private final Map<ShipKey, Map<ShieldRegion, Window>> open = new HashMap<>();

    /**
     * Opens (or extends) a window.
     *
     * @param window the window
     */
    public void open(Window window) {
        Objects.requireNonNull(window, "window");
        open.computeIfAbsent(window.ship(), key -> new EnumMap<>(ShieldRegion.class)).merge(window.region(), window,
                (old, fresh) -> fresh.closesTick() > old.closesTick() ? fresh : old);
    }

    /**
     * @param ship a ship
     * @param region one of her regions
     * @param tick the tick now
     * @return whether that region is in an open window
     */
    public boolean isOpen(ShipKey ship, ShieldRegion region, long tick) {
        Window window = open.getOrDefault(ship, Map.of()).get(region);
        return window != null && tick < window.closesTick();
    }

    /**
     * Takes every window that has closed by now out of the ledger.
     *
     * @param tick the tick now
     * @return the windows to raise again
     */
    public List<Window> closeDue(long tick) {
        List<Window> due = new ArrayList<>();
        open.values().forEach(regions -> regions.values().removeIf(window -> {
            if (tick >= window.closesTick()) {
                due.add(window);
                return true;
            }
            return false;
        }));
        open.values().removeIf(Map::isEmpty);
        return due;
    }

    /**
     * @param ship a ship
     * @return her open windows
     */
    public List<Window> windowsOf(ShipKey ship) {
        return List.copyOf(open.getOrDefault(ship, Map.of()).values());
    }

    /**
     * Forgets a retired ship's windows.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        open.remove(ship);
    }
}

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
    public record Window(ShipKey ship, ShieldRegion region, long opensTick, long closesTick,
            java.util.Optional<Binding> boundTo) {

        public Window {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(boundTo, "boundTo");
            if (closesTick <= opensTick) {
                throw new IllegalArgumentException("a window closes after it opens");
            }
        }

        /**
         * A window opened from Tactical, bound to no transport.
         *
         * @param ship the ship whose region is down
         * @param region the region
         * @param opensTick when it opened
         * @param closesTick when it closes
         */
        public Window(ShipKey ship, ShieldRegion region, long opensTick, long closesTick) {
            this(ship, region, opensTick, closesTick, java.util.Optional.empty());
        }
    }

    /**
     * The installation a window was opened for (plan section 12.3, D-07): it closes early when that transport ends.
     *
     * @param requester the installation's ship
     * @param core its core
     */
    public record Binding(ShipKey requester, dev.voidcraft.model.component.ComponentKey core) {

        public Binding {
            Objects.requireNonNull(requester, "requester");
            Objects.requireNonNull(core, "core");
        }
    }

    /**
     * @param ship the ship at this seat
     * @param region the requested region
     * @return the window to raise, empty for a stale key or a window managed by a transport
     */
    public java.util.Optional<Window> closeManual(ShipKey ship, ShieldRegion region) {
        Window window = open.getOrDefault(ship, Map.of()).get(region);
        if (window == null || window.boundTo().isPresent() || !closeNow(window)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(window);
    }

    /**
     * Takes one window out of the ledger now, its transport over.
     *
     * @param window the window
     * @return whether it was open
     */
    public boolean closeNow(Window window) {
        Map<ShieldRegion, Window> regions = open.get(window.ship());
        if (regions == null || !window.equals(regions.get(window.region()))) {
            return false;
        }
        regions.remove(window.region());
        energized.remove(window);
        if (regions.isEmpty()) {
            open.remove(window.ship());
        }
        return true;
    }

    /**
     * Takes out of the ledger, before their time, the windows whose transport has ended (plan section 12.3: "Windows
     * close early when the operation completes or aborts"): its installation has nothing chosen, its operation is
     * CANCELLED or COMPLETED, or its sequence was energized and has left it. A window bound to no transport is left.
     *
     * @param stageOf the stage of an installation's operation, empty when it has nothing chosen
     * @return the windows to raise again
     */
    public List<Window> closeEnded(
            java.util.function.BiFunction<ShipKey, dev.voidcraft.model.component.ComponentKey,
                    java.util.Optional<dev.voidcraft.model.transporter.TransportStage>> stageOf) {
        List<Window> ended = new ArrayList<>();
        for (Window window : all()) {
            if (window.boundTo().isEmpty()) {
                continue;
            }
            Binding binding = window.boundTo().get();
            java.util.Optional<dev.voidcraft.model.transporter.TransportStage> stage =
                    stageOf.apply(binding.requester(), binding.core());
            boolean inSequence = stage.filter(TransportWindowLedger::inSequence).isPresent();
            if (inSequence) {
                energized.add(window);
            }
            boolean over = stage.isEmpty() || stage.get() == dev.voidcraft.model.transporter.TransportStage.CANCELLED
                    || stage.get() == dev.voidcraft.model.transporter.TransportStage.COMPLETED
                    || !inSequence && energized.contains(window);
            if (over && closeNow(window)) {
                ended.add(window);
            }
        }
        energized.retainAll(all());
        return ended;
    }

    private static boolean inSequence(dev.voidcraft.model.transporter.TransportStage stage) {
        return switch (stage) {
            case ENERGIZING, DEMATERIALIZING, COMMIT, MATERIALIZING, COMPLETING -> true;
            default -> false;
        };
    }

    /** @return every open window */
    public List<Window> all() {
        List<Window> every = new ArrayList<>();
        open.values().forEach(regions -> every.addAll(regions.values()));
        return every;
    }

    private final Map<ShipKey, Map<ShieldRegion, Window>> open = new HashMap<>();
    /** The bound windows whose transport has been seen in its sequence. */
    private final java.util.Set<Window> energized = new java.util.HashSet<>();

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
        energized.removeAll(due);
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
        energized.removeIf(window -> window.ship().equals(ship));
    }
}

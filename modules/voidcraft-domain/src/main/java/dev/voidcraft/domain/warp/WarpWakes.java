package dev.voidcraft.domain.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpScannerClasses;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * ADR-0186 (the master plan's B3): the wakes ships leave where they went to warp and where they came out of it. A
 * supercapital warp scanner reads a wake for 15 minutes and a strategic one for 30
 * ({@link WarpScannerClasses#wakeLifeTicks}); a Riptide wake fades in a quarter of that and is read from half as far.
 * No smaller class reads one.
 *
 * <p>Bounded: at most {@value #MAX_PER_SYSTEM} wakes in one system and {@value #MAX_WAKES} on the server, the oldest
 * going first. Kept in memory only: a restart clears every wake. Whether a ship's stealth hides her wake from a crew is
 * decided by whoever sends it, as for her field.
 */
public final class WarpWakes {

    /** The most wakes kept on the server. */
    public static final int MAX_WAKES = 256;
    /** The most wakes kept in one system. */
    public static final int MAX_PER_SYSTEM = 32;

    /** Which end of her lane a wake marks. */
    public enum End {
        /** Where she went to warp: it names where she was going. */
        DEPARTED,
        /** Where she came out: it names where she came from. */
        ARRIVED
    }

    /**
     * One wake.
     *
     * @param ship the ship that left it; never sent, a reading ship is told a handle of her own
     * @param end which end of the lane it marks
     * @param at where it lies
     * @param leg the lane she flew
     * @param tick the warp clock when it was left
     * @param kind her drive
     * @param factor the factor she flew
     */
    public record Wake(ShipKey ship, End end, WorldPoint at, WarpLeg leg, long tick, Warp.Kind kind, int factor) {
        public Wake {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(end, "end");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(leg, "leg");
            Objects.requireNonNull(kind, "kind");
        }

        /** @return the system the wake lies in: the one she left, or the one she came to */
        public CelestialKey system() {
            return end == End.DEPARTED ? leg.from() : leg.to();
        }
    }

    private final Deque<Wake> wakes = new ArrayDeque<>();

    /**
     * Keeps a wake, letting the oldest of its system go past {@value #MAX_PER_SYSTEM} and the oldest of all past
     * {@value #MAX_WAKES}.
     *
     * @param wake the wake she left
     */
    public void left(Wake wake) {
        Objects.requireNonNull(wake, "wake");
        CelestialKey system = wake.system();
        int inSystem = 0;
        for (Wake each : wakes) {
            if (each.system().equals(system)) {
                inSystem++;
            }
        }
        if (inSystem >= MAX_PER_SYSTEM) {
            for (Iterator<Wake> it = wakes.iterator(); it.hasNext();) {
                if (it.next().system().equals(system)) {
                    it.remove();
                    break;
                }
            }
        }
        if (wakes.size() >= MAX_WAKES) {
            wakes.removeFirst();
        }
        wakes.addLast(wake);
    }

    /**
     * @param from where the reading scanner is
     * @param scanner its class
     * @param now the warp clock
     * @return the wakes it reads, nearest first
     */
    public List<Wake> readable(WorldPoint from, ComponentGrade scanner, long now) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(scanner, "scanner");
        List<Wake> read = new ArrayList<>();
        for (Wake wake : wakes) {
            long life = WarpScannerClasses.wakeLifeTicks(scanner, wake.kind());
            long range = WarpScannerClasses.rangeMetres(scanner, wake.kind());
            if (life > 0 && now - wake.tick() < life && now >= wake.tick() && distance(from, wake.at()) <= range) {
                read.add(wake);
            }
        }
        read.sort(Comparator.comparingDouble((Wake wake) -> distance(from, wake.at()))
                .thenComparingLong(wake -> wake.ship().value()));
        return read;
    }

    /**
     * Lets go of every wake no class still reads.
     *
     * @param now the warp clock
     */
    public void forget(long now) {
        long longest = WarpScannerClasses.wakeLifeTicks(ComponentGrade.STRATEGIC);
        wakes.removeIf(wake -> now - wake.tick() >= longest);
    }

    /** @return how many wakes are kept */
    public int size() {
        return wakes.size();
    }

    static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}

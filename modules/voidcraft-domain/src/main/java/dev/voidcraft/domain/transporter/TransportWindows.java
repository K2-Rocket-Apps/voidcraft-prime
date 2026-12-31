package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldRaiseGate;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.transporter.TransportStage;
import java.util.Objects;
import java.util.Optional;

/**
 * Opens and closes transport windows (ADR-0156, plan section 12.3) on the real shields: a window stands one region down
 * through {@link ShieldPowerSystem#setRegionEnabled}, and at its closing tick raises it again, unless ADR-0148's
 * stealth field holds the raise (its recovery raises the shields itself). A window never outlives 200 ticks.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportWindows {

    private final ShieldPowerSystem shields;
    private final ShieldRaiseGate raiseGate;
    private final ShipDirectory directory;
    private final TransportWindowLedger ledger;

    /**
     * @param shields the shield power system
     * @param raiseGate the stealth field's hold on a raise
     * @param directory the live ships
     * @param ledger the open windows
     */
    public TransportWindows(ShieldPowerSystem shields, ShieldRaiseGate raiseGate, ShipDirectory directory,
            TransportWindowLedger ledger) {
        this.shields = Objects.requireNonNull(shields, "shields");
        this.raiseGate = Objects.requireNonNull(raiseGate, "raiseGate");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    /**
     * Stands a region down for a window.
     *
     * @param ship the ship
     * @param region the region
     * @param durationTicks how long, 1 to 200
     * @param tick the tick now
     * @return the shield's answer
     */
    public ShieldResult<Boolean> open(ShipHandle ship, ShieldRegion region, int durationTicks, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (durationTicks < 1 || durationTicks > 200) {
            throw new IllegalArgumentException("a window lasts 1..200 ticks, got " + durationTicks);
        }
        ShieldResult<Boolean> lowered = shields.setRegionEnabled(ShieldCommandOrigin.SERVER, ship, region, false);
        if (lowered.isAvailable()) {
            ledger.open(new TransportWindowLedger.Window(ship.ship(), region, tick, tick + durationTicks));
        }
        return lowered;
    }

    /**
     * Stands a region down for a window opened for one installation's transport (plan section 12.3, D-07): it closes
     * early when that transport ends ({@link #closeEnded}).
     *
     * @param ship the ship whose region it is
     * @param region the region
     * @param durationTicks how long at most, 1 to 200
     * @param tick the tick now
     * @param requester the requesting installation's ship
     * @param core its core
     * @return the shield's answer
     */
    public ShieldResult<Boolean> openFor(ShipHandle ship, ShieldRegion region, int durationTicks, long tick,
            ShipKey requester, ComponentKey core) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (durationTicks < 1 || durationTicks > 200) {
            throw new IllegalArgumentException("a window lasts 1..200 ticks, got " + durationTicks);
        }
        ShieldResult<Boolean> lowered = shields.setRegionEnabled(ShieldCommandOrigin.SERVER, ship, region, false);
        if (lowered.isAvailable()) {
            ledger.open(new TransportWindowLedger.Window(ship.ship(), region, tick, tick + durationTicks,
                    Optional.of(new TransportWindowLedger.Binding(requester, core))));
        }
        return lowered;
    }

    /**
     * Closes, before their time, the windows whose transport has ended (plan section 12.3: "Windows close early when
     * the operation completes or aborts"), as {@link TransportWindowLedger#closeEnded} decides, and raises them.
     *
     * @param stageOf the stage of an installation's operation, empty when it has nothing chosen
     * @param tick the tick now
     */
    public void closeEnded(java.util.function.BiFunction<ShipKey, ComponentKey, Optional<TransportStage>> stageOf,
            long tick) {
        for (TransportWindowLedger.Window window : ledger.closeEnded(stageOf)) {
            raise(window);
        }
    }

    /**
     * Ends a manual window through the same raise gate as a timeout.
     *
     * @param ship the admitted ship
     * @param region the selected shield region
     */
    public void closeManual(ShipHandle ship, ShieldRegion region) {
        ledger.closeManual(ship.ship(), region).ifPresent(this::raise);
    }

    private void raise(TransportWindowLedger.Window window) {
        if (raiseGate.deferRaise(window.ship())) {
            return;
        }
        ShipResult<ShipHandle> ship = directory.resolve(window.ship());
        if (ship.isAvailable()) {
            shields.setRegionEnabled(ShieldCommandOrigin.SERVER, ship.orElseThrow(), window.region(), true);
        }
    }

    /**
     * Raises every region whose window has closed by now.
     *
     * @param tick the tick now
     */
    public void close(long tick) {
        for (TransportWindowLedger.Window window : ledger.closeDue(tick)) {
            raise(window);
        }
    }

    /** @return the open windows */
    public TransportWindowLedger ledger() {
        return ledger;
    }
}

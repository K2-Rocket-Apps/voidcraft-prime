package dev.voidcraft.adapter.fabric.seat;

import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;

/** One latest input per rider, fenced by the server's lease id, with a fighter heartbeat deadline. */
final class SeatInputState {

    static final int EXPIRY_TICKS = 10;
    private static final SeatCommand.FlightStick SAFE = new SeatCommand.FlightStick(
            SeatCommand.Stick.CENTRED, true, true, false);

    private Optional<SeatCommand> pending = Optional.empty();
    private long lease;
    private long lastInputTick;
    private boolean fighterActive;

    void offer(SeatCommand command, long tick, long leaseId) {
        if (!(command instanceof SeatCommand.Stick) && !(command instanceof SeatCommand.FlightStick)) {
            throw new IllegalArgumentException("only stick input is coalesced");
        }
        if (leaseId <= 0) {
            clear();
            return;
        }
        if (lease != leaseId) {
            clear();
            lease = leaseId;
        }
        pending = Optional.of(command);
        lastInputTick = tick;
        // Until the pending state drains, a previous nonzero intent may still be live in Helm.
        fighterActive |= activeFighter(command);
    }

    Optional<SeatCommand> poll(long tick, long leaseId) {
        if (leaseId <= 0 || lease != leaseId) {
            clear();
            return Optional.empty();
        }
        if (fighterActive && (tick < lastInputTick || tick - lastInputTick >= EXPIRY_TICKS)) {
            pending = Optional.of(SAFE);
            fighterActive = false;
        }
        Optional<SeatCommand> result = pending;
        pending = Optional.empty();
        result.ifPresent(command -> fighterActive = activeFighter(command));
        return result;
    }

    /** Stop a held fighter before a new explicit maneuver/nav command, even if that command is refused. */
    Optional<SeatCommand.FlightStick> cancel() {
        boolean stop = fighterActive;
        clear();
        return stop ? Optional.of(SAFE) : Optional.empty();
    }

    /** Computer flight orders replace the stick; throttle and unrelated tools retain manual control. */
    Optional<SeatCommand.FlightStick> beforeComputerCommand(StationCommandKind kind) {
        return kind.equals(StationCommandKinds.HELM_SET_INTENT) || kind.equals(StationCommandKinds.NAV_SET_AUTOPILOT)
                ? cancel() : Optional.empty();
    }

    /** An already-held Take is a station no-op and must not disarm its held input deadline. */
    void prepareTake(long leaseId) {
        if (leaseId <= 0 || lease != leaseId) {
            clear();
        }
    }

    private static boolean activeFighter(SeatCommand command) {
        return command instanceof SeatCommand.FlightStick flight
                && (flight.brake() || !flight.stick().equals(SeatCommand.Stick.CENTRED));
    }

    void clear() {
        pending = Optional.empty();
        fighterActive = false;
        lease = 0;
        lastInputTick = 0;
    }
}

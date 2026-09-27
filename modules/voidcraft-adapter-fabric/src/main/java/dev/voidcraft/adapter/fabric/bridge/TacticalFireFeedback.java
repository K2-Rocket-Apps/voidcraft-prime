package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.time.TickStamp;

/**
 * Where a Tactical console reports the presses it answered itself, so the seat's fire-result
 * channel carries them beside the pipeline's own answers (ADR-0067).
 *
 * <p>Two answers never reach the station pipeline's drain: a press the console refuses before
 * submitting anything (no mount, nothing designated), and one the pipeline's submit refuses at
 * stages 0 to 3. Both used to go to the action bar — which an open console screen covers — as a
 * raw enum name. The composition root implements this; the console decides nothing through it.
 */
public interface TacticalFireFeedback {

    /**
     * The console refused a press before submitting anything.
     *
     * @param session the pressing seat
     * @param ship the seat's ship
     * @param mount which key
     * @param refusal why
     * @param tick the tick
     */
    void pressRefused(SessionKey session, ShipKey ship, FireMount mount, FireRefusal refusal, TickStamp tick);

    /**
     * The station pipeline's submit refused a press.
     *
     * @param session the pressing seat
     * @param sequence the press's command sequence
     * @param ship the seat's ship
     * @param mount which key
     * @param code the pipeline's reason
     * @param tick the tick
     */
    void submitRejected(
            SessionKey session, long sequence, ShipKey ship, FireMount mount, StationFaultCode code, TickStamp tick);
}

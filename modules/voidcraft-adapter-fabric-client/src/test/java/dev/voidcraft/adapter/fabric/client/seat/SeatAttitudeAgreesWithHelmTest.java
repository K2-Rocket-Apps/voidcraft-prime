package dev.voidcraft.adapter.fabric.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.seat.SeatService;
import dev.voidcraft.client.seat.StickComposer;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.Test;

/**
 * Every attitude key on the seat turns the ship the way the Helm console's key of the same name does: the seat's held
 * key, composed and sent, becomes the Helm intent whose rotation has the console preset's sign on the same axis. The
 * solo shuttle smoke found the seat's pitch keys the wrong way round; this is the check that would have caught it.
 */
class SeatAttitudeAgreesWithHelmTest {

    private static HelmIntent seat(boolean pitchUp, boolean pitchDown, boolean yawLeft, boolean yawRight,
            boolean rollLeft, boolean rollRight) {
        // The seat's own layout: S pulls the bow up, W pushes it down, A/D yaw, Q/E roll (ADR-0129 Amendment 1).
        int[] axes = StickComposer.compose(StickComposer.Keys.seat(pitchDown, pitchUp, yawLeft, yawRight, rollLeft,
                rollRight, false, false, new boolean[7]));
        return SeatService.intentOf(new SeatCommand.Stick(axes[0], axes[1], axes[2], axes[3], axes[4], axes[5]));
    }

    private static ModelVector console(int button) {
        return HelmManeuvers.forButton(button).orElseThrow().rotation();
    }

    private static void sameTurn(ModelVector console, HelmIntent seat, String key) {
        ModelVector turn = seat.rotation();
        assertEquals(Math.signum(console.x()), Math.signum(turn.x()), key + ": pitch");
        assertEquals(Math.signum(console.y()), Math.signum(turn.y()), key + ": yaw");
        assertEquals(Math.signum(console.z()), Math.signum(turn.z()), key + ": roll");
    }

    @Test
    void pitchUpAndDown() {
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE), seat(true, false, false, false, false,
                false), "pitch up");
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE + 1), seat(false, true, false, false,
                false, false), "pitch down");
    }

    @Test
    void rollLeftAndRight() {
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE + 2), seat(false, false, false, false,
                true, false), "roll left");
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE + 3), seat(false, false, false, false,
                false, true), "roll right");
    }

    @Test
    void yawLeftAndRight() {
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 7), seat(false, false, true, false, false,
                false), "yaw left");
        sameTurn(console(BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 6), seat(false, false, false, true, false,
                false), "yaw right");
    }
}

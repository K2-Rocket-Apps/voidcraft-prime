package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.adapter.fabric.seat.SeatService;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.gamepad.Pad;
import dev.voidcraft.client.gamepad.Profile;
import dev.voidcraft.contract.seat.SeatCommand;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GamepadTest {
    @Test
    void boundsNoiseAndClipsBothEndsBeforeCurving() {
        var linear = new Tune(.2, .2, 1, false, Curve.LINEAR);
        assertEquals(0, linear.apply(-.19));
        assertEquals(0, linear.apply(Double.NaN));
        assertEquals(-1, linear.apply(-.81));
        assertEquals(.5, linear.apply(.5), 1e-6);
        assertEquals(-.75, new Tune(.2, .2, 1.5, true, Curve.LINEAR).apply(.5), 1e-6);
        assertTrue(Curve.SMOOTH.shape(.25) < .25);
        assertTrue(Curve.AGGRESSIVE.shape(.25) > .25);
    }

    @Test
    void signedAxesReachActualHelmAndCruiseClearsOnStop() {
        Profile profile = new Profile();
        var helm = new Pad();
        var pad = new Sample(1 << 5, -1, -1, 1, -1, 0, 1);
        var flight = helm.flight(pad, profile);
        assertEquals(new SeatCommand.Stick(-127, 127, 127, -127, 127, -127), flight);
        var intent = SeatService.intentOf(flight);
        assertEquals(-1, intent.translation().x());
        assertEquals(1, intent.rotation().y());
        assertEquals(SeatCommand.Stick.CENTRED, helm.flight(Sample.IDLE, profile));
        profile.cruise = true;
        var reverse = new Sample(0, 0, 0, 0, 0, 1, 0);
        helm.flight(reverse, profile);
        assertTrue(helm.flight(Sample.IDLE, profile).translateZ() < 0);
        helm.clear();
        assertEquals(SeatCommand.Stick.CENTRED, helm.flight(Sample.IDLE, profile));
        profile.look = true;
        assertEquals(0, helm.flight(pad, profile).roll());
    }

    @Test
    void focusPrefersAlignedControlAndWrapsWithoutSkippingTheLastRow() {
        var items = List.of(new Focus(0, 0, 20, 10), new Focus(35, 0, 20, 10),
                new Focus(0, 12, 20, 10), new Focus(35, 12, 20, 10));
        assertEquals(1, Focus.next(items, 0, 1, 0));
        assertEquals(3, Focus.next(items, 1, 0, 1));
        assertEquals(2, Focus.next(items, 3, -1, 0));
        assertEquals(0, Focus.next(items, 2, 0, 1));
        assertEquals(-1, Focus.next(List.of(), 0, 0, 1));
    }

    @Test
    void promptsFollowDeviceAndRebindingsAreLocalAndRecoverable(@TempDir Path dir) throws Exception {
        var profile = new Profile();
        assertEquals("Enter", profile.hint(null, Action.ACCEPT, "Enter"));
        assertEquals("A", profile.hint(Layout.XBOX, Action.ACCEPT, "Enter"));
        assertEquals("×", profile.hint(Layout.PS, Action.ACCEPT, "Enter"));
        assertEquals("B", profile.hint(Layout.SWITCH, Action.ACCEPT, "Enter"));
        assertEquals(Layout.PS, Layout.detect("Wireless Controller", "PS4 Controller"));
        profile.bind(Action.ACCEPT, 1);
        assertEquals(0, profile.button(Action.BACK));
        profile.tunes[0] = new Tune(.12, .1, 1.2, true, Curve.SMOOTH);
        profile.cruise = true;
        Path file = dir.resolve("pilot.properties");
        profile.save(file);
        var loaded = Profile.load(file);
        assertEquals("B", loaded.hint(Layout.XBOX, Action.ACCEPT, "Enter"));
        assertEquals(profile.tunes[0], loaded.tunes[0]);
        assertTrue(loaded.cruise);
        assertFalse(Profile.load(dir.resolve("other.properties")).cruise);
        Files.writeString(file, "button.ACCEPT=123456");
        assertEquals(0, Profile.load(file).button(Action.ACCEPT));
    }

    @Test
    void heldControlsCannotCrossMenusOrHotPlug() {
        var pad = new Pad();
        var held = new Sample(1, 1, 0, 0, 0, 0, 0);
        assertFalse(pad.update(1, held, "seat"));
        assertFalse(pad.update(1, Sample.IDLE, "seat"));
        assertTrue(pad.update(1, held, "seat"));
        assertTrue(pad.pressed(0));
        assertTrue(pad.update(1, held, "seat"));
        assertFalse(pad.pressed(0));
        assertFalse(pad.update(1, held, "menu"));
        assertFalse(pad.update(-1, Sample.IDLE, "menu"));
        assertFalse(pad.update(2, held, "menu"));
        pad.update(2, Sample.IDLE, "menu");
        assertTrue(pad.update(2, held, "menu"));
        pad.keyboard();
        assertFalse(pad.update(2, held, "menu"));
    }
}

package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.adapter.fabric.client.bridge.HelmConsolePanel;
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
    void helmFocusReachesEveryThrottleStepAndTheSelectablePowerPips() {
        var targets = new java.util.ArrayList<Focus>();
        HelmConsolePanel.instrumentControls(targets, 43, 17, HelmConsolePanel.Page.FLIGHT);
        int index = 0;
        for (int step = 0; step <= 20; ++step) {
            Focus f = targets.get(index++);
            assertEquals(step * 50, HelmConsolePanel.throttleAt(f.cx() - 43));
        }
        for (var family : dev.voidcraft.model.power.PowerFamily.values()) {
            for (int pip = 2; pip <= 8; ++pip) {
                Focus f = targets.get(index++);
                var setting = HelmConsolePanel.powerAt(f.cx() - 43, f.cy() - 17).orElseThrow();
                assertEquals(family, setting.family());
                assertEquals(pip, setting.pips());
            }
        }
        assertEquals(index, targets.size());
        targets.clear();
        HelmConsolePanel.instrumentControls(targets, 43, 17, HelmConsolePanel.Page.NAV);
        assertEquals(21, targets.size());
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
    void axisAssignmentsArePermutationsAndPromptsRespectPresets(@TempDir Path dir) throws Exception {
        var profile = new Profile();
        profile.layout = Layout.PS;
        profile.axis(0, 2);
        profile.axis(4, 5);
        profile.bind(Action.ATTACK, 0);
        var file = dir.resolve("pad.properties");
        profile.save(file);
        var loaded = Profile.load(file);
        assertArrayEquals(new int[] {2, 1, 0, 3, 5, 4}, loaded.sources);
        var sample = loaded.sample(0, new double[] {1, 0, -1, 0, 0, 1});
        assertEquals(-1, sample.lx());
        assertEquals(1, sample.rx());
        assertTrue(sample.down(15));
        assertFalse(sample.down(16));
        assertEquals("×", loaded.hint(Layout.XBOX, Action.ATTACK, "Mouse"));
        assertEquals("L2", loaded.hint(Layout.XBOX, Action.JUMP, "Space"));
        assertEquals("R2", loaded.hint(Layout.XBOX, Action.USE, "Use"));
        assertTrue(loaded.sample(0, new double[] {0, 0, 0, 0, 1, 0}).down(loaded.button(Action.JUMP)));
        assertEquals(Layout.XBOX, Layout.detect("Xbox Wireless Controller", "Xbox Controller"));
        assertEquals(Layout.SWITCH, Layout.detect("Nintendo Switch Pro Controller", "Pro Controller"));
    }

    @Test
    void lowBatteryNoiseDoesNotRearmAndDigitalTriggersCannotLatchCruise() {
        var pad = new Pad();
        Profile profile = new Profile();
        var idle = profile.sample(0, new double[] {.05, .02, 0, 0, .02, .02});
        assertTrue(idle.idle());
        pad.update(0, idle, "seat", false);
        assertTrue(pad.update(0, new Sample(8, 0, 0, 0, 0, 0, 0), "seat", false));
        profile.cruise = true;
        pad.flight(new Sample(0, 0, 0, 0, 0, 0, 1), profile);
        pad.update(-1, Sample.IDLE, "seat", false);
        assertEquals(SeatCommand.Stick.CENTRED, pad.flight(idle, profile));
        assertEquals(Layout.SWITCH, Layout.detect("Pro Controller", "Nintendo Switch"));
        assertEquals(Layout.PS, Layout.detect("Sony Interactive Entertainment Wireless Controller", null));
        assertEquals(Layout.XBOX, Layout.detect("Xbox One Wireless Controller", null));
    }

    @Test
    void everyContextHasUniqueBindingsAndSecondaryActionsAreAvailable() {
        var profile = new Profile();
        assertEquals(4, profile.button(Action.TACTICAL_WHEEL));
        assertEquals(5, profile.button(Action.TACTICAL_FIRE));
        for (int i = 0; i < 4; i++) {
            var buttons = new java.util.HashSet<Integer>();
            for (Action action : Action.values()) {
                if (action.scope == i) {
                    assertTrue(buttons.add(profile.button(action)), action.name());
                }
            }
        }
    }

    @Test
    void tacticalShortcutsCannotShadowBackOrSelect() {
        Profile profile = new Profile();
        profile.bind(Action.TACTICAL_FIRE, 0);
        assertNotEquals(profile.button(Action.TACTICAL_FIRE), profile.button(Action.ACCEPT));
        profile.bind(Action.BACK, 4);
        assertNotEquals(profile.button(Action.TACTICAL_WHEEL), profile.button(Action.BACK));
    }

    @Test
    void firstBootAndThrottleModeBelongToTheIndividualPilot(@TempDir Path dir) throws Exception {
        Profile profile = new Profile();
        assertFalse(profile.tabletReady);
        profile.tabletReady = true;
        profile.cruise = true;
        profile.save(dir.resolve("a.properties"));
        assertTrue(Profile.load(dir.resolve("a.properties")).tabletReady);
        assertFalse(Profile.load(dir.resolve("b.properties")).tabletReady);
    }

    @Test
    void lowAnalogGainCannotDisableAttackUseOrZoom() {
        Profile profile = new Profile();
        profile.tunes[4] = new Tune(.2, .1, .1, true, Curve.SMOOTH);
        var full = profile.sample(0, new double[] {0, 0, 0, 0, 1, 0});
        assertEquals(-.1, full.lt(), 1e-6);
        assertTrue(full.down(profile.button(Action.USE)));
        assertTrue(full.down(profile.button(Action.ZOOM_OUT)));
        assertFalse(profile.sample(0, new double[] {0, 0, 0, 0, .19, 0}).down(15));
    }

    @Test
    void relinquishingFlightControlClearsCruiseUntilNeutral() {
        Pad pad = new Pad();
        Profile profile = new Profile();
        profile.cruise = true;
        Sample thrust = new Sample(0, 0, 0, 0, 0, 0, 1);
        assertTrue(pad.flight(thrust, profile).translateZ() > 0);
        pad.suspendFlight();
        assertEquals(SeatCommand.Stick.CENTRED, pad.flight(thrust, profile));
        assertEquals(SeatCommand.Stick.CENTRED, pad.flight(Sample.IDLE, profile));
        assertTrue(pad.flight(thrust, profile).translateZ() > 0);
    }

    @Test
    void wheelCanStillPointDownToStandWithInvertedLowGainFlightAxes() {
        Profile p = new Profile();
        p.tunes[1] = new Tune(.2, 0, .1, true, Curve.LINEAR);
        var down = new double[] {0, 1, 0, 0, 0, 0};
        assertEquals(-.1, p.sample(0, down).ly(), 1e-6);
        assertEquals(1, p.sample(0, down, true).ly());
        assertTrue(p.sample(0, new double[] {.02, .01, 0, 0, 0, 0}, true).idle());
    }

    @Test
    void flightTuningCannotDisableMenuSlidersOrReverseScrolling() {
        Profile profile = new Profile();
        profile.tunes[2] = new Tune(.2, 0, .1, true, Curve.LINEAR);
        profile.tunes[3] = new Tune(.2, 0, .1, true, Curve.SMOOTH);
        double[] right = {0, 0, 1, 0, 0, 0};
        double[] up = {0, 0, 0, -1, 0, 0};
        assertEquals(-.1, profile.sample(0, right).rx());
        assertEquals(.1, profile.sample(0, up).ry());
        assertEquals(1, profile.sample(0, right, true).rx());
        assertEquals(-1, profile.sample(0, up, true).ry());
        // .15 both ways is a push of .21, which a round dead zone of .2 lets through.
        assertTrue(profile.sample(0, new double[] {0, 0, .1, -.1, 0, 0}, true).idle());
    }

    @Test
    void stopIsANewPhysicalInputEvenDuringCruise() {
        var handoff = new dev.voidcraft.client.seat.FighterHandoff();
        int cruise = Pad.flightKeys(new SeatCommand.Stick(0, 0, 80, 0, 0, 0), false);
        handoff.computerOrder(cruise);
        assertFalse(handoff.manual(true, cruise, false));
        assertTrue(handoff.manual(true, Pad.flightKeys(SeatCommand.Stick.CENTRED, true), false));
    }

    @Test
    void ordersReachAllCrewAndShieldKeysWithoutCarryingASelectionBetweenPages() {
        SeatWheel wheel = new SeatWheel();
        wheel.commands();
        wheel.point(0, 1);
        assertEquals(SeatWheel.Choice.STAND, wheel.selected());
        var choices = new java.util.HashSet<SeatWheel.Choice>();
        for (int page = 0; page < 4; page++) {
            for (int i = 0; i < 8; i++) {
                double angle = i * Math.PI / 4;
                wheel.point(Math.sin(angle), -Math.cos(angle));
                assertTrue(choices.add(wheel.selected()));
            }
            wheel.commands();
            assertNull(wheel.selected());
        }
        int commands = new Profile().slots.length / 8;
        for (int page = 0; page < commands; page++) {
            wheel.point(0, -1);
            assertNull(wheel.selected(), "the command pages hold no seat order");
            assertEquals(new Profile().slots[page * 8], wheel.command());
            wheel.commands();
            assertNull(wheel.command());
        }
        for (String key : List.of("helm", "tactical", "engineering", "science", "return")) {
            assertTrue(choices.stream().anyMatch(c -> ("claim_" + key).equals(c.seatKey())));
        }
        for (var face : dev.voidcraft.model.shield.ShieldRegion.values()) {
            String key = "shield_" + face.name().toLowerCase(java.util.Locale.ROOT);
            assertTrue(choices.stream().anyMatch(c -> key.equals(c.seatKey())));
        }
        wheel.point(0, 1);
        assertEquals(SeatWheel.Choice.STAND, wheel.selected());
        wheel.reset();
        assertFalse(wheel.open());
        assertNull(wheel.take());
    }

    @Test
    void givingUpControlRequiresAFullHoldAndCancellingDoesNotTakeItBack() {
        SeatWheel wheel = new SeatWheel();
        wheel.commands();
        assertFalse(wheel.release(true));
        wheel.reset();
        assertFalse(wheel.release(false));
        assertFalse(wheel.takeTapped());
        wheel.commands();
        assertFalse(wheel.release(true));
        assertFalse(wheel.release(false));
        assertTrue(wheel.takeTapped());
        for (int i = 1; i < dev.voidcraft.adapter.fabric.client.seat.SeatInput.RELEASE_TICKS; i++) {
            assertFalse(wheel.release(true));
        }
        assertTrue(wheel.release(true));
        assertFalse(wheel.release(true));
        assertFalse(wheel.release(false));
        assertFalse(wheel.takeTapped());
    }

    @Test
    void heldControlsCannotCrossMenusOrHotPlug() {
        var pad = new Pad();
        var held = new Sample(1, 1, 0, 0, 0, 0, 0);
        assertFalse(pad.update(1, held, "seat", false));
        assertFalse(pad.update(1, Sample.IDLE, "seat", false));
        assertTrue(pad.update(1, held, "seat", false));
        assertTrue(pad.pressed(0));
        assertTrue(pad.update(1, held, "seat", false));
        assertFalse(pad.pressed(0));
        // The pad stays in use through a menu, so that its cursor is there at once. What was held does nothing.
        assertTrue(pad.update(1, held, "menu", false));
        assertFalse(pad.pressed(0));
        assertTrue(pad.current().idle());
        assertFalse(pad.update(-1, Sample.IDLE, "menu", false));
        assertFalse(pad.update(2, held, "menu", false));
        pad.update(2, Sample.IDLE, "menu", false);
        assertTrue(pad.update(2, held, "menu", false));
        pad.keyboard();
        assertFalse(pad.update(2, held, "menu", false));
        assertTrue(pad.current().idle());
    }

    @Test
    void theKeyboardKeepsItsRowsAndColumns() {
        assertEquals(9, Keyboard.moved(0, -1, 0, 40));
        assertEquals(10, Keyboard.moved(19, 1, 0, 40));
        assertEquals(35, Keyboard.moved(5, 0, -1, 40));
        assertEquals(5, Keyboard.moved(35, 0, 1, 40));
    }

    @Test
    void everySeatChoiceHasItsOwnPictureAndName() throws Exception {
        // The sheet is drawn in the order of PadIcon, whose first forty are the seat's choices in theirs.
        assertTrue(PadIcon.values().length >= SeatWheel.Choice.values().length);
        assertEquals("NEXT_TARGET", PadIcon.values()[SeatWheel.Choice.NEXT_TARGET.ordinal()].name());
        assertEquals("STAND", PadIcon.values()[SeatWheel.Choice.STAND.ordinal()].name());
        assertEquals("ZOOM_IN", PadIcon.values()[SeatWheel.Choice.ZOOM_IN.ordinal()].name());
        var words = com.google.gson.JsonParser.parseString(new String(getClass().getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                .getAsJsonObject();
        for (var choice : SeatWheel.Choice.values()) {
            assertTrue(words.has("voidcraft.pad.seat." + choice.name().toLowerCase(java.util.Locale.ROOT)),
                    choice.name());
        }
        for (Action action : Action.values()) {
            assertTrue(words.has("voidcraft.pad.action." + action.name().toLowerCase(java.util.Locale.ROOT)),
                    action.name());
        }
        for (String slot : new Profile().slots) {
            assertTrue(words.has("voidcraft.pad.command." + slot.replace("key.voidcraft.", "").replace("key.", "")
                    .replace("pad.", "")), slot);
        }
    }
}

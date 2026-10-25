package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.contract.computer.ComputerView;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * The wake word's client half (Issue #522, ADR-0139). Once a client tick it tells the voice runtime whether to listen,
 * and it hands what the runtime heard to Lumen on the game's thread, as {@link PushToTalk} does.
 *
 * <p>It listens only while all of these hold: the player turned <i>Enable Wake Word</i> on in Lumen's Voice settings;
 * this server runs the ship computer; the server says the player is aboard a ship whose computer is operational; and
 * push-to-talk is neither held nor still transcribing, because push-to-talk then has the microphone. Otherwise the
 * microphone is closed and nothing heard is kept. An order is checked against the same conditions when it arrives, so
 * one heard just before the computer went down is dropped. It goes only to the computer that heard the wake word
 * (ADR-0140 D4): one the player has walked away from before the order was transcribed is dropped with a notice, and
 * never carried out by the ship they are aboard now.
 *
 * <p>It also hands the voice runtime the player's settings each tick, for the chime and the spoken acknowledgement
 * (Issue #526), and puts every voice failure the runtime reports, the wake word's or a reply's, in the conversation as
 * one readable line with its technical detail.
 */
final class WakeWordClient {

    private static final WakeWordClient INSTANCE = new WakeWordClient();

    private LumenServices.Voice wired;

    private WakeWordClient() {
    }

    static WakeWordClient get() {
        return INSTANCE;
    }

    /**
     * Once a client tick, before {@link PushToTalk#tick}, so the microphone is free before push-to-talk opens it.
     *
     * @param pushToTalkBusy whether push-to-talk is held, recording or transcribing
     */
    void tick(boolean pushToTalkBusy) {
        Optional<LumenServices.Voice> voice = LumenClient.get().voice();
        if (voice.isEmpty()) {
            return;
        }
        if (wired != voice.get()) {
            voice.get().useWakeEvents(new Relay());
            wired = voice.get();
        }
        // Issue #526: the chime, the acknowledgement and its form of address follow the player's settings as they are.
        LumenClient.get().controller().ifPresent(lumen -> voice.get().useSettings(lumen.settings()));
        boolean enabled = LumenClient.get().controller().map(lumen -> lumen.settings().voice().wakeWord())
                .orElse(false);
        voice.get().wake(!pushToTalkBusy && allowed(), enabled);
    }

    /** @return whether the wake word may wake Lumen now */
    private static boolean allowed() {
        Optional<LumenController> controller = LumenClient.get().controller();
        ComputerView view = LumenClient.get().view();
        return controller.isPresent() && controller.get().settings().voice().wakeWord() && LumenClient.get().available()
                && view.aboard() && view.operational();
    }

    private static void actionBar(String key) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable(key), true);
        }
    }

    /** Hands each event to the game's thread. */
    private static final class Relay implements LumenServices.Voice.WakeEvents {

        /** The computer that heard the wake word, for the order that follows it; game thread only. */
        private LumenController.Hearing hearing;

        @Override
        public void listening() {
            Minecraft.getInstance().execute(() -> actionBar("screen.voidcraft.lumen.wake_listening"));
        }

        @Override
        public void woke() {
            Minecraft.getInstance().execute(() -> {
                // Every order follows a wake, so the order is for the computer aboard when the name was heard.
                hearing = LumenClient.get().controller().map(LumenController::hearing).orElse(null);
                if (allowed()) {
                    actionBar("screen.voidcraft.lumen.wake_heard");
                }
            });
        }

        @Override
        public void awaiting() {
            Minecraft.getInstance().execute(() -> {
                if (allowed()) {
                    LumenClient.get().touch();
                    actionBar("screen.voidcraft.lumen.wake_awaiting");
                }
            });
        }

        @Override
        public void order(String text) {
            Minecraft.getInstance().execute(() -> {
                Optional<LumenController> controller = LumenClient.get().controller();
                if (controller.isEmpty()) {
                    return;
                }
                LumenController lumen = controller.get();
                LumenController.Hearing heard = hearing != null ? hearing : lumen.hearing();
                hearing = null;
                if (!allowed() && heard.computer() == lumen.computer()) {
                    // Still aboard the ship that heard it, but she can no longer take orders by voice.
                    return;
                }
                // As push-to-talk does: a new spoken order stops the last one and anything being said. One heard
                // aboard a ship the player has since left is dropped, with a notice.
                if (lumen.submitHeard(text, heard)) {
                    LumenClient.get().touch();
                }
            });
        }

        @Override
        public void notice(String text) {
            Minecraft.getInstance().execute(() -> LumenClient.get().controller()
                    .ifPresent(lumen -> lumen.log().add(ChatLog.Kind.NOTICE, text)));
        }

        @Override
        public void problem(String headline, List<String> detail) {
            // Issue #526: a voice failure is one readable line, with everything technical in the entry's detail.
            Minecraft.getInstance().execute(() -> LumenClient.get().controller()
                    .ifPresent(lumen -> lumen.log().add(ChatLog.Kind.ERROR, headline, detail)));
        }
    }
}

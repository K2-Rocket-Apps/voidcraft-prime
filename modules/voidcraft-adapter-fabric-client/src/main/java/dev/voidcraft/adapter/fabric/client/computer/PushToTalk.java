package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.voice.VoiceProblem;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Push-to-talk (ADR-0136 D11): while the key is held the microphone records on the player's machine; on release the
 * recording is transcribed there, outside the game, and the words go to Lumen as if typed. Nothing is recorded unless
 * the player turned push-to-talk on in Lumen's settings and is holding the key, and no audio leaves the machine: only
 * the transcript, and only to the model the player chose.
 *
 * <p>The activation chime plays as the microphone opens, when the player has it on (Issue #526), and a failure is
 * shown as one {@link VoiceProblem}: what stopped working, in a sentence, with the technical detail under it.
 *
 * <p>The order is for the computer aboard when the key was pressed (ADR-0141 D4): if the player has left that ship by
 * the time the words are transcribed, it is dropped with a notice, never carried out by the ship they are aboard now.
 */
final class PushToTalk {

    private static final PushToTalk INSTANCE = new PushToTalk();

    private boolean listening;
    private boolean transcribing;
    private boolean heldInScreen;
    private boolean refusedThisPress;
    private LumenController.Hearing hearing;

    private PushToTalk() {
    }

    static PushToTalk get() {
        return INSTANCE;
    }

    /**
     * The push-to-talk key's state while a console screen is open, where key mappings are not updated.
     *
     * @param held whether it is held
     */
    void holdInScreen(boolean held) {
        heldInScreen = held;
    }

    /** @return whether the key is held over a console screen */
    boolean heldInScreen() {
        return heldInScreen;
    }

    /** @return whether the microphone is recording */
    boolean listening() {
        return listening;
    }

    /** @return whether push-to-talk is recording or still transcribing, and so owns the microphone */
    boolean busy() {
        return listening || transcribing;
    }

    /**
     * Once a client tick, with the key's state.
     *
     * @param held whether the push-to-talk key is held
     */
    void tick(boolean held) {
        Optional<LumenController> controller = LumenClient.get().controller();
        Optional<LumenServices.Voice> voice = LumenClient.get().voice();
        if (controller.isEmpty() || voice.isEmpty() || !controller.get().settings().voice().pushToTalk()) {
            if (listening) {
                // The microphone is closed and the clip dropped: nothing heard before a disconnect is ever sent.
                voice.ifPresent(LumenServices.Voice::discardListening);
                listening = false;
            }
            return;
        }
        if (!held) {
            refusedThisPress = false;
        }
        if (held && !listening && !transcribing && !refusedThisPress) {
            Optional<String> missing = voice.get().unavailable();
            if (missing.isPresent()) {
                VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, new VoiceProblem.VoiceUnavailableException(
                        "the speech runtime is not downloaded yet", missing.get())).ifPresent(problem ->
                        show(controller.get(), problem));
                refusedThisPress = true;
                return;
            }
            controller.get().cancel();
            try {
                voice.get().startListening();
            } catch (RuntimeException noMicrophone) {
                show(controller.get(), VoiceProblem.of(VoiceProblem.Stage.MICROPHONE, noMicrophone.getMessage()));
                refusedThisPress = true;
                return;
            }
            listening = true;
            hearing = controller.get().hearing();
            // Issue #526: the computer's chirp says the microphone is open, as the wake word's does.
            voice.get().chime(controller.get().settings().voice());
            LumenClient.get().touch();
            actionBar("screen.voidcraft.lumen.listening");
        } else if (!held && listening) {
            listening = false;
            transcribing = true;
            LumenController.Hearing heard = hearing;
            actionBar("screen.voidcraft.lumen.transcribing");
            voice.get().stopListening().whenComplete((text, failure) -> Minecraft.getInstance().execute(() -> {
                transcribing = false;
                if (failure != null) {
                    // The cause is kept: a runtime that cannot start is not "could not transcribe that".
                    VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, failure).ifPresent(problem ->
                            show(controller.get(), problem));
                    return;
                }
                if (text == null || text.isBlank()) {
                    controller.get().log().add(ChatLog.Kind.NOTICE, "Push-to-talk heard nothing.");
                    return;
                }
                if (controller.get().submitHeard(text, heard)) {
                    LumenClient.get().touch();
                }
            }));
        }
    }

    /** One voice failure in the conversation: its headline, with the technical detail under it. */
    private static void show(LumenController controller, VoiceProblem problem) {
        controller.log().add(ChatLog.Kind.ERROR, problem.headline(), problem.detailLines());
    }

    private static void actionBar(String key) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable(key), true);
        }
    }
}

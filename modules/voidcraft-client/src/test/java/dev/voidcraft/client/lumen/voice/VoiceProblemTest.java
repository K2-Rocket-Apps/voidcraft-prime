package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.runtime.Platform;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #526: every voice failure is one sentence for the chat, with everything technical kept beside it. */
class VoiceProblemTest {

    /** The spotter's error output on the owner's laptop before Issue #526, with Windows ML's 1.17 loaded. */
    private static final String REFUSAL = "sherpa-onnx/csrc/keyword-spotter.cc:Init:57 modeling_unit=cjkchar\n"
            + "The requested API version [28] is not available, only API versions [1, 17] are supported in this"
            + " build. Current ORT Version is: 1.17.1\n";

    @Test
    @DisplayName("ONNX Runtime refusing API 28 is named as the wrong onnxruntime.dll, with its versions and the output")
    void incompatibleLibrary() {
        VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.WAKE_WORD, new CompletionException(
                new SherpaProcess.ProgramFailedException("the wake-word spotter", 0xC0000005, REFUSAL))).orElseThrow();
        assertEquals("The wake word is unavailable: Windows loaded an incompatible onnxruntime.dll.",
                problem.headline());
        assertTrue(problem.detail().contains("API version 28"), problem.detail());
        assertTrue(problem.detail().contains("version 1.17.1"), problem.detail());
        assertTrue(problem.detail().contains("System32"), problem.detail());
        assertTrue(problem.detailLines().stream().anyMatch(line -> line.contains("Current ORT Version is: 1.17.1")),
                "the program's own words are kept: " + problem.detailLines());
        assertTrue(problem.headline().length() < 100, "one short line for the chat");
    }

    @Test
    @DisplayName("a crash, a missing library and a plain failure each get their own words")
    void exitCodes() {
        assertEquals("Spoken replies are unavailable: the speech runtime crashed.", headline(VoiceProblem.Stage.SPEECH,
                new SherpaProcess.ProgramFailedException("the speech synthesizer", 0xC0000005, "boom\n")));
        assertEquals("Voice recognition is unavailable: a library the speech runtime needs is missing.",
                headline(VoiceProblem.Stage.RECOGNITION, new SherpaProcess.ProgramFailedException(
                        "the speech recognizer", 0xC0000135, "")));
        assertEquals("Voice recognition is unavailable: the speech runtime could not start.",
                headline(VoiceProblem.Stage.RECOGNITION, new SherpaProcess.ProgramFailedException(
                        "the speech recognizer", 1, "tokens.txt does not exist\n")));
    }

    @Test
    @DisplayName("a program that will not start is told apart: missing, too long a path, blocked, no working folder")
    void notStarted() {
        assertEquals("The speech runtime is unavailable: a speech program is missing.", headline(
                VoiceProblem.Stage.RUNTIME, new IOException("Cannot run program \"C:\\x\\sherpa-onnx-version.exe\":"
                        + " CreateProcess error=2, The system cannot find the file specified")));
        assertEquals("The speech runtime is unavailable: the game folder's path is too long for Windows.", headline(
                VoiceProblem.Stage.RUNTIME, new IOException("CreateProcess error=206, The filename or extension is"
                        + " too long")));
        assertEquals("The speech runtime is unavailable: Windows would not start the speech runtime.", headline(
                VoiceProblem.Stage.RUNTIME, new IOException("CreateProcess error=5, Access is denied")));
        assertEquals("The speech runtime is unavailable: the speech runtime's working folder is missing.", headline(
                VoiceProblem.Stage.RUNTIME, new IOException("CreateProcess error=267, The directory name is"
                        + " invalid")));
        assertEquals("Spoken replies are unavailable: the speech runtime took too long.", headline(
                VoiceProblem.Stage.SPEECH, new IOException("the speech synthesizer did not finish within 60000 ms")));
    }

    @Test
    @DisplayName("a cancelled job is not a problem; a version check's mismatch and an unready runtime are")
    void otherCauses() {
        assertTrue(VoiceProblem.of(VoiceProblem.Stage.SPEECH, new ExecutionException(
                new CancelToken.CancelledException())).isEmpty());
        VoiceProblem incompatible = VoiceProblem.of(VoiceProblem.Stage.RUNTIME,
                new VoiceProblem.IncompatibleRuntimeException("1.17.1", "1.28.2")).orElseThrow();
        assertEquals("The speech runtime is unavailable: Windows loaded an incompatible onnxruntime.dll.",
                incompatible.headline());
        assertTrue(incompatible.detail().contains("1.17.1") && incompatible.detail().contains("1.28.2"));
        VoiceProblem unready = VoiceProblem.of(VoiceProblem.Stage.SPEECH, new VoiceProblem.VoiceUnavailableException(
                "the speech runtime is not downloaded yet", "approve its download")).orElseThrow();
        assertEquals("Spoken replies are unavailable: the speech runtime is not downloaded yet.", unready.headline());
        assertTrue(unready.detail().contains("approve its download"));
    }

    @Test
    @DisplayName("a microphone that gives only digital silence says where to look, wherever it is noticed")
    void silentMicrophone() {
        VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.RECOGNITION,
                new VoiceProblem.SilentMicrophoneException(2_400)).orElseThrow();
        assertEquals(VoiceProblem.Stage.MICROPHONE, problem.stage());
        assertTrue(problem.headline().startsWith("The microphone gives only silence: check "), problem.headline());
        assertTrue(problem.detail().contains("2.4 s") && problem.detail().contains("microphone-mute key"),
                problem.detail());
        assertEquals("The microphone is unavailable: no microphone could be opened.", VoiceProblem.of(
                VoiceProblem.Stage.MICROPHONE, "no microphone opened at 16, 44.1 or 48 kHz").headline());
    }

    @Test
    @DisplayName("the silent-microphone advice names the settings of the system it runs on, and only those")
    void silentMicrophoneByOs() {
        VoiceProblem windows = VoiceProblem.silentMicrophone(2_400, Optional.of(Platform.Os.WINDOWS));
        assertEquals("The microphone gives only silence: check Windows' input device, its level and noise"
                + " suppression.", windows.headline());
        assertTrue(windows.detail().contains("Settings > System > Sound > Input")
                && windows.detail().contains("noise suppression")
                && windows.detail().contains("Settings > Privacy & security > Microphone"), windows.detail());

        VoiceProblem mac = VoiceProblem.silentMicrophone(2_400, Optional.of(Platform.Os.MACOS));
        assertTrue(mac.headline().contains("System Settings > Sound"), mac.headline());
        assertTrue(mac.detail().contains("System Settings > Privacy & Security > Microphone"), mac.detail());

        VoiceProblem linux = VoiceProblem.silentMicrophone(2_400, Optional.of(Platform.Os.LINUX));
        assertTrue(linux.detail().contains("pavucontrol") && linux.detail().contains("alsamixer"), linux.detail());

        for (VoiceProblem problem : List.of(windows, mac, linux)) {
            assertTrue(problem.headline().length() < 100, "one short line for the chat: " + problem.headline());
            assertTrue(problem.detail().contains("2.4 s") && problem.detail().contains("microphone-mute key"));
        }
        assertFalse(mac.headline().contains("Windows") || mac.detail().contains("Windows"), mac.detail());
        assertFalse(linux.headline().contains("Windows") || linux.detail().contains("Windows"), linux.detail());
        assertTrue(VoiceProblem.inputDeviceHint(Optional.of(Platform.Os.WINDOWS)).contains("Windows"));
        assertFalse(VoiceProblem.inputDeviceHint(Optional.of(Platform.Os.MACOS)).contains("Windows"));
        assertFalse(VoiceProblem.inputDeviceHint(Optional.of(Platform.Os.LINUX)).contains("Windows"));
        assertEquals(VoiceProblem.silentMicrophone(2_400, Platform.parseOs(System.getProperty("os.name"))),
                VoiceProblem.silentMicrophone(2_400), "and the system it runs on is the one asked about");
    }

    private static String headline(VoiceProblem.Stage stage, Throwable error) {
        return VoiceProblem.of(stage, error).orElseThrow().headline();
    }
}

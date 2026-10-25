package dev.voidcraft.client.lumen.voice;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.runtime.Platform;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One voice failure as the player and a developer each need it (Issue #526): a short headline for the chat, which says
 * what stopped working and why in words ("Voice recognition is unavailable: the speech runtime could not start."), and
 * the whole technical detail, for the chat entry's detail lines and the log.
 *
 * <p>Before this, a failure reached the chat as the last 400 characters of a program's error output, or not at all.
 * The diagnosis recognises the failures that actually happen: an incompatible {@code onnxruntime.dll} (the one Windows
 * ML keeps in {@code System32}, version 1.17, which answers sherpa-onnx's request for API version 28 with a refusal and
 * then a crash), a program or library that is missing, a native crash, a program that will not start because the game
 * folder's path is too long, a timeout, and missing microphones and speakers.
 *
 * @param stage what stopped working
 * @param headline one sentence for the chat
 * @param detail everything known, one fact a line, for the detail lines and the log
 */
public record VoiceProblem(Stage stage, String headline, String detail) {

    /** What stopped working, as the headline names it. */
    public enum Stage {
        /** Listening for "Lumen". */
        WAKE_WORD("The wake word"),
        /** Moonshine: push-to-talk and the words after the wake word. */
        RECOGNITION("Voice recognition"),
        /** Kokoro: spoken replies and the preview. */
        SPEECH("Spoken replies", true),
        /** Playing what Kokoro made, the chime and the acknowledgement. */
        PLAYBACK("Sound output"),
        /** Recording. */
        MICROPHONE("The microphone"),
        /** sherpa-onnx itself, checked before first use. */
        RUNTIME("The speech runtime");

        private final String subject;
        private final boolean plural;

        Stage(String subject) {
            this(subject, false);
        }

        Stage(String subject, boolean plural) {
            this.subject = subject;
            this.plural = plural;
        }

        /** @return how a headline names it */
        public String subject() {
            return subject;
        }

        /** @return "is unavailable" or "are unavailable", as its subject takes */
        String unavailable() {
            return plural ? " are unavailable: " : " is unavailable: ";
        }
    }

    /** The version ONNX Runtime said it was, in the refusal an older one gives a newer program. */
    private static final Pattern API_REFUSAL = Pattern.compile("requested API version \\[(\\d+)] is not available, only"
            + " API versions \\[([^]]*)] are supported in this build\\.\\s*Current ORT Version is: ([0-9.]+)");
    private static final Pattern CREATE_PROCESS = Pattern.compile("CreateProcess error=(\\d+)");

    /** The loudest sample a silent microphone delivers: see {@link #silentMicrophone}. */
    public static final int SILENT_PEAK = 8;

    public VoiceProblem {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(headline, "headline");
        Objects.requireNonNull(detail, "detail");
    }

    /** @return the detail, one line an element, for {@code ChatLog.Entry.detail} */
    public List<String> detailLines() {
        List<String> lines = new ArrayList<>();
        for (String line : detail.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line.strip());
            }
        }
        return List.copyOf(lines);
    }

    /**
     * A failure with a reason already in words, such as a microphone's {@link AudioAvailability#reason()}.
     *
     * @param stage what stopped working
     * @param reason why, for the detail
     * @return the problem
     */
    public static VoiceProblem of(Stage stage, String reason) {
        String cause = switch (stage) {
            case MICROPHONE -> "no microphone could be opened";
            case PLAYBACK -> "no speaker could be opened";
            default -> "it could not start";
        };
        return new VoiceProblem(stage, headline(stage, cause), reason == null ? "" : reason);
    }

    /**
     * A push-to-talk recording that held only digital silence: every sample within {@value #SILENT_PEAK} of zero, for
     * a key held long enough that the player meant to speak. A voice near a working microphone peaks in the thousands
     * and a quiet room's own noise in the tens; this is what a muted microphone delivers, or one whose driver's noise
     * suppression removes everything (Issue #526: this laptop's own microphone array delivered peaks of 1 to 2 while
     * its speaker played a sentence beside it, with Windows reporting the device unmuted at full volume).
     *
     * @param millis how long the key was held
     * @return the problem, with the advice for this machine's operating system
     */
    public static VoiceProblem silentMicrophone(long millis) {
        return silentMicrophone(millis, thisOs());
    }

    /**
     * The same, with the advice for a given operating system.
     *
     * @param millis how long the key was held
     * @param os the operating system the advice is for; empty for one with no advice of its own
     * @return the problem
     */
    static VoiceProblem silentMicrophone(long millis, Optional<Platform.Os> os) {
        String measured = String.format(java.util.Locale.ROOT, "For the %.1f s push-to-talk was held, every sample the"
                + " microphone delivered was within %d of zero (out of 32,768): no voice reached Lumen at all.",
                millis / 1000.0, SILENT_PEAK);
        String mute = "Check the keyboard's microphone-mute key (on many laptops a key with a crossed-out microphone,"
                + " often with a light) and the microphone's own switch.";
        return switch (os.orElse(Platform.Os.LINUX)) {
            case WINDOWS -> new VoiceProblem(Stage.MICROPHONE, "The microphone gives only silence: check Windows'"
                    + " input device, its level and noise suppression.", String.join("\n", measured,
                    "Lumen records from Windows' default input device. In Settings > System > Sound > Input, check that"
                            + " the microphone you speak into is the one chosen and that its volume is up.",
                    mute,
                    "A driver's noise suppression or voice processing (in the device's Properties, or the maker's"
                            + " audio app) can remove everything that is not close to the microphone; try it off.",
                    "In Settings > Privacy & security > Microphone, desktop apps must be allowed the microphone."));
            case MACOS -> new VoiceProblem(Stage.MICROPHONE, "The microphone gives only silence: check the input"
                    + " device and its level in System Settings > Sound.", String.join("\n", measured,
                    "Lumen records from the input device chosen in System Settings > Sound > Input. Check that it is"
                            + " the microphone you speak into and that its input volume is up.",
                    mute,
                    "In System Settings > Privacy & Security > Microphone, the launcher that runs Minecraft must be"
                            + " allowed the microphone: until it is, macOS gives it silence."));
            case LINUX -> new VoiceProblem(Stage.MICROPHONE, "The microphone gives only silence: check your sound"
                    + " settings' input device and its mute.", String.join("\n", measured,
                    "Lumen records from the default capture device (PipeWire or PulseAudio, through Java Sound's ALSA"
                            + " lines). In your sound settings, or pavucontrol's Input Devices, check that the"
                            + " microphone you speak into is the default and is neither muted nor turned down; in"
                            + " alsamixer its Capture switch must be on.",
                    mute,
                    "A launcher in a sandbox (a Flatpak) must be given the microphone."));
        };
    }

    /**
     * A few words on where to look when the microphone gives silence, for a status line.
     *
     * @return the hint for this machine's operating system
     */
    public static String inputDeviceHint() {
        return inputDeviceHint(thisOs());
    }

    static String inputDeviceHint(Optional<Platform.Os> os) {
        return switch (os.orElse(Platform.Os.LINUX)) {
            case WINDOWS -> "check Windows' input device and its noise suppression";
            case MACOS -> "check the input device in System Settings > Sound, and the microphone permission";
            case LINUX -> "check your sound settings' input device, and that it is not muted";
        };
    }

    private static Optional<Platform.Os> thisOs() {
        return Platform.parseOs(System.getProperty("os.name", ""));
    }

    /**
     * Diagnoses a failure.
     *
     * @param stage what stopped working
     * @param error what was thrown or completed exceptionally, wrapped or not
     * @return the problem, or empty when it was only cancelled
     */
    public static Optional<VoiceProblem> of(Stage stage, Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof CancelToken.CancelledException) {
            return Optional.empty();
        }
        if (cause instanceof SilentMicrophoneException silent) {
            return Optional.of(silentMicrophone(silent.millis()));
        }
        List<String> detail = new ArrayList<>();
        detail.add(describe(cause));
        String reason;
        if (cause instanceof SherpaProcess.ProgramFailedException failed) {
            reason = programFailure(failed, detail);
        } else if (cause instanceof IncompatibleRuntimeException incompatible) {
            reason = "Windows loaded an incompatible onnxruntime.dll";
            detail.add(incompatible.explanation());
        } else if (cause instanceof VoiceUnavailableException unavailable) {
            reason = unavailable.reason();
            detail.add(unavailable.detail());
        } else if (cause instanceof WavCodec.MalformedWavException) {
            reason = "the speech runtime wrote a clip that could not be read";
        } else if (cause instanceof InterruptedIOException) {
            reason = "it was interrupted";
        } else if (cause instanceof IOException && message(cause).contains("did not finish within")) {
            reason = "the speech runtime took too long";
            detail.add("The program was stopped at its deadline. A machine busy with other work, or a disk that is"
                    + " slow to read the model, can do this; it is tried again next time.");
        } else if (cause instanceof IOException) {
            reason = notStarted(message(cause), detail);
        } else {
            reason = "it failed unexpectedly";
        }
        return Optional.of(new VoiceProblem(stage, headline(stage, reason), String.join("\n", detail)));
    }

    private static String programFailure(SherpaProcess.ProgramFailedException failed, List<String> detail) {
        String stderr = failed.stderr();
        Matcher refusal = API_REFUSAL.matcher(stderr);
        if (refusal.find()) {
            detail.add(apiRefusal(refusal.group(1), refusal.group(2), refusal.group(3)));
            addOutput(stderr, detail);
            return "Windows loaded an incompatible onnxruntime.dll";
        }
        addOutput(stderr, detail);
        return switch (failed.exitCode()) {
            case 0xC0000135 -> {
                detail.add("Windows could not find a library the program needs (onnxruntime.dll or sherpa-onnx's own)"
                        + " beside it. Lumen puts them there before first use; downloading the speech runtime again"
                        + " in Lumen's settings (Voice) replaces any that are gone.");
                yield "a library the speech runtime needs is missing";
            }
            case 0xC000007B -> "a library the speech runtime loaded is for another processor";
            case 0xC0000005, 0xC0000409 -> "the speech runtime crashed";
            default -> "the speech runtime could not start";
        };
    }

    /**
     * The explanation of ONNX Runtime refusing sherpa-onnx's API version.
     *
     * @param requested the version sherpa-onnx asked for
     * @param supported the versions the loaded library offers
     * @param loaded the loaded library's version
     * @return a paragraph
     */
    static String apiRefusal(String requested, String supported, String loaded) {
        return "sherpa-onnx asked ONNX Runtime for API version " + requested + ", and the onnxruntime library that"
                + " loaded is version " + loaded + ", which offers only API versions " + supported + ". On Windows this"
                + " is the onnxruntime.dll Windows ML keeps in C:\\Windows\\System32, loaded because sherpa-onnx's own"
                + " was not beside the program. Lumen copies sherpa-onnx's own copy (1.28) beside its programs before"
                + " first use; if this still appears, download the speech runtime again in Lumen's settings (Voice).";
    }

    private static String notStarted(String message, List<String> detail) {
        Matcher createProcess = CREATE_PROCESS.matcher(message);
        if (createProcess.find()) {
            switch (Integer.parseInt(createProcess.group(1))) {
                case 2, 3 -> {
                    detail.add("A speech program is not where Lumen installed it. Download the speech runtime again"
                            + " in Lumen's settings (Voice).");
                    return "a speech program is missing";
                }
                case 5 -> {
                    detail.add("Windows refused to start the program: an antivirus may have quarantined or blocked"
                            + " it.");
                    return "Windows would not start the speech runtime";
                }
                case 206 -> {
                    detail.add("The program's path is longer than Windows allows a program to be started from (259"
                            + " characters). Move the game's instance to a folder with a shorter path.");
                    return "the game folder's path is too long for Windows";
                }
                case 267 -> {
                    detail.add("The folder the speech programs run in (Lumen's cache) is missing or cannot be used.");
                    return "the speech runtime's working folder is missing";
                }
                default -> {
                    return "the speech runtime could not start";
                }
            }
        }
        if (message.contains("Cannot run program") || message.contains("No such file")) {
            detail.add("A speech program is missing or cannot be run. Download the speech runtime again in Lumen's"
                    + " settings (Voice).");
            return "a speech program is missing";
        }
        return "the speech runtime could not start";
    }

    private static void addOutput(String stderr, List<String> detail) {
        if (!stderr.isBlank()) {
            detail.add("Its error output ended:");
            for (String line : stderr.split("\n")) {
                detail.add("  " + line);
            }
        }
    }

    private static String headline(Stage stage, String reason) {
        return stage.subject() + stage.unavailable() + reason + ".";
    }

    private static String describe(Throwable cause) {
        String message = message(cause);
        return message.isEmpty() ? cause.getClass().getSimpleName() : message;
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return message == null ? "" : message.strip();
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /**
     * The voice runtime cannot do what was asked yet, for a reason already known: its files are not downloaded, or its
     * check before first use failed. Thrown so a caller's future fails with the reason rather than a program's crash.
     */
    public static final class VoiceUnavailableException extends IOException {

        private static final long serialVersionUID = 1L;

        private final String reason;
        private final String detail;

        /**
         * @param reason the cause, in a few words, as the headline gives it after "is unavailable:"
         * @param detail everything known about it
         */
        public VoiceUnavailableException(String reason, String detail) {
            super(reason + (detail.isBlank() ? "" : ": " + detail));
            this.reason = Objects.requireNonNull(reason, "reason");
            this.detail = Objects.requireNonNull(detail, "detail");
        }

        /** @return the cause in a few words */
        public String reason() {
            return reason;
        }

        /** @return everything known about it */
        public String detail() {
            return detail;
        }
    }

    /** A recording that held only digital silence, so there was nothing to transcribe: {@link #silentMicrophone}. */
    public static final class SilentMicrophoneException extends IOException {

        private static final long serialVersionUID = 1L;

        private final long millis;

        /**
         * @param millis how long the recording was
         */
        public SilentMicrophoneException(long millis) {
            super("the microphone delivered " + millis + " ms of digital silence");
            this.millis = millis;
        }

        /** @return how long the recording was */
        public long millis() {
            return millis;
        }
    }

    /**
     * {@code sherpa-onnx-version} ran, but reported an ONNX Runtime other than the one sherpa-onnx is built for: on
     * Windows, an {@code onnxruntime.dll} from {@code System32} instead of the copy beside the programs.
     */
    public static final class IncompatibleRuntimeException extends IOException {

        private static final long serialVersionUID = 1L;

        private final String loaded;
        private final String expected;

        /**
         * @param loaded the version that loaded
         * @param expected the version sherpa-onnx ships with
         */
        public IncompatibleRuntimeException(String loaded, String expected) {
            super("sherpa-onnx-version reported ONNX Runtime " + loaded + ", not the " + expected
                    + " sherpa-onnx is built for");
            this.loaded = loaded;
            this.expected = expected;
        }

        /** @return the version that loaded */
        public String loaded() {
            return loaded;
        }

        /** @return a paragraph saying what happened and what to do */
        String explanation() {
            return "sherpa-onnx is built for ONNX Runtime " + expected + ", and the onnxruntime library its programs"
                    + " load is " + loaded + ". On Windows the older one is Windows ML's copy in C:\\Windows\\System32,"
                    + " which a program loads when its own is not beside it. Lumen copies sherpa-onnx's own beside its"
                    + " programs before first use; if this still appears, download the speech runtime again in"
                    + " Lumen's settings (Voice).";
        }
    }
}

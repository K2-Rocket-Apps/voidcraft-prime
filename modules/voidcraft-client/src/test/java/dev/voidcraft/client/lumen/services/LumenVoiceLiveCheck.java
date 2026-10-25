package dev.voidcraft.client.lumen.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.SystemProcessRunner;
import dev.voidcraft.client.lumen.agent.Persona;
import dev.voidcraft.client.lumen.runtime.HttpTransport;
import dev.voidcraft.client.lumen.runtime.SherpaInstall;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.voice.AudioAvailability;
import dev.voidcraft.client.lumen.voice.AudioPlayer;
import dev.voidcraft.client.lumen.voice.Chime;
import dev.voidcraft.client.lumen.voice.DevAudio;
import dev.voidcraft.client.lumen.voice.MicrophoneCapture;
import dev.voidcraft.client.lumen.voice.Pcm;
import dev.voidcraft.client.lumen.voice.Resampler;
import dev.voidcraft.client.lumen.voice.SherpaKeywordSpotter;
import dev.voidcraft.client.lumen.voice.SherpaKokoroSynthesizer;
import dev.voidcraft.client.lumen.voice.SherpaMoonshineRecognizer;
import dev.voidcraft.client.lumen.voice.UtteranceDetector;
import dev.voidcraft.client.lumen.voice.VoiceSettings;
import dev.voidcraft.client.lumen.voice.WakeWordListener;
import dev.voidcraft.client.lumen.voice.WavCodec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Issue #526's live check of the whole voice pipeline against the real sherpa-onnx programs, the real models, and this
 * machine's real speaker and microphone. It is tagged {@code live}, so {@code ./gradlew build} never runs it; it needs
 * an unpacked speech runtime and models (Lumen's own layout) in a game directory named by {@code LUMEN_VOICE_GAME_DIR}:
 * <pre>
 *   LUMEN_VOICE_GAME_DIR=&lt;dir&gt; ./gradlew lumenLiveEval --tests "*LumenVoiceLiveCheck"
 * </pre>
 * It writes inside that directory (it repairs the runtime there, as the game would), so point it at a copy, never at
 * a player's own instance. It prints every step and its time, plays about four seconds of sound at half volume, and
 * opens the default microphone for about three seconds to time the chime's echo; that recording is analysed in memory
 * and kept nowhere. Clips it makes go to {@code LUMEN_VOICE_OUT} (default: the game directory's {@code live-out}).
 */
@Tag("live")
class LumenVoiceLiveCheck {

    private static final String SENTENCE = "Lumen, raise shields.";

    @Test
    void wholePipelineOnThisMachine() throws Exception {
        String dir = System.getenv("LUMEN_VOICE_GAME_DIR");
        Assumptions.assumeTrue(dir != null && !dir.isBlank(), "LUMEN_VOICE_GAME_DIR names a copied game directory");
        Path gameDir = Path.of(dir);
        Path out = Path.of(Optional.ofNullable(System.getenv("LUMEN_VOICE_OUT")).filter(s -> !s.isBlank())
                .orElse(gameDir.resolve("live-out").toString()));
        Files.createDirectories(out);
        say("java " + System.getProperty("java.version") + " on " + System.getProperty("os.name") + " "
                + System.getProperty("os.arch") + ", " + Runtime.getRuntime().availableProcessors()
                + " logical processors");

        // 1. The install: repaired in place, from what it already has; then left alone.
        HttpTransport noNetwork = request -> {
            throw new AssertionError("nothing may be downloaded: " + request.uri());
        };
        SystemProcessRunner runner = new SystemProcessRunner();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, noNetwork);
        long started = System.nanoTime();
        SherpaInstall.Report first = runtime.prepareSpeechRuntime();
        say("prepare #1 (%d ms): %s, %s", ms(started), first.state(), first.detail());
        started = System.nanoTime();
        SherpaInstall.Report second = runtime.prepareSpeechRuntime();
        say("prepare #2 (%d ms): %s, %s", ms(started), second.state(), second.detail());
        assertEquals(SherpaInstall.State.READY, second.state());
        LocalVoice.Paths paths = runtime.voicePaths().orElseThrow();
        say("programs in %s (path %d characters)", paths.synthesizer().getParent(),
                paths.synthesizer().toString().length());

        // 2. The raw version program, through the same runner the game uses, in the folder the game runs it in.
        Files.createDirectories(paths.temporary());
        started = System.nanoTime();
        ProcessRunner.Running version = runner.start(new ProcessRunner.Spec(List.of(paths.version().toString()),
                paths.temporary(), Map.of(), Optional.empty()));
        Optional<Integer> exit = version.waitFor(15_000);
        say("sherpa-onnx-version: exit %s in %d ms%n%s", exit.orElse(null), ms(started), version.stdout().strip());
        assertTrue(version.stdout().contains("onnxruntime version : 1.28"), version.stdout());

        // 3. Kokoro: time to first audio for one sentence, three times.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        SherpaKokoroSynthesizer kokoro = new SherpaKokoroSynthesizer(SherpaKokoroSynthesizer.Config.of(
                paths.synthesizer(), paths.libraries(), paths.kokoro(), paths.temporary()), runner, pool,
                note -> say("kokoro: %s", note));
        VoiceSettings heart = VoiceSettings.defaults().withEnabled(true);
        Pcm sentence = null;
        List<Long> kokoroMillis = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            started = System.nanoTime();
            sentence = kokoro.synthesize(SENTENCE, heart, CancelToken.NONE).get(60, TimeUnit.SECONDS);
            kokoroMillis.add(ms(started));
        }
        say("kokoro \"%s\": %d ms of audio, peak %d, rms %.3f; time to first audio %s ms", SENTENCE,
                sentence.durationMillis(), sentence.peak(), sentence.rms(), kokoroMillis);
        assertTrue(sentence.peak() > 2_000, "audible speech");
        WavCodec.write(sentence, out.resolve("lumen-raise-shields-24k.wav"));
        Pcm spoken16 = Resampler.resample(sentence, MicrophoneCapture.TARGET_RATE);
        WavCodec.write(spoken16, out.resolve("lumen-raise-shields-16k.wav"));

        // 4. The keyword spotter on that sentence, at one thread and at two.
        for (int threads : new int[] {1, 2}) {
            SherpaKeywordSpotter.Config base = SherpaKeywordSpotter.Config.of(paths.spotter(), paths.libraries(),
                    paths.keywordModel(), paths.temporary());
            SherpaKeywordSpotter spotter = new SherpaKeywordSpotter(new SherpaKeywordSpotter.Config(base.executable(),
                    base.modelDirectory(), base.tempDirectory(), threads, base.timeoutMillis(), base.environment()),
                    runner, pool);
            List<Long> times = new ArrayList<>();
            boolean heard = false;
            for (int i = 0; i < 4; i++) {
                started = System.nanoTime();
                heard = spotter.spot(spoken16, CancelToken.NONE).get(30, TimeUnit.SECONDS);
                times.add(ms(started));
            }
            say("keyword spotter, %d thread(s): heard LUMEN = %s, per utterance %s ms", threads, heard, times);
            assertTrue(heard, "the spotter hears the wake word");
        }

        // 5. Moonshine on the same sentence.
        SherpaMoonshineRecognizer moonshine = new SherpaMoonshineRecognizer(SherpaMoonshineRecognizer.Config.of(
                paths.recognizer(), paths.libraries(), paths.moonshine(), paths.temporary()), runner, pool);
        List<Long> moonshineMillis = new ArrayList<>();
        String transcript = "";
        for (int i = 0; i < 3; i++) {
            started = System.nanoTime();
            transcript = moonshine.transcribe(spoken16, CancelToken.NONE).get(60, TimeUnit.SECONDS);
            moonshineMillis.add(ms(started));
        }
        say("moonshine: \"%s\", per utterance %s ms", transcript, moonshineMillis);
        assertTrue(transcript.toLowerCase(Locale.ROOT).contains("shield"), transcript);

        // 6. The default output device: the chime, then a sentence, through AudioPlayer.
        AudioPlayer speaker = new AudioPlayer(AudioPlayer.systemLines(null));
        AudioAvailability probe = speaker.probe(Chime.SAMPLE_RATE);
        say("speaker probe at %d Hz: %s", Chime.SAMPLE_RATE, probe);
        started = System.nanoTime();
        AudioPlayer.Playback chime = speaker.play(Chime.clip(), 0.5, "chime");
        AudioPlayer.Outcome chimed = chime.finished().get(10, TimeUnit.SECONDS);
        say("chime (%d ms): %s after %d ms", Chime.clip().durationMillis(), chimed, ms(started));
        assertEquals(AudioPlayer.Outcome.PLAYED, chimed);
        started = System.nanoTime();
        AudioPlayer.Outcome played = speaker.play(sentence, 0.5, "sentence").finished().get(20, TimeUnit.SECONDS);
        say("sentence (%d ms) on the default output: %s after %d ms", sentence.durationMillis(), played, ms(started));
        assertEquals(AudioPlayer.Outcome.PLAYED, played);

        // 7. The speaker's sound at the microphone on this laptop: how long after play() it is heard, how long it
        // outlasts finished(), the chime and a sentence each.
        echo(speaker, Chime.clip(), "chime");
        echo(speaker, sentence, "sentence");
        speaker.close();

        // 8. The whole wake-word path through LocalVoice, on the developer seams: a WAV for the microphone, a tee of
        // everything played, and the real speaker.
        Pcm alone = Resampler.resample(kokoro.synthesize("Lumen.", heart, CancelToken.NONE).get(60,
                TimeUnit.SECONDS), MicrophoneCapture.TARGET_RATE);
        Pcm order = Resampler.resample(kokoro.synthesize("Raise shields.", heart, CancelToken.NONE).get(60,
                TimeUnit.SECONDS), MicrophoneCapture.TARGET_RATE);
        Path micWav = out.resolve("lumen-mic-script.wav");
        List<Long> speechEnds = new ArrayList<>();
        // Three ways of saying it: in one breath; "Lumen" then the order before the chime is answered; and "Lumen",
        // then waiting for the acknowledgement before the order.
        WavCodec.write(script(speechEnds, 1_000, spoken16, 6_000, alone, 900, order, 6_000, alone, 5_000, order,
                4_000), micWav);
        say("microphone script %s: speech ends at %s ms", micWav.getFileName(), speechEnds);
        Path tee = out.resolve("tee");
        System.setProperty(DevAudio.MIC_WAV, micWav.toString());
        System.setProperty(DevAudio.SPEAKER_TEE, tee.toString());
        LocalVoice voice;
        try {
            voice = new LocalVoice(paths, runner);
        } finally {
            System.clearProperty(DevAudio.MIC_WAV);
            System.clearProperty(DevAudio.SPEAKER_TEE);
        }
        Events events = new Events();
        voice.useWakeEvents(events);
        LumenSettings settings = LumenSettings.DEFAULTS
                .withVoice(LumenSettings.Voice.DEFAULTS.withSpeak(true).withWakeWord(true).withVolume(0.5))
                .withPersona(new Persona("Lumen", Persona.Tone.CALM, "Captain", ""));
        voice.useSettings(settings);
        started = System.nanoTime();
        LumenServices.Voice.Health health = voice.checkHealth(false).get(60, TimeUnit.SECONDS);
        say("health check (%d ms): %s, %s%n  %s", ms(started), health.state(), health.headline(),
                String.join("\n  ", health.detailLines()));
        assertTrue(health.ready(), health.detail());
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < deadline && events.orders.size() < 3) {
            voice.useSettings(settings);
            voice.wake(true, true);
            Thread.sleep(50);
        }
        voice.wake(false, true);
        long opened = events.at.getOrDefault("listening", -1L);
        say("wake events (ms after the microphone opened): %s", events.timeline(opened));
        say("orders: %s; problems: %s", events.orders, events.problems);
        long[] woke = events.times("woke");
        long[] ordered = events.times("order");
        long[] awaiting = events.times("awaiting");
        for (int i = 0; i < woke.length; i++) {
            say("wake %d: chime %d ms after its \"Lumen\" utterance ended", i + 1, woke[i] - opened
                    - speechEnds.get(i == 0 ? 0 : 2 * i - 1));
        }
        for (int i = 0; i < ordered.length; i++) {
            say("order %d: taken %d ms after its words ended", i + 1, ordered[i] - opened
                    - speechEnds.get(i == 0 ? 0 : 2 * i));
        }
        for (long at : awaiting) {
            say("acknowledgement %d ms after \"Lumen.\" ended", at - opened - speechEnds.get(3));
        }
        assertEquals(3, events.orders.size(), "every order was taken");
        events.orders.forEach(text -> assertTrue(text.toLowerCase(Locale.ROOT).contains("shield"), text));
        assertEquals(1, awaiting.length, "only the name said alone and left alone is acknowledged");
        try (var listing = Files.list(tee)) {
            say("speaker tee: %s", listing.map(path -> path.getFileName().toString()).sorted().toList());
        }

        // 9. The preview, as the Voice tab's button calls it: played only once it reached the speaker.
        started = System.nanoTime();
        CompletableFuture<LumenServices.Voice.Spoken> previewing = voice.preview(settings.voice());
        long firstAudio = -1;
        while (!previewing.isDone()) {
            if (firstAudio < 0 && voice.subtitle().isPresent()) {
                firstAudio = ms(started);
            }
            Thread.sleep(10);
        }
        LumenServices.Voice.Spoken preview = previewing.get();
        say("preview: %s (%s); first sentence heard after %d ms, the whole line after %d ms", preview.outcome(),
                preview.headline(), firstAudio, ms(started));
        assertTrue(preview.played(), preview.detail());
        voice.shutdown();

        // 10. Before and after Issue #526's early head: the same script through a bare listener, with the gate as it
        // was and as it is, the real spotter and Moonshine, and nothing played.
        System.setProperty(DevAudio.MIC_WAV, micWav.toString());
        MicrophoneCapture.LineFactory lines;
        try {
            lines = DevAudio.microphoneLines();
        } finally {
            System.clearProperty(DevAudio.MIC_WAV);
        }
        UtteranceDetector.Config before = new UtteranceDetector.Config(0.008, 3.0, 3, 35, 15, 15, 10, 90, 500);
        for (UtteranceDetector.Config config : List.of(before, UtteranceDetector.Config.DEFAULTS)) {
            listen(config, lines, paths, runner, pool, moonshine, speechEnds);
        }
        pool.shutdownNow();
    }

    /** Runs the microphone script through a listener with one gate, and prints when each chime and order came. */
    private static void listen(UtteranceDetector.Config config, MicrophoneCapture.LineFactory lines,
            LocalVoice.Paths paths, ProcessRunner runner, ExecutorService pool, SherpaMoonshineRecognizer moonshine,
            List<Long> speechEnds) throws Exception {
        MicrophoneCapture capture = new MicrophoneCapture(lines);
        SherpaKeywordSpotter spotter = new SherpaKeywordSpotter(SherpaKeywordSpotter.Config.of(paths.spotter(),
                paths.libraries(), paths.keywordModel(), paths.temporary()), runner, pool);
        ListenerEvents events = new ListenerEvents();
        WakeWordListener listener = new WakeWordListener(new WakeWordListener.Microphone() {
            @Override
            public AudioAvailability start(MicrophoneCapture.FrameSink sink) {
                return capture.stream(sink);
            }

            @Override
            public boolean capturing() {
                return capture.capturing();
            }

            @Override
            public void stop() {
                capture.stop();
            }
        }, spotter, moonshine, () -> false, () -> WakeWordListener.Cue.NONE, () -> System.nanoTime() / 1_000_000L,
                events, new UtteranceDetector(config));
        long opened = System.nanoTime() / 1_000_000L;
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < deadline && events.orders.size() < 3) {
            listener.update(true);
            Thread.sleep(50);
        }
        listener.shutdown();
        List<String> results = new ArrayList<>();
        for (int i = 0; i < events.woke.size(); i++) {
            results.add("chime " + (events.woke.get(i) - opened - speechEnds.get(i == 0 ? 0 : 2 * i - 1)));
        }
        for (int i = 0; i < events.orderTimes.size(); i++) {
            results.add("order " + (events.orderTimes.get(i) - opened - speechEnds.get(i == 0 ? 0 : 2 * i)));
        }
        say("gate with early head after %d quiet frames: ms after the words ended: %s; orders %s",
                config.earlyQuietFrames(), results, events.orders);
    }

    /** What a bare listener reported, with when. */
    private static final class ListenerEvents implements WakeWordListener.Events {

        final List<Long> woke = new CopyOnWriteArrayList<>();
        final List<Long> orderTimes = new CopyOnWriteArrayList<>();
        final List<String> orders = new CopyOnWriteArrayList<>();

        @Override
        public void listening() {
        }

        @Override
        public void woke() {
            woke.add(System.nanoTime() / 1_000_000L);
        }

        @Override
        public void awaiting() {
        }

        @Override
        public void order(String text) {
            orderTimes.add(System.nanoTime() / 1_000_000L);
            orders.add(text);
        }

        @Override
        public void notice(String text) {
            say("listener notice: %s", text);
        }
    }

    /** Plays a clip on the speaker at full clip volume while the default microphone records, and finds it there. */
    private static void echo(AudioPlayer speaker, Pcm clip, String what) throws Exception {
        MicrophoneCapture microphone = new MicrophoneCapture(MicrophoneCapture.systemLines(null));
        List<short[]> heard = new CopyOnWriteArrayList<>();
        List<Long> arrivals = new CopyOnWriteArrayList<>();
        AudioAvailability opened = microphone.stream(samples -> {
            heard.add(samples);
            arrivals.add(System.nanoTime());
        });
        say("microphone: %s", opened);
        if (!opened.available()) {
            return;
        }
        Thread.sleep(1_000);
        long played = System.nanoTime();
        speaker.play(clip, 1.0, what).finished().get(20, TimeUnit.SECONDS);
        long finished = System.nanoTime();
        Thread.sleep(1_500);
        microphone.stop();
        // Rebuild the timeline at 16 kHz: each delivery ended at its arrival time.
        int frame = MicrophoneCapture.TARGET_RATE / 100;
        List<double[]> levels = new ArrayList<>();
        for (int i = 0; i < heard.size(); i++) {
            short[] chunk = heard.get(i);
            long end = arrivals.get(i);
            for (int at = 0; at + frame <= chunk.length; at += frame) {
                long when = end - (long) ((chunk.length - at) * 1e9 / MicrophoneCapture.TARGET_RATE);
                double sum = 0;
                for (int j = at; j < at + frame; j++) {
                    sum += (double) chunk[j] * chunk[j];
                }
                levels.add(new double[] {(when - played) / 1e6, Math.sqrt(sum / frame)});
            }
        }
        double floor = levels.stream().filter(l -> l[0] < -100).mapToDouble(l -> l[1]).sorted().skip(
                levels.stream().filter(l -> l[0] < -100).count() / 2).findFirst().orElse(0);
        double threshold = Math.max(floor * 4, 40);
        double onset = levels.stream().filter(l -> l[0] > 0 && l[1] > threshold).mapToDouble(l -> l[0]).min()
                .orElse(Double.NaN);
        double last = levels.stream().filter(l -> l[0] > 0 && l[1] > threshold).mapToDouble(l -> l[0]).max()
                .orElse(Double.NaN);
        double peak = levels.stream().filter(l -> l[0] > 0).mapToDouble(l -> l[1]).max().orElse(0);
        say("%s at the microphone: room floor rms %.1f, peak rms %.1f (threshold %.0f); heard from %.0f ms to %.0f ms"
                + " after play(); finished() came at %d ms, so it outlasted finished() by %.0f ms", what, floor, peak,
                threshold, onset, last, (finished - played) / 1_000_000L, last - (finished - played) / 1e6);
    }

    /** Lays clips on silence: each gap in ms before the clip after it; records where each clip's speech ends. */
    private static Pcm script(List<Long> speechEnds, Object... parts) {
        int rate = MicrophoneCapture.TARGET_RATE;
        List<Short> samples = new ArrayList<>();
        for (Object part : parts) {
            if (part instanceof Integer gap) {
                for (int i = 0; i < gap * rate / 1000; i++) {
                    samples.add((short) 0);
                }
            } else {
                Pcm clip = (Pcm) part;
                short[] array = clip.samples();
                int last = array.length - 1;
                while (last > 0 && Math.abs(array[last]) < 300) {
                    last--;
                }
                speechEnds.add((samples.size() + last) * 1000L / rate);
                for (short sample : array) {
                    samples.add(sample);
                }
            }
        }
        short[] out = new short[samples.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = samples.get(i);
        }
        return new Pcm(rate, out);
    }

    /** Every wake event, with when it came. */
    private static final class Events implements LumenServices.Voice.WakeEvents {

        final Map<String, Long> at = new ConcurrentHashMap<>();
        final List<String> log = new CopyOnWriteArrayList<>();
        final List<String> orders = new CopyOnWriteArrayList<>();
        final List<String> problems = new CopyOnWriteArrayList<>();

        private void mark(String what, String text) {
            long now = System.nanoTime() / 1_000_000L;
            at.putIfAbsent(what, now);
            log.add(now + " " + what + (text.isEmpty() ? "" : " " + text));
        }

        long[] times(String what) {
            return log.stream().filter(line -> line.split(" ")[1].equals(what))
                    .mapToLong(line -> Long.parseLong(line.split(" ")[0])).toArray();
        }

        String timeline(long origin) {
            List<String> lines = new ArrayList<>();
            for (String line : log) {
                String[] parts = line.split(" ", 2);
                lines.add((Long.parseLong(parts[0]) - origin) + " " + parts[1]);
            }
            return lines.toString();
        }

        @Override
        public void listening() {
            mark("listening", "");
        }

        @Override
        public void woke() {
            mark("woke", "");
        }

        @Override
        public void awaiting() {
            mark("awaiting", "");
        }

        @Override
        public void order(String text) {
            orders.add(text);
            mark("order", text);
        }

        @Override
        public void notice(String text) {
            mark("notice", text);
        }

        @Override
        public void problem(String headline, List<String> detail) {
            problems.add(headline + " " + detail);
            mark("problem", headline);
        }
    }

    private static long ms(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    private static void say(String format, Object... args) {
        System.out.println("[voice-live] " + String.format(Locale.ROOT, format, args));
        System.out.flush();
    }
}

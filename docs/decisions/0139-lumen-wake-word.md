# ADR-0139: Lumen's wake word — local keyword spotting, confirmed by the transcript

- **Status:** Proposed, 2026-10-24, for the owner's review with the wake-word pull request.
- **Decision date:** 2026-10-24
- **Issue:** [#522](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/522)
- **Amends:** [ADR-0136](0136-lumen-ship-computer.md) D10 and D11: a third speech model and a third sherpa-onnx
  program, and a second way, besides push-to-talk, for the microphone to open.
- **Amended by:** [Amendment 1](#amendment-1-issue-526-the-chime-an-earlier-check-and-windows) (Issue #526): the
  activation chime and acknowledgement, an earlier check of a short utterance, the follow-up window judged by when the
  speech began, and the first measurements on Windows.

## Context

Lumen hears the player only while they hold push-to-talk (B). The owner wants hands-free orders: say "Lumen"
anywhere aboard, alone or before an order ("Lumen, raise shields"). The requirements are:

- detection must be entirely local, and no audio may ever leave the machine;
- the new files are downloaded only after the player approves them;
- push-to-talk keeps working;
- Lumen wakes only aboard a ship whose computer works;
- Lumen's own voice never wakes it;
- microphone failures, false wakes, turning the feature off and cleanup are handled.

ADR-0136 already runs speech through sherpa-onnx 2.0.0's own programs, outside the JVM, one process a job (D10, D11).
The Moonshine recognizer, the Java Sound capture, the Speaker and the shipboard link are all there to reuse.

## Decision

### D1. The spotter and its model

- **Model.** The wake word is spotted by the k2-fsa English keyword-spotting zipformer
  (`sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`, Apache-2.0).
- **Program.** It runs in `sherpa-onnx-keyword-spotter`, which is already in the pinned 2.0.0 `sherpa-onnx-bin`
  wheels. All six wheels were checked on 2026-10-24, so an install that has voice already has the program.
- **Keyword.** "LUMEN" in the model's own BPE pieces, as its `bpe.model` encodes it: `▁ LU M EN`. Boost 1.5,
  threshold 0.25 (D5).
- **Files.** `ModelCatalog.KWS_GIGASPEECH` fetches four files (5.7 MiB) from the author's own ModelScope repository
  (`pkufool`, of k2-fsa) at a pinned commit:
  - the int8 encoder;
  - the float decoder;
  - the int8 joiner;
  - `tokens.txt`.
- **Why not the GitHub release.** sherpa-onnx's `kws-models` GitHub release carries the same model as a `.tar.bz2`,
  which `Archives` does not read. Each file's SHA-256 on ModelScope was checked against the same file inside that
  archive and matched.
- **Allowlist.** `Downloader` adds the domain `modelscope.cn`. That covers `www.modelscope.cn` and the
  `cdn-lfs-cn-1.modelscope.cn` host its LFS files redirect to.

### D2. One process a candidate utterance, and why not a stream

2.0.0 publishes no program that reads audio from its input:

- `sherpa-onnx-keyword-spotter` reads WAV files and exits.
- `sherpa-onnx-keyword-spotter-microphone` streams, but opens the device itself through a statically linked
  PortAudio.

**Rejected: the microphone variant.** It would mean:

- a second device choice, unrelated to Java Sound's;
- no way to stop listening to Lumen's own voice except by killing the process;
- no audio from just after the wake word for the recognizer;
- a second program holding the microphone while push-to-talk does.

**Rejected: the JNI library.** It would put a native crash inside the game, which ADR-0136 D10 rules out.

**Chosen.** The capture stays in Java (`MicrophoneCapture.stream`), and the spotter runs once per *candidate utterance*:

- **Cutting utterances.** `UtteranceDetector`, an energy gate with an adaptive noise floor, cuts the stream into
  utterances. It needs 60 ms of sound to start one and 700 ms of quiet to end it, and keeps 300 ms before the start.
- **When the spotter runs.** On the first 1.8 s of a long utterance, on a loud frame, while the player is still
  speaking. An utterance whose speech ends before then is spotted whole when it ends.
- **Cost of a run.** About 1.0 s of one core and 52 MiB peak, almost all of it the model's load. It decoded 1.3 s of
  audio in 0.1 s (2026-10-24, sherpa-onnx 2.0.0, Linux x64).
- **In silence.** Nothing runs.
- **Bound.** At most one spotter or recognizer process at a time, and spotter runs at least 1.5 s apart.

### D3. Two stages: the spotter wakes, the transcript decides

The spotter matches sounds, so a word that begins like "Lumen" can trigger it. "Luminous" did in three of four voices.
A detection therefore only earns the utterance a transcription, by the same Moonshine recognizer push-to-talk uses.

`WakeWord.order` then accepts the transcript only when it opens with the wake word, after at most two fillers such as
"OK" or "hey":

- A word counts as the wake word when it is within one edit of `lumen`, after lower-casing, dropping punctuation and
  dropping a plural `s`.
- `lemon`, `looman` and `loomen` also count, because Moonshine wrote "Lemons" for one of the clips.
- The words after the wake word are the order, and they go to `LumenController.submit(order, spoken = true)`, as a
  push-to-talk transcript does.
- The wake word alone opens a 6 s window in which the next utterance is the order, with no wake word needed. The
  window holds an utterance that *began* in it, however long it then takes to be heard.
- **"Lumen … raise shields."** An utterance that ends while the one before it is still being spotted or transcribed
  is held (only the latest one). If the one before turns out to be the wake word alone, the held utterance is the
  order and is transcribed at once. Otherwise it is dropped. Without this, the order said in the second or two the
  check takes would be lost, and the window would then take the player's next words as the order.

A transcript that is not confirmed is a **false wake**. It is dropped and counted. Three false wakes within a minute
rest the wake word for 30 s, with one notice. Refusing a real order costs the player one repetition; taking a
stranger's sentence as an order could cost far more.

### D4. When it listens, and what it never hears

The Fabric client asks for the wake word, once a client tick, only while all of these hold:

- the per-player setting **Enable Wake Word** is on (off by default; a settings file from before it reads off);
- sherpa-onnx's programs, Moonshine and the keyword model are installed (Kokoro is not needed to hear); the Voice
  tab shows the `wake` plan (`LocalRuntimeService.WAKE`) for whichever of them are missing;
- the server runs the ship computer;
- the server's `ComputerView` says the player is aboard and the computer is operational;
- push-to-talk is not held, recording or transcribing.

When any condition fails, the capture is closed, work in flight is cancelled and buffered audio is dropped. An order is
checked against the same conditions when it reaches the game thread, so one heard just before the player left the
ship, or just before the computer went down, is dropped.

Push-to-talk is ticked after the wake word, so the wake word has already let go of the microphone when push-to-talk
opens it.

**Lumen's own voice.** `Speaker.speaking()` is true from a reply's request until its last clip has played. While it is
true, and for 800 ms after, nothing is listened to; an utterance Lumen starts speaking over is dropped and its
spotting cancelled. Replies, shipwide announcements and alerts aloud all speak through the Speaker, so none of them
can wake Lumen. There is no barge-in: the player cannot interrupt Lumen by voice, only with push-to-talk, which
cancels speech as before.

**Failures.**

- A microphone that will not open, or stops, is reported once and retried every 30 s. The backoff and the report
  survive the wake word pausing (for push-to-talk, a step off the ship); only turning the setting off forgets them.
- A spotter that fails three times in a row closes the capture until it is retried.
- Turning the setting off, leaving the server and closing the game each close the microphone.

Every stale result is dropped by a generation counter. The capture is stopped outside the listener's lock, because
stopping waits for the capture thread, which takes that lock to deliver frames.

### D5. The numbers it was tuned on

The test set was 36 utterances spoken by four Kokoro voices (af_heart, am_adam, bf_alice, bm_george):

- 12 held the wake word: "Lumen, raise shields.", "Lumen." and "Okay. Lumen, set course for the station.";
- 24 did not: "Lemon tea", "The women are on the bridge", "Illuminate the forward deck", "Raise shields…", "Human
  error…" and "The luminous nebula…".

Each was run clean, and again with white noise at about −24 dB against the speech's peak and 0.4 s of silence either
side.

| Boost, threshold | Wake words heard, clean | Heard, noisy | False wakes, clean | False wakes, noisy |
|---|---|---|---|---|
| 1.0, 0.25 (sherpa defaults) | 11/12 | 9/12 | 3/24 (all "luminous") | 0/24 |
| **1.5, 0.25 (chosen)** | **11/12** | **10/12** | **3/24 (all "luminous")** | **2/24 (both "luminous")** |
| 2.0, 0.20 | 11/12 | 11/12 | 4/24 ("luminous", "illuminate") | 5/24 |
| 1.0, 0.15 | 11/12 | 9/12 | 3/24 | 0/24 |

Moonshine wrote every false wake at the chosen setting as "The luminous nebula is beautiful." (or "3. The luminous
nebula is"), which D3 refuses. So no false wake in this set would have become an order.

Synthesized voices are not players' voices, and white noise is not a fight on a bridge. The real rate of missed and
false wakes on real microphones has not been measured (see Verification).

## Consequences

- With the wake word on, the microphone is open the whole time the player is aboard a ship whose computer works. The
  setting says so, and the action bar says so when it opens. Audio never leaves the machine and is never written
  anywhere except the temporary WAV each run reads, which is deleted when the run ends. The keyword file the spotter
  reads (`lumen-wake-keywords.txt`, one line naming the keyword) stays in Lumen's cache directory and holds no audio.
- The wake word is "Lumen" even when the player renames the computer. A custom wake word would need the model's
  `bpe.model` and a SentencePiece encoder in the client; that is a follow-up, not this change.
- A noisy room can keep one core busy up to about two thirds of the time, at the 1.5 s gap; a quiet room costs
  nothing. False wakes there rest the wake word for 30 s.
- No server change, no new packet and no new permission: the order is the player's own words, through the same tool
  calls and station checks as typed or push-to-talk orders.

## Review

An independent review in a separate agent context, by the same model family (AGENTS.md's bar), read the change cold
and ran the voice tests with plain `javac` and JUnit. It found three tests failing:
- the detector sent its head during trailing silence;
- `WakeWordTest.followUp` expected the order lower-cased.

It also found that an order said while the wake word alone was being checked was lost, that every pause reset the
failure backoff, and that the follow-up window was judged by when an utterance was heard rather than when it began.
All five were fixed, with tests, and re-run in `./gradlew build`. Two findings were left as they are:
- a clip the spotter rejects without a process (too short or silent) still uses up the 1.5 s gap, which the
  detector's 200 ms minimum makes rare;
- that the Voice tab hides the wake word's status line when Kokoro is missing: checked against the code, the line is
  drawn whenever the wake word's own files are present, whether or not Kokoro is.

## Verification

- **In process, on every build:**
  - `WakeWordTest`: the confirmation and stripping rules, on Moonshine's actual transcripts.
  - `UtteranceDetectorTest`: endpointing, the head, clicks, cuts, a learned hum, chunking.
  - `SherpaKeywordSpotterTest`: the command line, the padded WAV and its deletion, the keyword file, parsing,
    failures, cancellation.
  - `WakeWordListenerTest`, the orchestration:
    - wake and order, a short utterance, the follow-up window, its expiry and a sentence begun inside it;
    - an order said while the name alone is still being checked, and that held utterance dropped otherwise;
    - a refusal, false wakes and the cooldown;
    - Lumen's own voice and speaking over an utterance;
    - turning it off, the budget, microphone failure and recovery, the backoff kept across a pause, a microphone
      unplugged, spotter failures, shutdown and stale frames.
  - `MicrophoneCaptureTest` (streaming), `SpeakerTest` (`speaking()`), `LumenSettingsStoreTest` (the setting and old
    files), `ModelCatalogTest`, `DownloaderTest` and `LocalRuntimeServiceTest` (the model, the allowlist, the wake
    plan).
- **Measured by hand** (D5): the real spotter and Moonshine on synthesized clips, in this container.
- **Not verified:**
  - a real microphone and speaker in a real game client;
  - the Voice tab drawn;
  - the action-bar messages;
  - push-to-talk handing over in a real client;
  - the real-world false-wake rate.

  This container has no sound device. A real-client harness in the style of `verification/command-seat/` would need
  one.

## Amendment 1 (Issue #526): the chime, an earlier check, and Windows

- **Status:** Proposed, 2026-10-24, with the Issue #526 pull request.

### Context

The owner tried the wake word on Windows, and it never worked: every sherpa-onnx program crashed, because Windows
loaded an older `onnxruntime.dll` than the one the wheels carry. That was an installation fault, not a wake-word
decision, and its fix is described in [`docs/lumen.md`](../lumen.md) ("Installing the speech runtime on Windows"). With
it fixed, the owner asked for the wake word to feel like a starship's computer: a short chime the moment it hears its
name, and a spoken "Yes?" when the name is said alone. Measuring the pipeline on Windows also showed how long a player
waits for the chime, and two faults in the follow-up window.

### A1. The chime

- The chime plays when the spotter hears the wake word (D3's `woke`), not when the transcript confirms it. That is a
  second or more sooner, and a false wake (D5's "luminous") then costs only a chirp that nothing follows.
- It is made in code (`Chime`), so it needs no sound file or licence: 210 ms, E6 then B6, a raised-cosine rise and
  fall, peaking at -6 dBFS before the voice volume.
- Push-to-talk plays it too, as the microphone opens.
- A Voice setting turns it off (`LumenSettings.Voice.chime`, on by default).

### A2. The acknowledgement

- When the transcript confirms the name said alone, and nothing has been heard since, Lumen says "Yes?", or "Yes,
  Captain?" with the persona's form of address. "Nothing heard since" means no utterance under way and none held.
- It is synthesized ahead of time and kept for the voice, speed and form of address in use. If it is not ready, it is
  skipped rather than waited for.
- It is made ahead of time only once the settings have stood still for a second
  (`LocalVoice.ACKNOWLEDGEMENT_SETTLE_MILLIS`, counted on the client's ticks), and a synthesis still running for
  settings that have since changed is cancelled. Before, a speed slider dragged through thirty values queued thirty
  Kokoro runs, uncancellable, on the voice's two threads, and a reply waited behind them (the review of Issue #526).
- It is never said when the order has already been given ("Lumen … raise shields") or is being given.
- A Voice setting turns it off (`LumenSettings.Voice.acknowledge`, on by default).

### A3. Cues the wake word does not hear, and never a clipped order

- The chime and the acknowledgement are *cues*, heard for their length and 250 ms after (`LocalVoice.CUE_TAIL_MILLIS`)
  through one of `UtteranceDetector`'s gates, so neither can start an utterance, wake Lumen or become an order.
- **The chime: the voice band** (`Gate.VOICE_BAND`). A frame is loud only by what is left after two moving averages,
  of 12 and 8 samples at 16 kHz: 200 Hz loses 0.5 dB, 600 Hz 4.4 dB, 1 kHz 14 dB, and the chime's E6 and B6 lose 46
  and 51 dB. Its echo starts nothing, and an order begun while it sounds is heard from its first word.
- **The acknowledgement: closed** (`Gate.CLOSED`). It is speech, which a voice cannot be told from, so nothing
  starts. The stream is still watched, as it now is through Lumen's own replies and D4's 800 ms tail.
- **An utterance marked as begun over Lumen.** One that starts with less than D2's ending quiet (700 ms) since a loud
  frame heard through the closed gate would have been one utterance with that sound, so its start was not heard. It
  is never taken as the order after the name, the one thing carried out without the name: the player is told to say
  it again (`WakeWordListener.CLIPPED_NOTICE`) and the window opens afresh for six seconds. Any other such
  utterance is spotted as usual, since without its start it can wake Lumen only if what is left still opens with the
  name.
- **Why.** Before, a cue dropped the room's frames, and a frame dropped is a word lost: an order begun during the
  chime, "lower shields", was heard as "shields" and carried out (the review of Issue #526). The same held for an
  order begun over a reply's tail.
- **The cost.** On speakers whose echo reaches the microphone, an order begun less than 700 ms after the
  acknowledgement's echo died is asked for again. Waiting for the "Yes?" to end, or starting during the chime, avoids
  it.
- The noise floor is not moved while a cue sounds.
- An utterance already under way is heard to its end, so a chime that answers the head of a long sentence cuts
  nothing off.
- A cue cancels nothing in flight.
- A follow-up window open while the acknowledgement plays is held open, so the player still has six seconds when it
  ends.
- As in D4, there is no barge-in: nothing the player says over the acknowledgement or a reply is heard.

### A4. The early check

- **Before.** D2's spotter ran on an utterance shorter than 1.8 s only when it ended, after 700 ms of quiet.
- **Now.** The detector also sends what it has as an *early head* after 300 ms of quiet
  (`UtteranceDetector.Config.earlyQuietFrames`, 15 frames). So "Lumen" said alone is spotted 400 ms sooner. On the
  test script, every head came 312 ms after the speech ended, where the end came at 712 ms.
- **If the player goes on after the pause**, the utterance simply continues.
- **If the early head was not the wake word**, the whole utterance is spotted once more at its end, because the name
  may come after a pause ("Okay … Lumen, set course"). The re-spot happens:
  - at the end, while the player is still talking when the answer comes back, without waiting for D2's 1.5 s gap,
    which a short sentence had not always left (`WakeWordListenerTest.earlyHeadThenTheName`);
  - at once, without waiting for D2's 1.5 s gap, when the utterance ended with more sound in it while the early head
    was still being spotted;
  - never, when the utterance only fell quiet. So a short noise still costs one run, as before.

### A5. The window is judged by when the speech began

- D3's window takes an utterance that *began* in it.
- **Before.** The start was estimated as "now" less the clip's length. That counts the 300 ms of pre-roll and leaves
  out the trailing quiet, so an estimate made at an utterance's end was 400 ms late.
- **Now.** The detector says how long ago the utterance's first loud frame was (`sinceStartMillis`), and the window
  is judged by that.

### A6. A fault fixed

- **The fault.** An utterance whose head arrived while the name was still being checked was decided at its head, with
  nothing done, and then dropped at its end. A long order said straight after "Lumen" in one breath was lost.
- **The fix.** Such an utterance is now decided at its end. It is the follow-up when it began in the window;
  otherwise it is spotted whole, or held as D3 holds an utterance.
- `WakeWordListenerTest.orderBegunWhileTheNameIsChecked` is the regression test.

### A7. Measured on Windows

**Setup.** 2026-10-24, the owner's HP Victus 16: Ryzen 7 8845HS, 16 logical processors, Windows 11. sherpa-onnx 2.0.0
with its ONNX Runtime 1.28.2 beside the programs. The check was `LumenVoiceLiveCheck` ([`docs/lumen.md`](../lumen.md),
"Testing voice without a microphone"), fed Kokoro's `af_heart` through the WAV-microphone seam. Other agents' Gradle
builds shared the machine for part of each run, so ranges are given as idle, and loaded where it differed.

| Step | Measured |
|---|---|
| Spotter, one run, 1 thread | 0.96–1.04 s idle; 1.13–2.30 s loaded |
| Spotter, one run, 2 threads | 0.94–1.03 s idle: no gain, so D2's one thread stays |
| Moonshine, one utterance | 1.12–1.30 s idle; up to 1.8 s loaded |
| Kokoro, time to the first sentence's audio | 2.58–2.98 s idle; up to 4.6 s loaded |
| Chime after "Lumen" ended, the whole pipeline | 1.18–1.48 s in the fastest run; 1.69–2.13 s loaded |
| Acknowledgement after "Lumen." ended | 2.66 s; 3.21 s loaded |
| Order taken after its last word ended | 1.8–2.4 s |

- Almost all of a spotter run is the model's load: decoding the clip took 45 ms.
- Before A4 the gate itself added 712 ms, and now it adds 312 ms. The end-to-end runs before and after were too noisy
  under that load to show the 400 ms on their own; the gate's own times are deterministic and were traced.

### A8. Not verified

- **No person has yet spoken to it.**
- **The laptop's microphone.** Its own microphone array delivered near digital silence in every format (peaks of 1
  or 2 out of 32,768), even with its speaker playing a sentence beside it, while Windows reported the device unmuted at
  full volume. So no acoustic test, speaker to air to microphone, was possible.
- **Not measured:**
  - the real-world rates of missed and false wakes;
  - how a real echo of the chime affects Moonshine, and whether a real speaker's chime ever starts an utterance through
    the voice band (its harmonics, or a speaker that distorts it);
  - how often players start talking over the acknowledgement, and so how often they are asked to say it again.

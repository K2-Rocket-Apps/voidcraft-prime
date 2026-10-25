# Issue #526 voice work: state at hand-off (lead asked to stop: usage limit)

Branch `worktree-agent-aded57c6ebbbe1813`, reset onto `lumen/rework` (59a17eda) first: the worktree had been made
from `main`, which has no Lumen code.

## Root cause, confirmed on this laptop

- The sherpa-onnx 2.0.0 wheels unpacked as plain zips leave `onnxruntime.dll` (1.28.2) out of the programs' folder
  (`sherpa_onnx_bin-2.0.0.data/data/Scripts`). Windows searches the exe folder, then `System32` (Windows ML's
  `onnxruntime.dll` 1.17), before `PATH`, so every program loaded 1.17 and crashed with the "requested API version
  [28]" refusal, exit -1073741819. Reproduced on a copy of the owner's install; `sherpa-onnx-version` printed
  `onnxruntime version : 1.17.1` with exit 0 (so the version string, not the exit code, is the signal).
- A copy of the three DLLs beside the programs (pip's merge) fixes all programs: version 1.28.2; Kokoro, the spotter
  and Moonshine all run.
- Kokoro multi-lang v1.0 needs no espeak-ng-data in 2.0.0 (lexicon only); real synthesis verified.
- Found: this laptop's default microphone ("Microphone Array (AMD Audio Device)") delivers near digital silence
  (peak 1-2, rms 0.5) in every format, even while its speaker plays at full clip volume (system volume 16%). Windows
  reports the endpoint unmuted at 100%. Likely the driver's echo cancellation / noise suppression, or a hardware
  mute; a real spoken test is still needed. Nothing was changed in Windows settings.

## Done (compiles; unit tests pass)

- `runtime/SherpaInstall` (new): pip's merge on Windows, verified against the core wheel's RECORD SHA-256 and the
  `sherpa_onnx/lib` twin, atomic copy; repairs an old install in place, no download. `ModelCatalog`: Windows
  `libraryDirectory` = programs dir; `sherpaProgramDirectory`, `sherpaCoreDataDirectory`, `sherpaCoreRecord`.
- `LocalRuntimeService`: prepare after a speech/wake download; `prepareSpeechRuntime()`; sherpa "installed" =
  programs + libraries beside or repairable; `voicePaths()` carries the version program and the repair.
- `SherpaProcess`: no PATH on Windows (Linux/macOS unchanged); `ProgramFailedException` keeps 40 stderr lines;
  Windows NTSTATUS exit meanings.
- `voice/SherpaRuntimeCheck` (new): runs `sherpa-onnx-version`, requires ONNX Runtime >= 1.28 (API 28).
- `voice/VoiceProblem` (new): one headline + full detail for spotter/STT/TTS/playback/microphone/runtime failures
  (API refusal, crash, missing DLL, CreateProcess 2/5/206/267, timeout, silent microphone).
- `LumenServices.Voice` (additive): `Health` record + `health()` + `checkHealth(boolean again)`; `Spoken` record;
  `speak(...)` and `preview(...)` now return `CompletableFuture<Spoken>` (preview PLAYED only after the line drained);
  `useSettings(LumenSettings)`; `chime(LumenSettings.Voice)`; `WakeEvents.problem(String headline, List<String>
  detail)` (default falls back to `notice`).
- `LocalVoice`: self-test once a session before first use (prepare, version, one Kokoro line which is also the cached
  acknowledgement); wake word does not open the mic until it passes; PTT/speech wait for it; failures reported once
  per headline; slf4j logging on `voidcraft/lumen/voice`; chime on wake and PTT; acknowledgement "Yes?"/"Yes,
  <address>?" pre-synthesized per voice/speed/address; cues mute the wake word without cutting a sentence in progress.
- `WakeWordListener`: cue mute; early head (`UtteranceDetector` sends a head after 300 ms quiet, 400 ms before the
  end); follow-up window judged by the speech's true start (`sinceStartMillis`); fixed: an order whose head came while
  the name was being checked was dropped; awaiting/acknowledgement skipped when the order is already being said;
  problems keep their cause; status line notes a minute of digital silence.
- `Chime` (new, synthesized PCM), `DevAudio` (new): `-Dvoidcraft.lumen.dev.micWav=<wav>` and
  `-Dvoidcraft.lumen.dev.speakerTee=<dir>`; `AudioPlayer.tap` + labelled `play`.
- Settings: `LumenSettings.Voice.chime` and `.acknowledge` (default on, old files read on, `withChime`,
  `withAcknowledge`); fixed a class-initialization cycle (`LumenSettings.Voice` touched first crashed
  `LumenSettings.<clinit>`; LocalVoice does that at game start).
- PushToTalk default key B -> I (`LumenClientRegistrations.TALK_DEFAULT_KEY`); `VoidcraftKeyDefaultsTest`.
- `PushToTalk` / `WakeWordClient`: chime on open, readable problems with detail, settings passed each tick.
- Tests updated/added (SherpaInstall, VoiceProblem, SherpaRuntimeCheck, Chime, DevAudio, LocalVoice, listener,
  detector, settings, catalog, runtime service, the three Sherpa tests now platform-neutral).

## Commands and results

- `.\gradlew.bat :test --tests "dev.voidcraft.client.lumen.*" --tests "dev.voidcraft.adapter.fabric.client.computer.*"
  --continue`: 307 tests, 10 failed, all the pre-existing Windows-only ones (ArchivesTest, HardwareProfileTest,
  CredentialStoresTest x2, MacKeychainStoreTest x3, SecretToolStoreTest x3). Baseline before my changes failed those
  plus the three Sherpa tests.
- Live: `LUMEN_VOICE_GAME_DIR=<copy> .\gradlew.bat lumenLiveEval --tests "*LumenVoiceLiveCheck"`: PASSED. Repair on a
  pristine copy: REPAIRED (3 DLLs, 251 ms), then READY. version 32-92 ms; Kokoro time to first audio 2.6-3.0 s
  (unloaded) / 3.4-4.6 s (loaded); spotter 0.96-1.04 s (1 thread) and 0.94-1.03 s (2 threads) unloaded, so threads
  left at 1; Moonshine 1.12-1.30 s; chime and a sentence PLAYED on the default output; wake path on a WAV mic: three
  orders taken, chime 1.18-1.48 s after "Lumen" ended, acknowledgement 2.66 s; preview PLAYED, first sentence 3.6 s.
  The gate's own delay is 312 ms (was 712 ms) by trace; end-to-end A/B runs were too noisy under the other agents'
  builds to show it cleanly.

## Follow-up after the merge into lumen/rework (7c56c9f0)

- docs/lumen.md voice sections, ADR-0139 Amendment 1 and the AGENTS.md pointer written.
- Push-to-talk's silent-microphone headline is now "The microphone gives only silence: check Windows' input device,
  its level and noise suppression.", only for a key held 1.5 s or more with every sample within 8 of zero
  (`LocalVoiceTest.quietIsNotSilent` checks a quiet room is not flagged).
- `checkFormat`: only the menu classes' long lines remain (ControlsPage, DownloadPlanRows, LumenCloudPage,
  LumenVoicePage; not this part's files). `checkArchitectureSources`: clean. Lumen + computer tests: 367 run, 9 failed,
  all the known Windows-only ones.

## Still not done

- No real spoken microphone test (the laptop mic gives near silence; see above). No Minecraft launch (as instructed).
- No independent review of this change.

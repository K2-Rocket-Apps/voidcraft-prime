# Issue #526, GPU part: state at hand-off

- **Branch:** `worktree-agent-a997ab36e922fcce8`.
- **Base:** `lumen/rework` 59a17eda. The lead has since added 88db6d79; the only overlapping file is `docs/lumen.md`.
- **Commits:** 61384bd0 (code), 1992bb0a (docs), 55d589cb (review fixes, part 1), and this file.
- **Not pushed.** No `llama-server` is running: `tasklist` found none.

## Done

- **GPU scan** (`runtime/GpuProbe`, `HardwareProfile`). Every adapter is read in bounded helper processes, 20 s each
  and off the game's threads, and cached until rescanned:
  - Windows PowerShell gets a script on stdin that reads CIM and the driver's 64-bit `qwMemorySize`;
  - `nvidia-smi` gives memory, free memory and the driver;
  - `vulkaninfo --summary` gives what Vulkan exposes, discrete or integrated;
  - Linux keeps sysfs.
- **Recommendation** (`ModelCatalog.recommend`/`chooseGpu`, `Recommendation.GpuPlan`/`AdapterVerdict`).
  - It plans by measured VRAM need (E2B 1,605 MiB, E4B 3,150 MiB; 12B about 7,550 MiB, estimated) and free memory,
    keeping llama.cpp's 1 GiB margin: every layer, part of them, or none.
  - The discrete GPU is chosen whichever adapter draws the game. An AMD integrated GPU is used only when no discrete
    GPU can take the model (measured 4.4 to 4.7 times the processor's prompt rate). Intel integrated is not measured,
    so it stays on the processor; Arc discrete GPUs are used.
  - Each adapter gets a reason.
- **Backend honoured** (`LocalRuntimeService.choose`, `resolveDevice`).
  - `installedLlama()` is gone; the recommended build wins.
  - Plans `runtime-cpu`, `runtime-vulkan` and `runtime-metal` fetch one build each.
  - A missing build is refused, naming its plan.
  - New `LumenSettings.Local` fields `backend`, `device` and `gpuLayers` are stored as `localBackend`, `localDevice`
    and `localGpuLayers`. Older files read as AUTO.
- **Launch.**
  - `llama-server` gets `-lv 4`, `--device VulkanN` (from `--list-devices`) and `-ngl auto|N`, or `--device none -ngl 0`.
  - The projector is no longer loaded or downloaded; it cost 738 MiB of VRAM, measured.
- **Read-back** (`LlamaStartup`; the `SystemProcessRunner` 128 KiB head buffer).
  - The device used, layers offloaded and GPU buffers are read from the startup log. The processor build's "offloaded
    43/43" is not counted as GPU use.
  - `LocalRuntimeService.runState()`/`status()` report it.
- **API for the UI** (defaults on `LumenServices.LocalRuntime`): `advice()`, `adviceReasons()`, `adapters()`,
  `scanNotes()`, `scanning()`, `rescan()`, `backends()`, `devices()`, `runtimePlan(Local)` and `runState()`. The UI
  agent was told. Nothing in the UI calls them yet.

## Commands run (Windows, JDK 17.0.20)

- `.\gradlew.bat checkFormat checkArchitectureSources :test --tests "dev.voidcraft.client.lumen.*" -x checkCommandChairs --continue --dependency-verification=lenient`
  - Both gates are clean.
  - 296 tests ran and 12 failed. All 12 are the lead's pre-existing Windows-only baseline: ArchivesTest,
    CredentialStoresTest x2, MacKeychainStoreTest x3, SecretToolStoreTest x3, Sherpa* x3.
  - Every suite I changed or added passes: GpuProbeTest, LlamaStartupTest, HardwareProfileTest, ModelCatalogTest,
    LlamaServerSupervisorTest, LocalRuntimeServiceTest, LumenSettingsStoreTest, SystemProcessRunnerTest.
  - HardwareProfileTest's sysfs test now passes on Windows: it had used a directory name with a colon.
- **The live check, with the classes on the class path:**
  `java -cp build\classes\java\client;build\classes\java\test;build\subprojects\voidcraft-model\classes\java\main dev.voidcraft.client.lumen.runtime.LumenRuntimeLiveCheck gpu <empty scratch dir> "%APPDATA%\ModrinthApp\profiles\Fabric 1.20.1\voidcraft\lumen\models\gemma-4-e4b\gemma-4-E4B-it-Q4_0.gguf" "...\lumen\bin\llama\llama-b11840-windows-x64-cpu\llama-server.exe"`
  - It ran with exit 0 at commit 61384bd0, before the review fixes. Its results are in `docs/lumen.md` under "Live on
    a GPU".
  - Scan: 1 s. The RTX 4070 Laptop GPU read as discrete with 8,188 MiB, and the Radeon as integrated.
  - Startup: "offloaded 43/43 layers to GPU" on Vulkan0. llama.cpp projected 3,150 MiB, and Windows' counter gave the
    process 3,170 MiB dedicated.
  - Speed on a 2,152-token prompt (prompt / generation, tokens/s):
    - RTX 4070 Laptop GPU: 3,374 / 59.6;
    - Radeon iGPU with `--device Vulkan1`: 502 / 17.6;
    - processor build: 113 / 12.1.
  - A tool call came back as `set_shields {"power_percent":100,"raised":true}`.
  - A request without the launch key got HTTP 401. No prompt text was in the log.

## Not done (review findings still open)

1. **Stop during a start is lost.** `startServer` waits up to 60 s for the scan and 30 s for `--list-devices` before
   it sets `server`, so a `stop()` in between is lost. Add a stop counter and check it after each wait and before
   assigning, under one lock.
2. **No device name for Metal or placeholders.** `choose()` must pass no device name for Metal, nor a placeholder
   ("Apple silicon (Metal)", "AMD GPU", "Intel GPU", "NVIDIA GPU"). `devices()` must not offer those either; today
   every Mac start adds a spurious "llama-server does not list ..." note.
3. **Not-advised verdicts drop the GPU.** `ModelCatalog.notAdvised` should keep a GPU plan for E2B. An 8 GiB Apple
   silicon Mac and "try anyway" on a GPU machine otherwise run on the processor.
4. **`resolveDevice` mismatches.**
   - It should accept a llama.cpp id ("Vulkan1").
   - Among identical names it should pick the device with the most free memory.
   - It must not substring-match a name the player chose: today "RTX 3080 Ti" maps to "RTX 3080".
5. **`runState` and set layers.** It should call `startup.shortfall(OptionalInt.of(layers))` when the player set a
   layer count.
6. **Automatic ignores the player's device and layers.** When the recommendation is the processor, AUTO drops a
   named device or layer count without a note. Add one.
7. **Smaller review items:**
   - Move `GpuProbe.Tools.find` off the client-init thread into the scan, and make `onPath` lazy.
   - Clear `LlamaServerSupervisor.startup` when a crash is detected.
   - nvidia-smi name matching needs a single-unmatched or contains fallback.
   - `INTEL_ARC_DISCRETE` takes integrated B3xx parts as discrete; use `a\d{2,3}m?|b[5-9]\d{2}`.
   - Strip U+FEFF in `GpuProbe.clean`.
   - Raise `SCAN_WAIT_SECONDS` to about 90 s: the worst-case scan is about 78 s.
8. **The PowerShell stdin path is not verified live.** It was only checked by hand with a Java `ProcessBuilder`
   (exit 0, both adapters), not through `LumenRuntimeLiveCheck scan` after 55d589cb. Re-run `... LumenRuntimeLiveCheck
   scan <dir>`.
9. **Docs.** `docs/lumen.md` still says the AMD integrated GPU is used "only when it is the only GPU", gives "4.7
   times", and describes the override as if the UI had it. Fix the wording, and rebase onto `lumen/rework` 88db6d79,
   which also edits that file.
10. **UI.** The settings controls for backend, device and layers, and the adapter, advice and run-state cards, are not
    wired; that is the UI and lead's work.
11. **Observed, not changed: the prompt cache.** b11840 keeps a prompt cache of up to 8,192 MiB of RAM by default
    (`--cache-ram`), which the RAM recommendation does not count.

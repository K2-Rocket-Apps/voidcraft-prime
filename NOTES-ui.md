# Issue #526 UI part: state at hand-off (stopped on the lead's request)

Branch `worktree-agent-a15f1355394271780`, rebased on `lumen/rework` 00329dc1 (not yet on 88db6d79).

## Done (compiles; pure tests pass)

- **Voidcraft key** on the title screen and pause menu (`client/menu/VoidcraftMenuRegistrations`,
  `VoidcraftMenuButton`), placed by `client.menu.MenuButtonPlacement` (pure, tested) in the first free slot; re-checked
  on the first frame in case another mod adds a key later. No Mod Menu, no mixin.
- **`VoidcraftMenuScreen`**: opaque holo panel, left navigation (Lumen: General, AI, Cloud AI, Local AI, Voice;
  Accessibility; Controls; About), scrolling page column (`MenuForm`, `VoidcraftMenuLayout` pure + tested), Tab/Enter/
  Escape, focus scrolls into view, every text line fitted or wrapped (`UiText`), cut lines have the whole text as a
  tooltip. Holo widgets: `HoloTextField`, `HoloSlider`, `HoloToggle`, existing `HoloDropdown`/`HoloButton`.
  All of the old `LumenSettingsScreen` logic moved into the pages; `LumenSettingsScreen` is deleted.
- **Settings before a world**: `LumenClient.settings()` loads on first use keyed by `getUser().getProfileId()`
  (`ProfileSettingsFile` adopts the newest earlier `<uuid>.json`, by copy); `joined()` uses them. Only the settings
  part of `LumenClient` changed.
- **Bridge**: Settings key and setup forms gone from `ComputerStationScreen` and `LumenOverlayScreen`. New shared
  `StationHeader` (computer name, `view().shipName()`, status parts, "Running:" = COMPUTER-held consoles from
  `catalog().consoles()`, activity pill LISTENING/THINKING/EXECUTING/SPEAKING/IDLE via `ComputerActivity`).
  `LumenChatPanel` rewritten on `ChatItems` (pure, tested): conversation in a speaker gutter, TOOL+RESULT folded to one
  line "tool · values → word" with click-to-expand detail, errors/notices headline + expander, AI-off banner with the
  "Voidcraft → Lumen" hint. `ComputerControlPanel` reads `catalog().consoles()`, Take/Take over/Hand back call
  `computer_take_control`/`computer_release_control` with `{"console":...}` only; it folds away (`StationLayout`).
- `LumenSettings.Local.withModel/withThinking/withThreads` added with the GPU agent's exact signatures; on merge take
  the GPU agent's `LumenSettings`.
- Lang: ~250 keys added in `en_us.json`, retired keys removed. `VoidcraftMenuLangKeysTest` covers enum-built keys.

## Real-client evidence (this laptop, hidden window)

`scripts/lumen-ui-smoke.py` + `verification/lumen-ui/LumenUiWitness.java.txt`.
- **menu phase: all checks PASS** (title + 8 pages at 1920x1080@4/@3/@2 and 1280x720@2, every scroll position
  audited, 0 failures; Tab walks 14 stops; a name typed on the title-screen menu is saved). Frames I looked at are in
  `verification/lumen-ui/frames/` (JPEG).
- **world phase: NOT finished.** Settings carried over to the next launch's fresh profile (PASS) and the Endeavour
  spawned (PASS), but "the Computer Station opens" FAILED at all three sizes; not yet diagnosed (look at
  `build/reports/lumen-ui/world.log` for `LUMENUI STATION`; likely the tp/use timing in `station()` or the
  ship-local origin). So the station, overlay and pause-menu frames were NOT captured or reviewed.

## Not done

- World-phase capture/review of Computer Station, overlay, pause menu (see above). README for `verification/lumen-ui/`.
- The speech runtime's health line with an installed runtime (READY/FAILED and its Details) was not photographed:
  the witness's game directory has no speech download, so the page shows the download plan instead.

## Second pass (on lumen/rework 7c56c9f0, with the voice and GPU work merged)

- `LumenVoicePage`: activation chime and "answer its name" switches (`withChime`/`withAcknowledge`); the runtime
  check line from `Voice.health()` with its detail behind a Details key (`MenuForm.details`) and a Check again key;
  `checkHealth(true)` after a speech or wake download ends (`DownloadPlanRows` after-download hook); Preview reports
  the `Spoken` outcome `preview(...)` returns, with its detail behind Details. Push-to-talk help names the bound key.
- `LumenLocalPage`: `advice()`/`adviceReasons()`, each adapter (`adapters()`) with what was decided for it, the scan
  notes behind Details, a Scan again key; Runs on (`backends()`), GPU (`devices()`, Automatic first) and GPU layers
  (Automatic, 0 to 99, all) persisted through `withBackend`/`withDevice`/`withGpuLayers`; the backend's runtime build
  (`runtimePlan`) listed when the model's own plan would not fetch it; the Runtime card from `runState()` (detail rows
  only while the model runs). `LumenMachine` is deleted.
- Witness: `scripts/lumen-ui-smoke.py --phases menu --sizes 1920x1080@4,1280x720@2 --sections LUMEN_VOICE,LUMEN_LOCAL`
  passed every check (every scroll position audited, 0 failures); frames refreshed in `verification/lumen-ui/frames/`.
- Gates: `checkArchitectureSources` clean. `checkFormat` still fails on six lines outside the UI files
  (`LumenServices.java:439`, `LocalRuntimeService.java:559`, `LocalVoice.java:56` and `:793`, `VoiceProblem.java:221`,
  `VoiceProblemTest.java:26`). `:test --tests "dev.voidcraft.client.*" --tests "dev.voidcraft.adapter.fabric.client.*"`:
  1945 tests, 9 failed, all the known Windows-only ones (ArchivesTest, CredentialStoresTest x2, MacKeychainStoreTest
  x3, SecretToolStoreTest x3).

## Commands run

- `.\gradlew.bat classes clientClasses --dependency-verification=lenient --console=plain` (compiles)
- `.\gradlew.bat :test --tests "dev.voidcraft.client.menu.*" --tests "dev.voidcraft.client.lumen.ui.*" --tests
  "dev.voidcraft.client.lumen.settings.*" --dependency-verification=lenient` (42 tests, 0 failures, before the
  StationLayout "running" change; that test was updated but not re-run)
- `.\gradlew.bat runClient` once (killed) to write Loom's arg file; subproject jars rebuilt with
  `:voidcraft-<module>:jar` before the world phase (the arg file runs them from `build/subprojects/*/libs`).
- `python scripts/lumen-ui-smoke.py --phases menu` / `--phases world` (JAVA_HOME = Temurin 17).

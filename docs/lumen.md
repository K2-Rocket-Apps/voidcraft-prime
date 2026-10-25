# Lumen, the ship computer

Lumen is the ship's computer: a conversational assistant that reads your ship and commands it through the same
consoles, controls and server checks a crew uses. It is designed in
[ADR-0136](decisions/0136-lumen-ship-computer.md) (the computer, its tools, the client),
[ADR-0137](decisions/0137-computer-control-yielding-claims-and-the-shipboard-link.md) (yielding console claims),
[ADR-0139](decisions/0139-lumen-wake-word.md) (the wake word) and [ADR-0140](decisions/0140-every-ship-its-own-computer.md)
(every ship her own computer).

Every ship has her own computer, with a seat of its own at her Computer Station. When her crew give it an order it
carries it out through the ship's own consoles, decided by the server exactly as a crew member's key press would be,
and what it starts keeps running after they walk away. A model only chooses which requests to make; the ship decides
every one.

## The blocks

| Block | What it does |
|---|---|
| `voidcraft:computer_core` | The ship computer. It runs while at least one core is intact and powered: 8 W, fed when a conduit, generator, reactor, storage or breaker touches one of its faces. A damaged core keeps working; a destroyed or unpowered one does not. With no working core Lumen is silent and every console still works by hand. |
| `voidcraft:computer_station` | A shared console with the `voidcraft:computer` role. It holds COMMAND and VIEWSCREEN, and is where the ship's own computer seat sits (ADR-0140): from it the computer takes the controls of any console nobody sits at. Right-click it to open the Computer Station screen. |

## The Computer Station

The screen has Lumen's conversation on the left and the ship's consoles on the right.

- **Consoles panel.** Each console role (Helm, Tactical, Operations, Engineering, Science, Damage Control) is shown as
  Free, Crewed, Automation, Yours, Captain or Other station, with a key:
  - **Take** claims a free console's controls for this station.
  - **Override** (pressed twice within four seconds) stands down ENGAGE ALL or a kept course holding the console, then
    takes it.
  - **Hand back** returns the controls.
- **Input line.** Type to Lumen, or type a tool's name for the typed console (below).
- **Settings, Clear, Cancel.**

You never need a model to use the station: the panel and the typed console do everything Lumen can.

## The ship's own computer (ADR-0140)

Every ship with a working computer and a Computer Station has one computer seat of her own at that station. It belongs
to the ship, not to whoever spoke to it:

- **You give the order, it is carried out.** Say "Lumen, follow that corvette, raise shields, and prepare the tractor
  beam" from anywhere aboard. The computer reads the sensors, selects the corvette as the Helm's target, orders the
  autopilot to follow it, raises shields and designates the corvette for the tractor beams. Each step is one audited
  command; it takes the consoles it needs as part of the order and does not ask whether it may.
- **It works through your console when you are at one.** Seated at Tactical, "raise shields" is your own key press.
  For the rest it uses its own seat.
- **A console somebody sits at is never taken.** The computer says who has it. A crew member who sits down at a
  console, or presses one of its keys, gets its controls back at once; per domain, so an Operations officer who sits
  down takes the beams back and leaves Tactical's guns with the computer.
- **An order outranks the ship's own automation.** If ENGAGE ALL or a kept course holds a console an order needs, the
  computer stands it down, as a crew member's key press there would, and says so.
- **The Captain's claim takes a console from the computer, never the other way round.**
- **What it starts keeps running.** A course, a beam or an engagement goes on after you stand up, leave the ship or
  log out, until a crew member takes that console, another order changes it, or her computer stops.
- **When the computer stops working, every console it took goes back that tick, and its seat closes.**
- **Nothing is claimed on a match ship.**

### Each ship, her own computer

The Endeavour's computer is not the Cosco's. Every ship's computer keeps its own conversation, its own chat log and its
own history, and the screen header names the ship. Walk from one ship to another and Lumen switches to the new ship's
computer the moment the server places you aboard her: an order still in flight aboard the first is cancelled, its
answers stay in the first ship's log, and nothing meant for her is carried out aboard the second (the server refuses
it, ``WRONG_COMPUTER``). Come back and the first ship's conversation is where you left it. Two ships with the same name
are still two computers.
## Talking to Lumen

- **G** opens Lumen from anywhere aboard, or over any console without closing it.
- **B** is push-to-talk, once you turn it on in Lumen's settings.
- **"Lumen"** wakes it hands-free, once you turn on **Enable Wake Word** (see [The wake word](#the-wake-word)).
- Both keys can be rebound under *Voidcraft: Lumen ship computer*.

Lumen can do the same wherever you are aboard: it works through the ship's own computer seat, or through your console
when you sit at one that has the controls an order needs. A ship with a computer but no Computer Station (the Halcyon,
the hangar shuttle) acts only through the seat you sit in.

### The typed console

A line starting with `/`, and every line when no model is set up, is a tool command, run with no model:

```
help                              list every tool (unavailable ones in brackets)
help autopilot_order              describe one tool and its arguments
sensor_contacts                   a tool with no arguments
helm_set_throttle 40              a tool with one required argument
autopilot_order mode=follow standoff_m=80
announce_shipwide text="All hands, brace for impact"
autopilot_order {"mode":"hold"}   JSON works too
```

A unique prefix of a tool's name is enough.

## Settings (client-side, per player)

Settings are kept on your own machine in `config/voidcraft-lumen/<your-uuid>.json`, and never sent to a server. Your
conversation with each ship's computer is kept in `voidcraft/lumen/history/<your-uuid>/<server>/<computer>.json`, one
file per ship and words only, unless you turn history off, which deletes that server's files. `<server>` is a hash of the
server's address and `<computer>` the number the server gives that ship's computer, so neither names anything. A
history kept per server before ADR-0140 is not read: it cannot be told apart by ship.

- **Answers from**: typed console only (the default), a local model, or a cloud model.
- **Cloud**:
  - Gemini, OpenRouter, or your own OpenAI-compatible HTTPS endpoint, with a model id.
  - Your API key is stored in the operating system's credential store (macOS Keychain, Linux Secret Service via
    `secret-tool`, Windows DPAPI), or for the session only when none is available. It is never written to the
    settings file.
  - **Consent.** A cloud model is used only after you agree, per provider, to what is sent:
    - *Sent:* your words, Lumen's answers, the tool list, and tool answers, which describe what your own station can
      see.
    - *Never sent:* your Minecraft account, the server's address, or any audio.
    - You can withdraw consent at any time.
  - **Rate limits.**
    - A free key runs out quickly: on 2026-10-24, Gemini's free tier allowed 20 requests a day for `gemini-2.5-flash`,
      and one order takes one request per step (a follow, shields and tractor order is about eight).
    - When the provider says to wait 30 s or less, Lumen waits and asks again, at most twice an order. It notes
      "The model is busy" in the chat.
    - A longer wait, such as a spent daily limit, ends the order at once with when the limit lifts.
- **Local**: runs Gemma 4 through `llama-server`, outside the game (see below).
- **Voice**:
  - Spoken replies, push-to-talk, the voice, speed (0.5x to 2.0x), volume, subtitles and a preview.
  - **Enable Wake Word** (off by default), with its own download and a live status line.
- **General**:
  - The computer's name, how it addresses you, its tone, your standing instructions, alerts aloud, and keeping history.

## Local inference

A local model runs in its own process (`llama-server` from llama.cpp b11840), never inside the game's JVM. Lumen's
settings show this machine's hardware and recommend a Gemma 4 model that fits.

Nothing is downloaded until you have seen every file, its source, size and licence, and pressed *Approve download*.
Every file is checked against its published SHA-256 before use. Files live under `voidcraft/lumen/` in your game
directory.

Each launch of `llama-server` requires its own random key, passed in its environment, so no other program on your
machine can use your model. The local model's threads are capped to leave cores for the game. *Think first* is off by default because it is several
times slower on a CPU.

### GPUs

- **What is scanned.** The first time the settings show local inference, Lumen lists every graphics adapter. It runs
  the system's own tools as helper processes, each stopped after 20 s, and never inside the game:
  - On Windows, PowerShell, given a fixed script on standard input, reads each display adapter and the driver's own
    64-bit memory figure. WMI's figure stops at 4 GiB.
  - `nvidia-smi` reports NVIDIA memory, free memory and the driver.
  - `vulkaninfo --summary` reports which GPUs Vulkan exposes, and whether each is discrete or integrated.
  - Linux keeps its `/sys/class/drm` reading.

  The tools are looked for when the first scan runs, not when the game starts. The result is kept until you
  rescan. A start waits for a scan that is still running, for at most 90 s, longer than its worst case of 78 s.
- **What is recommended.**
  - The model goes on a discrete GPU Vulkan exposes, whichever adapter draws the game.
    - Every layer goes there when its need fits in the GPU's free memory with llama.cpp's 1 GiB margin to spare;
      otherwise part of them do.
    - Free memory is read only from `nvidia-smi`. For other GPUs the plan uses total memory, and says so.
    - Measured with b11840's Vulkan build: E2B needs 1,605 MiB and E4B 3,150 MiB. 12B's 7.4 GiB is an estimate.
  - An AMD integrated GPU is used when no discrete GPU can take the model.
    - On a Radeon 780M it read a 2,152-token prompt 4.4 to 4.7 times as fast as the processor build, in two runs each.
    - It wrote 1.45 to 1.6 times as fast.
  - Intel's integrated graphics were not measured, so the processor build is planned for them. Intel's discrete Arc
    GPUs are used like any other discrete GPU.
  - macOS on Apple silicon uses Metal. Lumen's catalog has only a processor build for macOS on Intel, and for Windows
    and Linux on ARM.
  - When local inference is not advised, the GPU stays in the advice: a model you try anyway still runs on it.
  - Each adapter is listed with why it is or is not used.
- **The override.** The Voidcraft menu's Local AI page keeps three settings. Your settings file stores them as
  `localBackend`, `localDevice` and `localGpuLayers`; a file written before them reads as Automatic.
  - *Backend*: Automatic, CPU, Vulkan or Metal.
  - *Device*: a GPU by its driver's name.
    - Two identical cards are told apart by `llama-server`'s id, such as `Vulkan1`, once a start has listed them.
    - A name you choose must match exactly: a missing "RTX 3080 Ti" is never taken to be a present "RTX 3080".
    - Metal has one GPU, so no device is chosen on a Mac.
  - *GPU layers*: Automatic, or a number for `-ngl`. Automatic lets llama.cpp fit the layers to free memory when it
    starts; a number you set is not reported as a shortfall.
  - Automatic on a machine the advice keeps on the processor says so if you set a device or a layer count.
  - A choice whose build is not downloaded is refused, with the plan that fetches it (`runtime-vulkan`,
    `runtime-cpu`). Another build is never run in its place.
  - The multimodal projector is not loaded or downloaded. Lumen sends the model text only, and the projector took
    738 MiB of GPU memory.
- **What really happened.** `llama-server` runs with `-lv 4`, and its startup log is kept apart from the rolling
  log.
  - The status reads from it the device the model went to, how many layers are on the GPU, and the GPU memory they
    hold, beside the model and backend. If a GPU was asked for and the model is not wholly on it, the status says
    why.
  - After a crash, nothing is reported until the restarted server's own log is in.
  - Stop takes effect at once, even while a start still waits for the scan or the device list: nothing is launched
    after it.
- **Not changed.** `llama-server` b11840 keeps a prompt cache of up to 8,192 MiB of main memory by default
  (`--cache-ram`). Lumen leaves it at that, and its memory advice does not count it.

## Voice

Speech recognition (Moonshine through sherpa-onnx) and speech synthesis (Kokoro through sherpa-onnx) run on your
machine, outside the game. Only the transcript of what you said goes to your model; no audio leaves your machine.

## The wake word

With **Enable Wake Word** on (Lumen's settings, Voice), you need not hold B. Aboard your ship, say **"Lumen"**:

- **"Lumen, raise shields."** The words after the name are the order, as if you had said them with push-to-talk.
- **"Lumen."** On its own, the action bar says Lumen is listening, and whatever you say in the next six seconds is the
  order. You need not wait for the prompt: "Lumen … raise shields", with a pause, works too.
- **"OK, Lumen, …"** or **"Hey Lumen, …"** works too. The name must come first, after at most two such words.

When it listens:

- Only while you are aboard a ship whose computer is operational. Anywhere else the microphone is closed.
- Not while you hold push-to-talk, which works exactly as before and has the microphone while it is held.
- Never while Lumen is speaking, nor for a moment after, so its own replies, announcements and alerts cannot wake it.
  You cannot interrupt Lumen by voice; push-to-talk still cuts it off.

Everything happens on your machine. A small keyword model listens for the name (sherpa-onnx's keyword spotter, run as
its own program outside the game, like Moonshine and Kokoro). When it hears something like "Lumen", Moonshine
transcribes the sentence. The sentence is used only if it really starts with "Lumen". No audio is sent anywhere. The only audio written is a temporary clip each check reads, which is deleted straight
after (beside it stays a one-line file naming the keyword).

**The download.** The wake word needs the keyword model, about 6 MB: four files from the model author's ModelScope
repository, each checked against its published SHA-256. It also needs the speech runtime and Moonshine, if you do not
have them yet. Turning the setting on shows the files on the Voice tab, and nothing is fetched until you press
*Approve download*.

**When it goes wrong:**

- **A microphone that will not open, or is unplugged.** Lumen says so once in its chat and tries again every 30
  seconds; push-to-talk and typing keep working.
- **Something that only sounded like "Lumen".** "Luminous" is the usual culprit. It is ignored, and counted on the
  status line. Three in a minute rest the wake word for 30 seconds, with a note in the chat.
- **The spotter failing three times in a row.** The microphone is closed until the next retry.
- **Turning it off.** The microphone closes within a tick, and anything heard but not yet acted on is dropped.

**What it costs.** Nothing in silence. Each sentence it checks costs about a second of one processor core, at most
one at a time and at least 1.5 seconds apart.

The wake word is always "Lumen", even if you rename the computer.

## Alerts

With *Alerts aloud* on, Lumen raises the ship alert your HUD already shows when its severity rises: at most one every
six seconds, never the same alert within a minute, and only while the ship's computer works.

## Multiplayer

- Every answer goes only to the player who asked. Lumen's tools answer only from what the ship computer's own seat is
  sent, as any console is: its own sensor picture, and the readouts of the consoles whose controls it holds.
- Any crew member aboard can give a ship's computer orders; each player's own model (or typed console) decides which
  requests to make, and the ship decides every one. Two players on two ships talk to two computers.
- Shipwide announcements (`announce_shipwide`) need a station holding COMMAND (Captain, Conn, Computer Station). They
  go to everyone aboard, and each player's own client speaks them.

## Server operators

- `config/voidcraft-lumen.properties`:
  - `enabled=false` switches the ship computer off;
  - `link=false` lets the computer answer only a crew member at a Computer Station or a console, rather than anywhere
    aboard.
- The same switches as system properties: `-Dvoidcraft.lumen=off` and `-Dvoidcraft.lumen.link=off`.
- With the computer off, every console works as before.
- Lumen sends no request to any model from the server. Inference happens on each player's own machine, or at the cloud
  provider they chose.

## Fitting a ship with a computer, and retrofitting one

Lumen works on a ship only while that ship's computer is `OPERATIONAL`: at least one intact
`voidcraft:computer_core` served watts by her power network ([ADR-0136](decisions/0136-lumen-ship-computer.md)
D2). The Computer Station (`voidcraft:computer_station`, D3) is the computer's own console. Placed blocks are the
whole of it, so a ship gets a computer the way she gets any other fitting.

### What the built-in ships carry

Every built-in hull a player crews was fitted by the Lumen computer fit-out. Each core is fed by the ship's own
network, the same way her other powered fittings are. Coordinates are ship-local, relative to the hull's plate
centre (`+z` the bow, `+x` port).

| Ship | Computer core | Computer Station | Proven in process by |
|---|---|---|---|
| *Endeavour* (`EndeavourHull`) | one, standing on engineering's deck against the port wall at (6, 2, −4): the `z = −4` branch conduit runs under it and up the wall beside it | one, on the bridge's port wall at (5, 2, 12), between the instrument viewport and Engineering | `SandboxScenarioIntegrationTest` |
| *USS Strake* (`StrakeHull`) | one, in engineering's aft row at (1, 2, −36), beside the middle storage block, on the plant's own deck conduit aft of the series breaker | one, on the bridge's port wall at (4, 2, 29), between the viewport and Engineering | `StrakeReadinessIntegrationTest`; `StrakeHullTest` holds it on the plant's network and the breaker still in series |
| *USS Cosco* and *USS Tempest* (`CoscoHull`, both profiles) | two, on the floor of the saucer's Computer Core room (Cosco deck 7, Tempest deck 5), six cells apart and clear of its columns: one on bus A, one on bus B, so either bus keeps the computer running alone | one on each bridge, opposite Damage Control | `SandboxCoscoIntegrationTest` and `SpawnTempestCapitalTest` (`./gradlew capitalScenarioTest`); `CoscoSystemsReservationTest`, `CapitalHullCountsTest` and `CoscoOutputPinTest` on every build |
| *Halcyon* (`HalcyonHull`) | one, in engineering's deck at (1, 0, −8), beside the spine | none: her one seat is the Conn, whose role holds every domain, so her pilot talks to Lumen from it ([`halcyon.md`](halcyon.md)) | `SoloScenarioIntegrationTest`; `HalcyonHullTest` holds it on the reactors' network |
| Hangar shuttle (`ShuttleHull`) | one, in the belly at (−1, 0, −1), on the spine and the midships conduit | none: her one console is the Helm | `HangarServiceTest`, after a launch |
| *Tender* (`TenderHull`) | one, in the pod bay's deck at (−13, 0, −1), on the hatch's feed from the pod bay's reactor | none: she has no bridge, and her crew work consoles at her bays | `HangarServiceTest` |

The Halcyon's, the shuttle's and the Tender's cores each took a cell of deck or belly, one block for one, so those
hulls' block counts, masses and seals are what they were (and the shuttle's docked shell is unchanged). The
Endeavour, the Strake and the two capital hulls each gained the blocks their cores and stations stand in; their
pinned counts were re-taken with the reason (`StrakeHullTest`, `StrakeCombatComparisonTest`,
`CapitalHullCountsTest`, `CoscoOutputPinTest`, [`uss-strake.md`](uss-strake.md), [`uss-cosco.md`](uss-cosco.md),
[`uss-tempest.md`](uss-tempest.md)).

**Hulls left without a computer, on purpose.** The sandbox's target drone and the escape pod nobody crews carry
neither block (`SandboxScenarioIntegrationTest` and `HangarServiceTest` assert `NO_CORE`). Nor do the scripted
enemy hulls (`ScenarioHulls`' warship, raider, bastion, gunboats, corvettes and torpedo boats) or the measuring hull
(`ScaleProbeHull`). No player boards them in any scenario, and their crews are scripted server seats. A core there
would be an 8 W load and a damage target with no crew to give its computer orders. The data-driven survey skiff (`data/voidcraft/space/vessels/survey_skiff.json`) is not fitted either: changing a
vessel template changes what ADR-0111's vessel ledger is built from, and that is a separate change.

A Cosco built at a test length too short for her Computer Core room (the 200- and 230-long hulls the pins use)
carries no core, and her plan names it among its omissions: "she has no Computer Core room to hold the ship
computer's cores".

### Ships already in a saved world

A ship built before the fit-out keeps loading and working exactly as she did. She has no core, so her computer
answers `NO_CORE` and Lumen tells her crew there is no computer core. Every console still works by hand. Nothing
needs a migration. What was checked:

- **Component files.** A ship's component records are written by the generic `ComponentCodec` by type id, at the
  same schema version (3). An old ship's file names no computer type, and a core's record is that same generic
  record, re-derived from the block after a restart (D2). Nothing new is persisted for the computer.
- **Availability is never stored.** `ShipComputers` answers from the component index and the last power
  allocation each time it is asked, so an old ship cannot hold a stale "computer present" state. Nothing else in the
  ship simulation depends on it (D14). The one feature gated on it, the Computer Station's yielding console claims
  ([ADR-0137](decisions/0137-computer-control-yielding-claims-and-the-shipboard-link.md)), needs a Computer Station,
  which an old ship does not have.
- **Consoles bind themselves.** No station binding is saved: every console block binds its own station when it
  loads, so a Computer Station placed on an old ship binds like any other console.
- **No record keeps a template's shape.** No scenario, spawn or match record stores a built-in hull's block count
  or digest (the match ledger keeps engine ids, ship keys and forced chunks). The pins above are tripwires on the
  generators, not world data. A ship spawned before keeps her old blocks, and the next spawn gets the computer.
- **Hangars.** A docked craft is rebuilt from the current blueprint at every launch, and the shuttle's core
  replaced a belly cell, so the shell a carrier keeps is the same. Hangar bays are registered by the running
  scenario and are not saved.
- **The capital palette.** `CoscoBlocks.Block` gained two entries. Its byte codes live only in the generator's
  in-memory section buffers, so no saved byte names them.
- **Block ids.** `voidcraft:computer_core` and `voidcraft:computer_station` are new registry entries. No existing
  block or item id changed.
- **Going back.** A world saved with a core, opened by a build from before ADR-0136, refuses that ship's component
  file as an unknown component type. That is the codec's rule for every new component type, not something
  particular to this one.

### Fitting a computer by hand

1. **Get the blocks.** Both are in the creative inventory's Voidcraft tab (which lists every Voidcraft item) and its
   Functional Blocks tab, or `/give @s voidcraft:computer_core` and `/give @s voidcraft:computer_station`. No Voidcraft
   functional block has a crafting recipe or a loot table: the only recipes the mod ships are the four space-suit
   pieces in `data/voidcraft/recipes`. So, like a reactor core, a conduit or any console, neither block can be
   crafted or mined in survival yet, and the fit-out did not invent a recipe pattern for two blocks. A survival
   path for Voidcraft's fittings is a decision for its own issue.
2. **Place a core** where one of its six faces touches a node of the ship's power network: a conduit, a reactor
   core or generator, a storage block or a breaker. A core that touches none is `UNPOWERED`. It draws 8 W at
   `NORMAL` priority, so it sheds with the sensor arrays and hull cameras, and Engineering can raise it like any
   load (`power.set_priority`). Place two on different networks for redundancy: any one served core is enough.
3. **Place a Computer Station** on the bridge, or anywhere aboard the crew can reach. It needs no power; the
   computer's availability is its core's.
4. **Check it.** `/voidcraftdev inspect component <ship> voidcraft:computer/core` lists each core with its cell
   and health. Lumen's `computer_status` read tool, which the station's typed console also runs by name (D13),
   reports the cores and whether they are served.

On a moving hull an operator can place the blocks in the ship's own shipyard region with `/setblock`, as
`scripts/block-built-flight-smoke.sh` places thrusters. There is no `/voidcraftdev` command that fits a computer.
Placing the two blocks is the whole retrofit, and the dev-command suite (`bootstrap/devcommand`) was outside the
fit-out's scope.

## What was verified, and how

- **In process, on every build** (`./gradlew build`):
  - The computer's availability, the claims and each ship's own computer seat: `ComputerConsoleClaimsTest`,
    `ShipComputerSeatsTest` and `LumenServiceTest`.
  - The tool protocol and its codec: `LumenCodecTest`.
  - The agent loop against a fake model and fake tools: `LumenAgentTest`.
  - The providers against canned HTTP answers, the typed console, settings, history, the runtime supervisor and
    downloads, the credential stores against fake processes, and voice against fake audio.
  - The wake word ([ADR-0139](decisions/0139-lumen-wake-word.md)): `WakeWordTest`, `UtteranceDetectorTest`,
    `SherpaKeywordSpotterTest` and `WakeWordListenerTest`.
- **By hand, against the real programs** (ADR-0139 D5): the real keyword spotter and Moonshine on 36 utterances in
  four Kokoro voices, clean and with noise added, to choose the keyword's boost and threshold. 21 of 24 wake words
  were heard, and every false wake was "luminous", which the transcript check refuses.
  - The built-in hulls' fit-out (see above).
- **Live against a real model** (not part of `build`):
  - `./gradlew lumenLiveEval` runs the real server tool catalog, behind the real `LumenService` gate, against a
    simulated ship, and checks four orders by what changed on the ship rather than by what the model said.
  - It needs `LUMEN_EVAL_KEY_FILE` (a file holding a Gemini API key). `LUMEN_EVAL_MODELS` (comma-separated) chooses
    the models and `LUMEN_EVAL_LOCAL` adds a running `llama-server`.
  - `LUMEN_EVAL_PAUSE_S` pauses between orders, to stay under a free key's per-minute limit.

  - `LUMEN_EVAL_LOCAL_THINKING=1` lets the local model think first.
  - An order whose good outcome is "nothing changed" passes only if the model asked the ship about its consoles,
    so a model that does nothing cannot pass it.

  The runs on 2026-10-24. The prompt had been told to take FREE consoles without asking, to read the shields through
  `systems_overview` and never to write a tool's name instead of calling it. Gemini was run with
  `LUMEN_EVAL_PAUSE_S=20`; Gemma 4 E2B (Q4_0) ran on `llama-server` b11840 on this container's 4 vCPUs, with no GPU,
  `-c 8192 -t 3`:

  | Model | Follow, shields, tractor | Crewed Engineering | ENGAGE ALL holds the Helm | Shields, read only |
  |---|---|---|---|---|
  | `gemini-3.5-flash` | PASS, 9 calls | PASS | PASS | PASS |
  | `gemini-2.5-flash` | stopped by its daily limit after 7 of 8 steps, every one correct | daily limit | daily limit | PASS |
  | Gemma 4 E2B, local, thinking on | FAIL: read the consoles, then said what it would do | PASS, 21 s | FAIL: no console read | PASS, 9 s |
  | Gemma 4 E2B, local, thinking off | FAIL: asked for a designation | FAIL: no tool called | FAIL: no tool called | PASS, 3 s |

  - **Before the prompt change**, `gemini-2.5-flash` asked permission to take the consoles instead of taking them, and
    said it could not see the shields.
  - **What it means for local play.** Gemma 4 E2B on a CPU reads the ship reliably and refuses what it should. But it
    does not carry a multi-step order: it says what it will do and stops.
    - Lumen's default local model is E2B because it fits most machines. For multi-step orders, use E4B or 12B where
      the hardware allows (neither was run here), a cloud model, or the typed console.
  - **Not measured:** every Gemma 4 run through Gemini's API ended in a quota or a timeout.
- **Live on a GPU** (Issue #526, not part of `build`):
  - **How it was run.** `LumenRuntimeLiveCheck gpu <empty game dir> <E4B gguf> [<processor llama-server>]`, on
    2026-10-24, on an HP Victus 16 running Windows 11. It has a Ryzen 7 8845HS with its integrated Radeon, and an RTX
    4070 Laptop GPU with 8,188 MiB and NVIDIA driver 617.14. The check:
    - scans the adapters;
    - downloads the Vulkan build through the service's own approved plan, SHA-256 checked;
    - starts `llama-server` through `LlamaServerSupervisor`.
  - **The scan** (1 s) found:
    - the RTX as discrete, with 8.0 GiB;
    - the Radeon as integrated, with 2.0 GiB reserved from main memory.
  - **The recommendation** was E4B with every layer on the RTX, and the Radeon set aside.
  - **The startup log** said `offloaded 43/43 layers to GPU` on `Vulkan0`, holding 3,150 MiB. Windows' own counter
    gave the process 3,170 MiB of dedicated GPU memory.
  - **Speed.** E4B Q4_0, `-c 8192`, a 2,152-token prompt, second run:

    | Where | Prompt tokens/s | Generated tokens/s |
    |---|---|---|
    | RTX 4070 Laptop GPU | 3,374 | 59.6 |
    | Radeon 780M (`--device Vulkan1`) | 502 | 17.6 |
    | Processor build, 14 threads | 113 | 12.1 |

  - **A tool call.** One request with an OpenAI-style `tools` array came back as a structured `tool_calls` entry.
  - **Privacy.** A request without the launch's key was refused (HTTP 401). The log at `-lv 4` held no prompt text.
  - **Re-run after the review fixes** (same machine and day, the scan's PowerShell fed on standard input).
    - The adapters, the recommendation, `43/43 layers` on `Vulkan0`, 3,170 MiB dedicated and the tool call were
      unchanged.
    - Speeds were lower than the first run, on the same machine:

      | Where | Prompt tokens/s | Generated tokens/s |
      |---|---|---|
      | RTX 4070 Laptop GPU | 2,698 | 49.0 |
      | Radeon 780M | 538 | 18.4 |
      | Processor build | 121 | 12.8 |

What has **not** been verified:

- In a real game client:
  - the Computer Station screen;
  - the overlay over a console;
  - push-to-talk;
  - the wake word, its Voice tab and its hand-over to push-to-talk.
- On a real machine's credential store: macOS Keychain, Secret Service and Windows DPAPI were exercised only through
  fake processes.
- Against a real microphone or speaker, including the wake word's real-world rate of missed and false wakes.
- A GPU on Linux or macOS, an Intel or discrete AMD GPU, or Gemma 4 12B on any GPU: the GPU runs above were on one
  Windows laptop, with E2B and E4B only.
- How a model on the GPU that draws the game affects the game's frame time.
